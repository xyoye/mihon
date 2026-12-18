package com.xyoye.mihon.thirdparty.content

import android.content.Context
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Verifies third-party manga scan-cache persistence and failure recovery.
 */
class ThirdPartyMangaScanCacheStoreTest {
    // Each test uses a separate cache directory.
    @TempDir
    lateinit var temporaryDirectory: File

    /** Verifies that a large scan result is fully persisted and can be read by a new store instance. */
    @Test
    fun doesNotLimitScanCacheToTwoHundredEntries() = runTest {
        val entries = (0 until 250).map(::entry)
        createStore().merge(entries)

        val restored = createStore().getEntries(entries.mapTo(HashSet(), ThirdPartyMangaScanCacheEntry::key))

        restored.size shouldBe entries.size
        restored.getValue("entry-249") shouldBe entries.last()
    }

    /** Verifies that the current process can still read newly merged results when persistent storage is unavailable. */
    @Test
    fun retainsInMemorySnapshotWhenPersistenceFails() = runTest {
        val invalidCacheDirectory = File(temporaryDirectory, "not-a-directory").apply { writeText("occupied") }
        val store = createStore(cacheDirectory = invalidCacheDirectory)
        val entry = entry(1)

        store.merge(listOf(entry))

        store.getEntries(setOf(entry.key))[entry.key] shouldBe entry
    }

    /**
     * Verifies that concurrent chapter confirmations merge atomically and remain readable after reopening the cache.
     */
    @Test
    fun preservesConcurrentConfirmedResourcesAcrossRestart() = runTest {
        val store = createStore()
        (1..20).map { number ->
            launch { store.recordResource("manga", "第${number}话.cbz", null) }
        }.forEach { it.join() }
        createStore().getEntries(setOf("manga")).getValue("manga").resourceNames.size shouldBe 20
    }

    /**
     * Old scans that are uploaded and returned cannot erase new resources, and the complete scan that follows can still confirm remote deletions.
     */
    @Test
    fun retainsUploadConfirmedAfterScanStartedButAllowsLaterDeletion() = runTest {
        val store = createStore()
        store.recordResource("manga", "第2话.cbz", null)
        store.merge(listOf(ThirdPartyMangaScanCacheEntry("manga", setOf("第1话.cbz"), scannedAtMillis = 0L)))
        store.getEntries(setOf("manga")).getValue("manga").resourceNames shouldBe setOf("第1话.cbz", "第2话.cbz")

        store.merge(listOf(ThirdPartyMangaScanCacheEntry("manga", emptySet(), scannedAtMillis = Long.MAX_VALUE)))
        createStore().getEntries(setOf("manga")).getValue("manga").resourceNames shouldBe emptySet()
    }

    /**
     * Scan time updates do not advance the content version, resource changes are notified only to the corresponding directory key.
     */
    @Test
    fun notifiesOnlyChangedContentKeys() = runTest {
        val store = createStore()
        val first = entry(1)
        store.merge(listOf(first))
        val original = store.changes.value
        store.merge(listOf(first.copy(scannedAtMillis = 10)))
        store.changes.value shouldBe original
        store.merge(listOf(entry(2)))
        store.changes.value.getValue(first.key) shouldBe original.getValue(first.key)
        store.changes.value.keys shouldBe setOf("entry-1", "entry-2")
    }

    /**
     * This is immediately visible during the batch period, does not rewrite the file for a short period of time, and is saved after the window has ended or the task has been completed.
     */
    @Test
    fun batchesDiskWritesButKeepsMemoryAndNotificationsImmediate() = runTest {
        val store = createStore()
        store.merge(listOf(entry(0)))
        val file = File(temporaryDirectory, "xyoye_third_party_manga_scan_cache.json")
        val before = file.readText()
        store.withBatchedPersistence {
            repeat(20) { store.merge(listOf(entry(it + 1))) }
            file.readText() shouldBe before
            store.getEntries(setOf("entry-20")).size shouldBe 1
            store.changes.first().containsKey("entry-20") shouldBe true
            advanceTimeBy(501)
            runCurrent()
            createStore().getEntries(setOf("entry-20")).size shouldBe 1
            store.merge(listOf(entry(21)))
        }
        createStore().getEntries(setOf("entry-21")).size shouldBe 1
    }

    /**
     * Saves completed directories when the entire library is refreshed and uploads confirmations are not delayed due to batching.
     */
    @Test
    fun flushesOnCancellationAndPersistsUploadsImmediately() = runTest {
        val store = createStore()
        val batch = launch {
            store.withBatchedPersistence {
                store.merge(listOf(entry(1)))
                awaitCancellation()
            }
        }
        runCurrent()
        store.recordResource("upload", "第2话.cbz", null)
        createStore().getEntries(setOf("upload")).size shouldBe 1
        store.merge(listOf(entry(3)))
        batch.cancelAndJoin()
        createStore().getEntries(setOf("entry-3")).size shouldBe 1
    }

    /**
     * Requests baseline recognition for upload confirmation within milliseconds and returns the results of the new resource directly from the merger.
     */
    @Test
    fun mergesConcurrentConfirmationsAgainstRequestBaseline() = runTest {
        val store = createStore()
        store.merge(listOf(entry(1)))
        val baseline = store.getEntries(setOf("entry-1"))
        store.recordResource("entry-1", "第2话.cbz", null)
        val result = store.merge(
            listOf(entry(1).copy(scannedAtMillis = Long.MAX_VALUE)),
            setOf("entry-1"),
            baseline,
        )
        result.getValue("entry-1").resourceNames shouldBe setOf("第1话.cbz", "第2话.cbz")
        result shouldBe store.getEntries(setOf("entry-1"))
    }

    /** Creates a scanned cache using the specified cache directory and preferred storage. */
    private fun createStore(
        cacheDirectory: File = temporaryDirectory,
    ): ThirdPartyMangaScanCacheStore {
        val context = mockk<Context> {
            every { cacheDir } returns cacheDirectory
        }
        return ThirdPartyMangaScanCacheStore(context, Json { ignoreUnknownKeys = true })
    }

    /** Creates test records with stable keys and scan timestamps. */
    private fun entry(index: Int): ThirdPartyMangaScanCacheEntry {
        return ThirdPartyMangaScanCacheEntry(
            key = "entry-$index",
            resourceNames = setOf("第${index}话.cbz"),
            scannedAtMillis = index.toLong(),
        )
    }
}

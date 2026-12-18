package com.xyoye.mihon.thirdparty.content

import android.content.Context
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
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

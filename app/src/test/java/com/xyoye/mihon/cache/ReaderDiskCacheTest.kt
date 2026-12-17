package com.xyoye.mihon.cache

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import java.io.ByteArrayInputStream
import java.io.File

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Verifies sliding expiration, capacity eviction, and read leases in the unified reader disk cache.
 */
class ReaderDiskCacheTest {
    // Each test independently uses the Android cache root directory.
    @TempDir
    lateinit var temporaryDirectory: File

    /** Submits a page cache after verifying a full reading of the source stream. */
    @Test
    fun commitsCacheAfterFullyReadingSource() = runTest {
        val cache = createCache(this)
        val expected = byteArrayOf(1, 2, 3, 4)

        val actual = cache.openOrCache(
            ReaderCacheNamespace.PAGE,
            "page",
            expected.size.toLong(),
        ) { ByteArrayInputStream(expected) }.use(InputStreamReader::readAll)

        assertArrayEquals(expected, actual)
        assertArrayEquals(
            expected,
            cache.open(ReaderCacheNamespace.PAGE, "page")?.use(InputStreamReader::readAll),
        )
    }

    /** Verify that the early closing of the source stream does not leave a residual cache. */
    @Test
    fun doesNotCommitPartialCacheWhenSourceClosesEarly() = runTest {
        val cache = createCache(this)
        cache.openOrCache(
            ReaderCacheNamespace.PAGE,
            "page",
            4L,
        ) { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) }.use { it.read() }

        assertFalse(cache.contains(ReaderCacheNamespace.PAGE, "page"))
    }

    /** Skips an existing cache when validating source preferences and replaces the cache with new content after full reading. */
    @Test
    fun replacesExistingCacheAfterCompletePreferredSourceRead() = runTest {
        val cache = createCache(this)
        val oldContent = byteArrayOf(1, 2)
        val newContent = byteArrayOf(3, 4, 5)
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(oldContent) }

        val actual = cache.openOrCache(
            namespace = ReaderCacheNamespace.PAGE,
            key = "page",
            expectedLength = newContent.size.toLong(),
            readCacheFirst = false,
        ) { ByteArrayInputStream(newContent) }.use(InputStreamReader::readAll)

        assertArrayEquals(newContent, actual)
        assertArrayEquals(
            newContent,
            cache.open(ReaderCacheNamespace.PAGE, "page")?.use(InputStreamReader::readAll),
        )
    }

    /** Verifies that an interrupted source read leaves no partial entry and preserves the existing complete cache. */
    @Test
    fun retainsExistingCacheWhenPreferredSourceReadIsInterrupted() = runTest {
        val cache = createCache(this)
        val oldContent = byteArrayOf(1, 2)
        val newContent = byteArrayOf(3, 4, 5)
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(oldContent) }

        cache.openOrCache(
            namespace = ReaderCacheNamespace.PAGE,
            key = "page",
            expectedLength = newContent.size.toLong(),
            readCacheFirst = false,
        ) { ByteArrayInputStream(newContent) }.use { input -> input.read() }

        assertArrayEquals(
            oldContent,
            cache.open(ReaderCacheNamespace.PAGE, "page")?.use(InputStreamReader::readAll),
        )
    }

    /** Validation of reading hits extends the slide retention time. */
    @Test
    fun cacheHitExtendsSlidingExpiration() = runTest {
        val cache = createCache(this)
        var now = 1_000_000L
        cache.nowProvider = { now }
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(1)) }

        now += 23 * HOUR_MILLIS
        assertEquals(1, cache.open(ReaderCacheNamespace.PAGE, "page")?.use { it.read() })
        now += 23 * HOUR_MILLIS
        assertTrue(cache.contains(ReaderCacheNamespace.PAGE, "page"))
        now += 25 * HOUR_MILLIS
        assertFalse(cache.contains(ReaderCacheNamespace.PAGE, "page"))
    }

    /** Validation integrity checks do not renew unreaded pages. */
    @Test
    fun doesNotExtendSlidingExpirationOnExistenceCheck() = runTest {
        val cache = createCache(this)
        var now = 1_000_000L
        cache.nowProvider = { now }
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(1)) }

        now += 23 * HOUR_MILLIS
        assertTrue(cache.contains(ReaderCacheNamespace.PAGE, "page"))
        now += 2 * HOUR_MILLIS
        assertFalse(cache.contains(ReaderCacheNamespace.PAGE, "page"))
    }

    /** Priority is given to the elimination of older page text when authentication capacity limits are exceeded. */
    @Test
    fun evictsLeastRecentlyUsedPageWhenCapacityIsExceeded() = runTest {
        val cache = createCache(this).apply { maxSizeOverride = 6L }
        var now = 10_000L
        cache.nowProvider = { now }
        cache.put(ReaderCacheNamespace.PAGE, "old") { it.write(byteArrayOf(1, 2, 3, 4)) }
        now += HOUR_MILLIS
        cache.put(ReaderCacheNamespace.PAGE, "new") { it.write(byteArrayOf(5, 6, 7, 8)) }

        assertFalse(cache.contains(ReaderCacheNamespace.PAGE, "old"))
        assertTrue(cache.contains(ReaderCacheNamespace.PAGE, "new"))
    }

    /** Keeps the most recently read old page after validating the reduced capacity instead of simply keeping the recently written page. */
    @Test
    fun reducingCapacityEvictsLeastRecentlyReadPages() = runTest {
        val cache = createCache(this).apply { maxSizeOverride = 12L }
        var now = 10_000L
        cache.nowProvider = { now }
        cache.put(ReaderCacheNamespace.PAGE, "early") { it.write(byteArrayOf(1, 2, 3, 4)) }
        now += HOUR_MILLIS
        cache.put(ReaderCacheNamespace.PAGE, "later") { it.write(byteArrayOf(5, 6, 7, 8)) }
        now += HOUR_MILLIS
        cache.open(ReaderCacheNamespace.PAGE, "early")?.use(InputStreamReader::readAll)

        cache.maxSizeOverride = 4L
        cache.trim()

        assertTrue(cache.contains(ReaderCacheNamespace.PAGE, "early"))
        assertFalse(cache.contains(ReaderCacheNamespace.PAGE, "later"))
        assertEquals(4L, cache.stats().totalBytes)
    }

    /** When validating a reduction in capacity, priority is given to phasing out the text, even if the index and cover access times are kept as early as possible. */
    @Test
    fun reducingCapacityPreservesMetadataBeforePages() = runTest {
        val cache = createCache(this).apply { maxSizeOverride = 12L }
        var now = 10_000L
        cache.nowProvider = { now }
        cache.put(ReaderCacheNamespace.CHAPTER_INDEX, "index") { it.write(byteArrayOf(1, 2)) }
        cache.put(ReaderCacheNamespace.MANGA_COVER, "cover") { it.write(byteArrayOf(3, 4)) }
        now += HOUR_MILLIS
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(5, 6, 7, 8)) }

        cache.maxSizeOverride = 4L
        cache.trim()

        assertTrue(cache.contains(ReaderCacheNamespace.CHAPTER_INDEX, "index"))
        assertTrue(cache.contains(ReaderCacheNamespace.MANGA_COVER, "cover"))
        assertFalse(cache.contains(ReaderCacheNamespace.PAGE, "page"))
        assertEquals(4L, cache.stats().totalBytes)
    }

    /** Valid content is not replaced when a single entry is verified to exceed its full capacity. */
    @Test
    fun rejectsCacheEntryLargerThanCapacity() = runTest {
        val cache = createCache(this).apply { maxSizeOverride = 3L }
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(1, 2)) }

        val committed = cache.put(ReaderCacheNamespace.PAGE, "page") {
            it.write(byteArrayOf(3, 4, 5, 6))
        }

        assertFalse(committed)
        assertArrayEquals(
            byteArrayOf(1, 2),
            cache.open(ReaderCacheNamespace.PAGE, "page")?.use(InputStreamReader::readAll),
        )
    }

    /** Verifies that pages opened before cleanup remain readable until closed while new reads are rejected. */
    @Test
    fun defersDeletionOfLeasedPageDuringCacheClear() = runTest {
        val cache = createCache(this)
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(1, 2, 3)) }
        val opened = cache.open(ReaderCacheNamespace.PAGE, "page")

        val result = cache.clear(ReaderCacheClearScope.ALL)

        assertEquals(1, result.entryCount)
        assertNull(cache.open(ReaderCacheNamespace.PAGE, "page"))
        assertArrayEquals(byteArrayOf(1, 2, 3), opened?.use(InputStreamReader::readAll))
        assertEquals(0, cache.stats().entryCount)
    }

    /** Only new text is counted for total capacity when validating the replacement of the same cache key. */
    @Test
    fun updatesTotalSizeWhenReplacingCacheEntry() = runTest {
        val cache = createCache(this)
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(1, 2)) }

        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(3, 4, 5, 6)) }

        assertEquals(4L, cache.stats().totalBytes)
        assertEquals(1, cache.stats().entryCount)
    }

    /** Authentication of deferred lease entries is immediately deducted from the valid capacity and will not be repeated after closure. */
    @Test
    fun decrementsTotalSizeOnlyOnceForDeferredDeletion() = runTest {
        val cache = createCache(this)
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(1, 2, 3)) }
        val opened = cache.open(ReaderCacheNamespace.PAGE, "page")

        cache.remove(ReaderCacheNamespace.PAGE, "page")
        assertEquals(0L, cache.stats().totalBytes)
        opened?.close()

        assertEquals(0L, cache.stats().totalBytes)
        assertEquals(0, cache.stats().entryCount)
    }

    /** Validating the body file will remove the invalid index when it is externally cleaned. */
    @Test
    fun removesMissingFileSizeDuringStatistics() = runTest {
        val cache = createCache(this)
        cache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(1, 2, 3)) }
        temporaryDirectory.walkTopDown()
            .filter { file -> file.isFile }
            .forEach(File::delete)

        assertEquals(0L, cache.stats().totalBytes)
        assertEquals(0, cache.stats().entryCount)
    }

    /** Validation application restart can restore cache entries from a durable directory. */
    @Test
    fun restoresEntriesFromPersistentDirectory() = runTest {
        val firstCache = createCache(this)
        firstCache.put(ReaderCacheNamespace.PAGE, "page") { it.write(byteArrayOf(1, 2, 3)) }

        val secondCache = createCache(this)

        assertTrue(secondCache.contains(ReaderCacheNamespace.PAGE, "page"))
    }

    /** Creates cache instances using memory preferences and test directories. */
    private fun createCache(scope: TestScope): ReaderDiskCache {
        val context = mockk<Context> {
            every { cacheDir } returns temporaryDirectory.resolve("cache")
            every { filesDir } returns temporaryDirectory.resolve("files")
        }
        val preferences = ReaderCachePreferences(InMemoryPreferenceStore()).apply {
            retentionDays.set(1)
        }
        return ReaderDiskCache(context, preferences, scope.backgroundScope)
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/11
     * desc  : Provides a function reference that reads an entire test input stream.
     */
    private object InputStreamReader {
        /** Reads all remaining bytes of the input stream. */
        fun readAll(input: java.io.InputStream): ByteArray = input.readBytes()
    }

    companion object {
        private const val HOUR_MILLIS = 60L * 60 * 1000
    }
}

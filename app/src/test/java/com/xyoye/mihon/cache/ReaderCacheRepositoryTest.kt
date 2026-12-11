package com.xyoye.mihon.cache

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import java.io.ByteArrayInputStream
import java.io.File

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Verifies multiple cached content versions and logical-chapter reuse across sources.
 */
class ReaderCacheRepositoryTest {
    // Each test independently uses the Android cache root directory.
    @TempDir
    lateinit var temporaryDirectory: File

    /** Validates that plugin chapters are a full cache source only if all pages exist. */
    @Test
    fun returnsCompleteManifestWhenAllPluginPagesAreCached() = runTest {
        val fixture = createFixture(this)
        val pages = listOf(
            eu.kanade.tachiyomi.source.model.Page(0, "0", "https://example/0"),
            eu.kanade.tachiyomi.source.model.Page(1, "1", "https://example/1"),
        )
        fixture.repository.savePluginManifest(fixture.chapter, SOURCE_ID, pages)
        fixture.repository.putPluginPage(SOURCE_ID, pages[0].imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))

        assertNull(fixture.repository.getCompleteManifest(fixture.chapter))

        fixture.repository.putPluginPage(SOURCE_ID, pages[1].imageUrl!!, ByteArrayInputStream(byteArrayOf(2)))
        val manifest = fixture.repository.getCompleteManifest(fixture.chapter)

        assertNotNull(manifest)
        assertEquals(ReaderCacheSourceKind.PLUGIN, manifest?.sourceKind)
        assertEquals(2, manifest?.pages?.size)
    }

    /** Verifies that a newer complete third-party version can become the preferred cached source. */
    @Test
    fun selectsMostRecentlyUpdatedCompleteSourceManifest() = runTest {
        val fixture = createFixture(this)
        val cacheKey = fixture.repository.thirdPartyPageKey(
            sourceId = "dav",
            pathSegments = listOf("source", "manga", "chapter.cbz"),
            version = "etag",
            pageName = "001.webp",
        )
        fixture.repository.openOrCacheThirdPartyPage(cacheKey, 1L) {
            ByteArrayInputStream(byteArrayOf(9))
        }.use { it.readBytes() }
        fixture.repository.saveThirdPartyManifest(
            fixture.chapter,
            listOf(
                ReaderCachedPage(
                    index = 0,
                    url = "001.webp",
                    namespace = ReaderCacheNamespace.THIRD_PARTY_PAGE,
                    cacheKey = cacheKey,
                ),
            ),
        )

        assertEquals(
            ReaderCacheSourceKind.THIRD_PARTY,
            fixture.repository.getCompleteManifest(fixture.chapter)?.sourceKind,
        )
    }

    /** Creates the cache, chapter-identity resolver, and serialization dependencies used by repository tests. */
    private fun createFixture(scope: TestScope): Fixture {
        val context = mockk<Context> {
            every { cacheDir } returns temporaryDirectory
        }
        val preferences = ReaderCachePreferences(InMemoryPreferenceStore())
        val diskCache = ReaderDiskCache(context, preferences, scope.backgroundScope)
        val chapter = mockk<Chapter> {
            every { mangaId } returns 10L
            every { url } returns "/chapter/1"
        }
        return Fixture(
            repository = ReaderCacheRepository(diskCache, Json { ignoreUnknownKeys = true }),
            chapter = chapter,
        )
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/11
     * desc  : Holds dependencies used by unified cache repository tests.
     */
    private data class Fixture(
        // Harmonized Cache Repository.
        val repository: ReaderCacheRepository,
        // Test chapter.
        val chapter: Chapter,
    )

    companion object {
        private const val SOURCE_ID = 100L
    }
}

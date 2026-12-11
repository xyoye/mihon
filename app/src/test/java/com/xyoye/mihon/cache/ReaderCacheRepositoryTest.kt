package com.xyoye.mihon.cache

import android.content.Context
import com.xyoye.mihon.content.ChapterIdentityResolver
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.model.Page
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
            Page(0, "0", "https://example/0"),
            Page(1, "1", "https://example/1"),
        )
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, pages)
        fixture.repository.putPluginPage(SOURCE_ID, pages[0].imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))

        assertNull(fixture.repository.getCompleteManifest(MANGA_TITLE, fixture.chapter))

        fixture.repository.putPluginPage(SOURCE_ID, pages[1].imageUrl!!, ByteArrayInputStream(byteArrayOf(2)))
        val manifest = fixture.repository.getCompleteManifest(MANGA_TITLE, fixture.chapter)

        assertNotNull(manifest)
        assertEquals(ReaderCacheVariantKind.PLUGIN, manifest?.variantKind)
        assertEquals(2, manifest?.pages?.size)
    }

    /** Verifies that a newer complete third-party version can become the preferred cached source. */
    @Test
    fun selectsMostRecentlyUpdatedCompleteVariant() = runTest {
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
            mangaTitle = MANGA_TITLE,
            chapter = fixture.chapter,
            sourceKey = "dav",
            pages = listOf(
                ReaderCachedPage(
                    index = 0,
                    url = "001.webp",
                    cacheKey = cacheKey,
                ),
            ),
        )

        assertEquals(
            ReaderCacheVariantKind.THIRD_PARTY,
            fixture.repository.getCompleteManifest(MANGA_TITLE, fixture.chapter)?.variantKind,
        )
    }

    /** A synonym chapter that validates the absence of a volume number after a migration can restore the full cache. */
    @Test
    fun reusesCacheForMigratedEquivalentChapter() = runTest {
        val fixture = createFixture(this)
        val oldChapter = createChapter(10L, "/source-a/51", "第2卷 第51话")
        val newChapter = createChapter(20L, "/source-b/51", "连载_第51话")
        val page = Page(0, "0", "https://example/51/0")
        fixture.repository.savePluginManifest(MANGA_TITLE, oldChapter, SOURCE_ID, listOf(page))
        fixture.repository.putPluginPage(SOURCE_ID, page.imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))

        val manifest = fixture.repository.getCompleteManifest(MANGA_TITLE, newChapter)

        assertNotNull(manifest)
        assertEquals(ReaderCacheVariantKind.PLUGIN, manifest?.variantKind)
    }

    /** Verify that both volume numbers are clear and do not at the same time misuse another volume cache. */
    @Test
    fun doesNotReuseCacheForSameChapterNumberInDifferentVolumes() = runTest {
        val fixture = createFixture(this)
        val oldChapter = createChapter(10L, "/source-a/51", "第2卷 第51话")
        val newChapter = createChapter(20L, "/source-b/51", "第3卷 第51话")
        val page = Page(0, "0", "https://example/volume-2/51/0")
        fixture.repository.savePluginManifest(MANGA_TITLE, oldChapter, SOURCE_ID, listOf(page))
        fixture.repository.putPluginPage(SOURCE_ID, page.imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))

        assertNull(fixture.repository.getCompleteManifest(MANGA_TITLE, newChapter))
    }

    /** Verifies that compatible candidates without a volume number are selected deterministically by name. */
    @Test
    fun selectsCompatibleVolumeCandidateByStableNameOrder() = runTest {
        val fixture = createFixture(this)
        val volumeThree = createChapter(10L, "/source-a/51", "第3卷 第51话")
        val volumeTwo = createChapter(20L, "/source-b/51", "第2卷 第51话")
        val current = createChapter(30L, "/source-c/51", "连载_第51话")
        val volumeThreePage = Page(0, "0", "https://example/volume-3/51/0")
        val volumeTwoPage = Page(0, "0", "https://example/volume-2/51/0")
        fixture.repository.savePluginManifest(MANGA_TITLE, volumeThree, SOURCE_ID, listOf(volumeThreePage))
        fixture.repository.putPluginPage(
            SOURCE_ID,
            volumeThreePage.imageUrl!!,
            ByteArrayInputStream(byteArrayOf(3)),
        )
        fixture.repository.savePluginManifest(MANGA_TITLE, volumeTwo, SOURCE_ID, listOf(volumeTwoPage))
        fixture.repository.putPluginPage(
            SOURCE_ID,
            volumeTwoPage.imageUrl!!,
            ByteArrayInputStream(byteArrayOf(2)),
        )

        val manifest = fixture.repository.getCompleteManifest(MANGA_TITLE, current)

        assertEquals(volumeTwoPage.imageUrl, manifest?.pages?.single()?.imageUrl)
    }

    /** Creates the cache, chapter-identity resolver, and serialization dependencies used by repository tests. */
    private fun createFixture(scope: TestScope): Fixture {
        val context = mockk<Context> {
            every { cacheDir } returns temporaryDirectory
        }
        val preferences = ReaderCachePreferences(InMemoryPreferenceStore())
        val diskCache = ReaderDiskCache(context, preferences, scope.backgroundScope)
        val downloadProvider = mockk<DownloadProvider> {
            every { getValidChapterDirNames(any(), any(), any()) } answers {
                val name = firstArg<String>()
                listOf(name, "$name.cbz")
            }
        }
        val identityResolver = ChapterIdentityResolver(downloadProvider)
        return Fixture(
            repository = ReaderCacheRepository(
                diskCache,
                Json { ignoreUnknownKeys = true },
                identityResolver,
            ),
            chapter = createChapter(10L, "/chapter/51", "第51话"),
        )
    }

    /** Creates a test chapter with a stable chapter number. */
    private fun createChapter(expectedMangaId: Long, expectedUrl: String, expectedName: String): Chapter {
        return mockk {
            every { mangaId } returns expectedMangaId
            every { url } returns expectedUrl
            every { name } returns expectedName
            every { scanlator } returns null
            every { chapterNumber } returns 51.0
        }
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
        private const val MANGA_TITLE = "琉璃龙龙"
        private const val SOURCE_ID = 100L
    }
}

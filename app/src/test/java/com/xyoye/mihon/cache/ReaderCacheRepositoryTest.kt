package com.xyoye.mihon.cache

import android.content.Context
import com.xyoye.mihon.content.ChapterIdentityResolver
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SManga
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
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

    /** Validates the Cache Management Summary to show part of the cache and retains the total number of pages. */
    @Test
    fun cacheManagementShowsPositionsOfPartiallyCachedPages() = runTest {
        val fixture = createFixture(this)
        val pages = listOf(
            Page(0, "0", "https://example/partial/0"),
            Page(1, "1", "https://example/partial/1"),
            Page(2, "2", "https://example/partial/2"),
        )
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, pages)
        fixture.repository.putPluginPage(
            SOURCE_ID,
            pages[1].imageUrl!!,
            ByteArrayInputStream(byteArrayOf(1, 2, 3)),
        )

        val manga = fixture.repository.listCachedManga().single()
        val chapter = manga.chapters.single()

        assertEquals(MANGA_TITLE, manga.title)
        assertEquals(1, manga.chapters.size)
        assertEquals(1, chapter.cachedPageCount)
        assertEquals(3, chapter.pageCount)
        assertEquals(3L, manga.bytes)
        val readablePages = fixture.repository.getReadableManifest(MANGA_TITLE, fixture.chapter)?.pages
        assertEquals(pages.map(Page::imageUrl), readablePages?.map(ReaderCachedPage::imageUrl))
    }

    /** Verifies that chapter summaries retain the best cache for every source so the UI can group them by source. */
    @Test
    fun cacheSummaryRetainsMultipleSources() = runTest {
        val fixture = createFixture(this)
        val pluginPage = Page(0, "plugin", "https://example/plugin/51")
        fixture.repository.savePluginManifest(
            mangaTitle = MANGA_TITLE,
            chapter = fixture.chapter,
            sourceId = SOURCE_ID,
            pages = listOf(pluginPage),
            sourceLabel = "插件源 A",
        )
        fixture.repository.putPluginPage(
            SOURCE_ID,
            pluginPage.imageUrl!!,
            ByteArrayInputStream(byteArrayOf(1)),
        )
        val thirdPartyCacheKey = fixture.repository.thirdPartyPageKey(
            sourceId = "dav-a",
            pathSegments = listOf("source", "manga", "chapter.cbz"),
            version = "etag",
            pageName = "001.webp",
        )
        fixture.repository.openOrCacheThirdPartyPage(thirdPartyCacheKey, 1L) {
            ByteArrayInputStream(byteArrayOf(2))
        }.use { it.readBytes() }
        fixture.repository.saveThirdPartyManifest(
            mangaTitle = MANGA_TITLE,
            chapter = fixture.chapter,
            sourceKey = "dav-a",
            pages = listOf(ReaderCachedPage(0, "001.webp", cacheKey = thirdPartyCacheKey)),
            sourceLabel = "WebDAV A",
        )

        val manga = fixture.repository.listCachedManga().single()
        val chapter = manga.chapters.single()
        val plugin = chapter.sources.single { source -> source.variantKind == ReaderCacheVariantKind.PLUGIN }
        val thirdParty = chapter.sources.single { source ->
            source.variantKind == ReaderCacheVariantKind.THIRD_PARTY
        }

        assertEquals(2L, manga.bytes)
        assertEquals(2, manga.sourceCount)
        assertEquals(2L, chapter.bytes)
        assertEquals(2, chapter.sources.size)
        assertEquals("插件源 A", plugin.sourceLabel)
        assertEquals(SOURCE_ID.toString(), plugin.sourceKey)
        assertEquals("第51话", plugin.chapterName)
        assertEquals("WebDAV A", thirdParty.sourceLabel)
        assertEquals("dav-a", thirdParty.sourceKey)
        assertEquals("第51话", thirdParty.chapterName)
        assertEquals(1, plugin.cachedPageCount)
        assertEquals(1, thirdParty.cachedPageCount)
        assertEquals(
            ReaderCacheVariantKind.PLUGIN,
            fixture.repository.getReadableManifest(chapter.id, ReaderCacheVariantKind.PLUGIN, SOURCE_ID.toString())
                ?.variantKind,
        )
        assertEquals(
            ReaderCacheVariantKind.THIRD_PARTY,
            fixture.repository.getReadableManifest(chapter.id, ReaderCacheVariantKind.THIRD_PARTY, "dav-a")
                ?.variantKind,
        )
    }

    /** Validates other sources that retain the same logical chapter cache when deleting a single source chapter. */
    @Test
    fun deletesChapterCacheBySource() = runTest {
        val fixture = createFixture(this)
        val pluginPage = Page(0, "plugin", "https://example/plugin/delete")
        fixture.repository.savePluginManifest(
            mangaTitle = MANGA_TITLE,
            chapter = fixture.chapter,
            sourceId = SOURCE_ID,
            pages = listOf(pluginPage),
            sourceLabel = "插件源 A",
        )
        fixture.repository.putPluginPage(
            SOURCE_ID,
            pluginPage.imageUrl!!,
            ByteArrayInputStream(byteArrayOf(1)),
        )
        val thirdPartyCacheKey = fixture.repository.thirdPartyPageKey(
            sourceId = "dav-a",
            pathSegments = listOf("source", "manga", "delete.cbz"),
            version = "etag",
            pageName = "001.webp",
        )
        fixture.repository.openOrCacheThirdPartyPage(thirdPartyCacheKey, 1L) {
            ByteArrayInputStream(byteArrayOf(2))
        }.use { it.readBytes() }
        fixture.repository.saveThirdPartyManifest(
            mangaTitle = MANGA_TITLE,
            chapter = fixture.chapter,
            sourceKey = "dav-a",
            pages = listOf(ReaderCachedPage(0, "001.webp", cacheKey = thirdPartyCacheKey)),
            sourceLabel = "WebDAV A",
        )
        val chapterId = fixture.repository.listCachedManga().single().chapters.single().id

        fixture.repository.clearCachedSourceChapter(
            mangaTitle = MANGA_TITLE,
            chapterId = chapterId,
            variantKind = ReaderCacheVariantKind.PLUGIN,
            sourceKey = SOURCE_ID.toString(),
        )

        val manga = fixture.repository.listCachedManga().single()
        val remainingSource = manga.chapters.single().sources.single()
        assertEquals(ReaderCacheVariantKind.THIRD_PARTY, remainingSource.variantKind)
        assertEquals("dav-a", remainingSource.sourceKey)
        assertEquals(1L, manga.bytes)
        assertEquals(false, fixture.repository.containsPluginPage(SOURCE_ID, pluginPage.imageUrl!!))
        assertNotNull(
            fixture.repository.getReadableManifest(
                chapterId,
                ReaderCacheVariantKind.THIRD_PARTY,
                "dav-a",
            ),
        )
    }

    /** Verifies batch deletion of one source across chapters while retaining each chapter's other sources. */
    @Test
    fun deletesSelectedSourceChapterCachesInBatch() = runTest {
        val fixture = createFixture(this)
        val nextChapter = createChapter(10L, "/chapter/52", "第52话", expectedChapterNumber = 52.0)
        val chapters = listOf(fixture.chapter, nextChapter)
        chapters.forEachIndexed { index, chapter ->
            val pluginPage = Page(index, "plugin-$index", "https://example/batch/plugin/$index")
            fixture.repository.savePluginManifest(MANGA_TITLE, chapter, SOURCE_ID, listOf(pluginPage))
            fixture.repository.putPluginPage(
                SOURCE_ID,
                pluginPage.imageUrl!!,
                ByteArrayInputStream(byteArrayOf(index.toByte())),
            )
            val thirdPartyKey = fixture.repository.thirdPartyPageKey(
                sourceId = "dav-a",
                pathSegments = listOf("source", "manga", "batch-$index.cbz"),
                version = "etag-$index",
                pageName = "001.webp",
            )
            fixture.repository.openOrCacheThirdPartyPage(thirdPartyKey, 1L) {
                ByteArrayInputStream(byteArrayOf((index + 10).toByte()))
            }.use { input -> input.readBytes() }
            fixture.repository.saveThirdPartyManifest(
                mangaTitle = MANGA_TITLE,
                chapter = chapter,
                sourceKey = "dav-a",
                pages = listOf(ReaderCachedPage(0, "001.webp", cacheKey = thirdPartyKey)),
            )
        }
        val chapterIds = fixture.repository.listCachedManga()
            .single()
            .chapters
            .mapTo(mutableSetOf(), ReaderCachedChapterSummary::id)

        fixture.repository.clearCachedSourceChapters(
            mangaTitle = MANGA_TITLE,
            chapterIds = chapterIds,
            variantKind = ReaderCacheVariantKind.PLUGIN,
            sourceKey = SOURCE_ID.toString(),
        )

        val chaptersAfterDelete = fixture.repository.listCachedManga().single().chapters
        assertEquals(2, chaptersAfterDelete.size)
        assertEquals(
            true,
            chaptersAfterDelete.all { chapter ->
                chapter.sources.single().variantKind == ReaderCacheVariantKind.THIRD_PARTY
            },
        )
        chapters.indices.forEach { index ->
            assertEquals(
                false,
                fixture.repository.containsPluginPage(SOURCE_ID, "https://example/batch/plugin/$index"),
            )
        }
    }

    /** Verifies that source-level deletion keeps page data still referenced by another chapter. */
    @Test
    fun retainsSharedPagesWhenDeletingBySource() = runTest {
        val fixture = createFixture(this)
        val nextChapter = createChapter(10L, "/chapter/52", "第52话", expectedChapterNumber = 52.0)
        val sharedCacheKey = fixture.repository.thirdPartyPageKey(
            sourceId = "dav-shared",
            pathSegments = listOf("source", "manga", "shared.cbz"),
            version = "etag",
            pageName = "001.webp",
        )
        val sharedPage = ReaderCachedPage(0, "001.webp", cacheKey = sharedCacheKey)
        fixture.repository.openOrCacheThirdPartyPage(sharedCacheKey, 1L) {
            ByteArrayInputStream(byteArrayOf(9))
        }.use { it.readBytes() }
        fixture.repository.saveThirdPartyManifest(
            MANGA_TITLE,
            fixture.chapter,
            "dav-a",
            listOf(sharedPage),
        )
        fixture.repository.saveThirdPartyManifest(
            MANGA_TITLE,
            nextChapter,
            "dav-b",
            listOf(sharedPage),
        )
        val chapterId = fixture.repository.listCachedManga()
            .single()
            .chapters
            .first { chapter -> chapter.sources.any { source -> source.sourceKey == "dav-a" } }
            .id

        fixture.repository.clearCachedSourceChapter(
            mangaTitle = MANGA_TITLE,
            chapterId = chapterId,
            variantKind = ReaderCacheVariantKind.THIRD_PARTY,
            sourceKey = "dav-a",
        )

        assertNotNull(fixture.repository.openCachedPage(sharedPage)?.use { it.readBytes() })
        assertNotNull(fixture.repository.getReadableManifest(MANGA_TITLE, nextChapter))
    }

    /**
     * Keeps the unselected source, the different type source with the identifier, and its shared page when checking multiple sources at a time.
     */
    @Test
    fun deletesMultipleSourcesAndRetainsSharedPages() = runTest {
        val fixture = createFixture(this)
        val page = Page(0, "0", "https://example/multi/0")
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, listOf(page))
        fixture.repository.putPluginPage(SOURCE_ID, page.imageUrl!!, ByteArrayInputStream(byteArrayOf(1, 2)))
        val sharedKey = "multi-source-shared-page"
        fixture.repository.openOrCacheThirdPartyPage(sharedKey, 3L) {
            ByteArrayInputStream(byteArrayOf(3, 4, 5))
        }.use { it.readBytes() }
        val sharedPage = ReaderCachedPage(0, "001.webp", cacheKey = sharedKey)
        listOf(SOURCE_ID.toString(), "dav-c").forEach { sourceKey ->
            fixture.repository.saveThirdPartyManifest(MANGA_TITLE, fixture.chapter, sourceKey, listOf(sharedPage))
        }
        fixture.repository.putMangaCover(MANGA_TITLE, ByteArrayInputStream(byteArrayOf(7, 8, 9)))
        val before = fixture.repository.stats().totalBytes

        val result = fixture.repository.clearCachedSources(
            MANGA_TITLE,
            setOf(
                ReaderCacheSourceIdentity(ReaderCacheVariantKind.PLUGIN, SOURCE_ID.toString()),
                ReaderCacheSourceIdentity(ReaderCacheVariantKind.THIRD_PARTY, "dav-c"),
            ),
        )

        val remaining = fixture.repository.listCachedManga().single().chapters.single().sources.single()
        assertEquals(ReaderCacheVariantKind.THIRD_PARTY, remaining.variantKind)
        assertEquals(SOURCE_ID.toString(), remaining.sourceKey)
        assertNotNull(fixture.repository.openCachedPage(sharedPage)?.use { it.readBytes() })
        assertNotNull(fixture.repository.readMangaCover(MANGA_TITLE))
        assertEquals(before - fixture.repository.stats().totalBytes, result.bytes)

        // Removing the final source also reclaims the cover, manga index, and unreferenced page data.
        val beforeLast = fixture.repository.stats().totalBytes
        val lastResult = fixture.repository.clearCachedSources(
            MANGA_TITLE,
            setOf(ReaderCacheSourceIdentity(ReaderCacheVariantKind.THIRD_PARTY, SOURCE_ID.toString())),
        )
        assertEquals(emptyList<ReaderCachedMangaSummary>(), fixture.repository.listCachedManga())
        assertNull(fixture.repository.readMangaCover(MANGA_TITLE))
        assertNull(fixture.repository.openCachedPage(sharedPage))
        assertEquals(beforeLast, lastResult.bytes)
        assertEquals(0L, fixture.repository.stats().totalBytes)
    }

    /**
     * Verifies that deleting every source and repeating the deletion does not modify unrelated caches.
     */
    @Test
    fun emptyAndRepeatedSourceDeletionAreNoOps() = runTest {
        val fixture = createFixture(this)
        val page = Page(0, "0", "https://example/noop/0")
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, listOf(page))
        fixture.repository.putPluginPage(SOURCE_ID, page.imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))
        val before = fixture.repository.stats().totalBytes
        assertEquals(ReaderCacheClearResult(0, 0L), fixture.repository.clearCachedSources(MANGA_TITLE, emptySet()))
        assertEquals(before, fixture.repository.stats().totalBytes)
        val sources = setOf(ReaderCacheSourceIdentity(ReaderCacheVariantKind.PLUGIN, SOURCE_ID.toString()))
        fixture.repository.clearCachedSources(MANGA_TITLE, sources)
        assertEquals(ReaderCacheClearResult(0, 0L), fixture.repository.clearCachedSources(MANGA_TITLE, sources))
    }

    /**
     * Verifies that deleting the last chapter through multi-select also removes the manga cover.
     */
    @Test
    fun deletingLastSourceChapterAlsoRemovesCover() = runTest {
        val fixture = createFixture(this)
        val page = Page(0, "0", "https://example/last-chapter/0")
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, listOf(page))
        fixture.repository.putPluginPage(SOURCE_ID, page.imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))
        fixture.repository.putMangaCover(MANGA_TITLE, ByteArrayInputStream(byteArrayOf(2, 3)))
        val chapterId = fixture.repository.listCachedManga().single().chapters.single().id
        val before = fixture.repository.stats().totalBytes

        val result = fixture.repository.clearCachedSourceChapters(
            MANGA_TITLE,
            setOf(chapterId),
            ReaderCacheVariantKind.PLUGIN,
            SOURCE_ID.toString(),
        )

        assertNull(fixture.repository.readMangaCover(MANGA_TITLE))
        assertEquals(before, result.bytes)
        assertEquals(0L, fixture.repository.stats().totalBytes)
    }

    /** Verifies that source summaries count all retained versions from the same source and deduplicate by cache key. */
    @Test
    fun sourceSummaryCountsAllContentVariants() = runTest {
        val fixture = createFixture(this)
        val firstPage = Page(0, "0", "https://example/variant/0")
        val secondPage = Page(1, "1", "https://example/variant/1")
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, listOf(firstPage))
        fixture.repository.putPluginPage(
            SOURCE_ID,
            firstPage.imageUrl!!,
            ByteArrayInputStream(byteArrayOf(1, 2)),
        )
        fixture.repository.savePluginManifest(
            MANGA_TITLE,
            fixture.chapter,
            SOURCE_ID,
            listOf(firstPage, secondPage),
        )
        fixture.repository.putPluginPage(
            SOURCE_ID,
            secondPage.imageUrl!!,
            ByteArrayInputStream(byteArrayOf(3, 4, 5)),
        )

        val manga = fixture.repository.listCachedManga().single()
        val source = manga.chapters.single().sources.single()

        assertEquals(5L, source.bytes)
        assertEquals(5L, manga.bytes)
        assertEquals(2, source.cachedPageCount)
        assertEquals(2, source.pageCount)
    }

    /** Verify that a single chapter retains all sources above the old ceiling. */
    @Test
    fun chapterCacheDoesNotLimitSourceCount() = runTest {
        val fixture = createFixture(this)
        repeat(12) { sourceIndex ->
            val sourceKey = "dav-$sourceIndex"
            val pageKey = fixture.repository.thirdPartyPageKey(
                sourceId = sourceKey,
                pathSegments = listOf("source", "manga", "chapter-$sourceIndex.cbz"),
                version = "etag-$sourceIndex",
                pageName = "001.webp",
            )
            fixture.repository.openOrCacheThirdPartyPage(pageKey, 1L) {
                ByteArrayInputStream(byteArrayOf(sourceIndex.toByte()))
            }.use { it.readBytes() }
            fixture.repository.saveThirdPartyManifest(
                mangaTitle = MANGA_TITLE,
                chapter = fixture.chapter,
                sourceKey = sourceKey,
                pages = listOf(ReaderCachedPage(0, "001.webp", cacheKey = pageKey)),
            )
        }

        val sources = fixture.repository.listCachedManga().single().chapters.single().sources

        assertEquals(12, sources.size)
        assertEquals((0 until 12).mapTo(mutableSetOf()) { "dav-$it" }, sources.mapTo(mutableSetOf()) { it.sourceKey })
    }

    /** Verify that the same source only keeps the latest and the old best readable version. */
    @Test
    fun sourceRefreshRetainsLatestAndBestReadableVariants() = runTest {
        val fixture = createFixture(this)
        val oldPages = listOf(
            Page(0, "old-0", "https://example/old/0"),
            Page(1, "old-1", "https://example/old/1"),
        )
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, oldPages)
        oldPages.forEachIndexed { index, page ->
            fixture.repository.putPluginPage(
                SOURCE_ID,
                page.imageUrl!!,
                ByteArrayInputStream(byteArrayOf(index.toByte())),
            )
        }
        val newPages = listOf(
            Page(0, "new-0", "https://example/new/0"),
            Page(1, "new-1", "https://example/new/1"),
        )

        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, newPages)

        assertEquals(
            newPages.map(Page::imageUrl),
            fixture.repository.getPluginPages(MANGA_TITLE, fixture.chapter, SOURCE_ID)?.map(Page::imageUrl),
        )
        assertEquals(
            oldPages.map(Page::imageUrl),
            fixture.repository.getReadableManifest(MANGA_TITLE, fixture.chapter)
                ?.pages
                ?.map(ReaderCachedPage::imageUrl),
        )

        newPages.forEachIndexed { index, page ->
            fixture.repository.putPluginPage(
                SOURCE_ID,
                page.imageUrl!!,
                ByteArrayInputStream(byteArrayOf((index + 10).toByte())),
            )
        }
        // The best version is reassessed when the same page structure is saved again, at which point the old complete version can be safely phased out.
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, newPages)

        assertEquals(
            newPages.map(Page::imageUrl),
            fixture.repository.getReadableManifest(MANGA_TITLE, fixture.chapter)
                ?.pages
                ?.map(ReaderCachedPage::imageUrl),
        )
        assertEquals(false, fixture.repository.containsPluginPage(SOURCE_ID, oldPages.first().imageUrl!!))
        assertEquals(false, fixture.repository.containsPluginPage(SOURCE_ID, oldPages.last().imageUrl!!))
    }

    /** Decoding is still normal when verifying that the initial chapter manifest lacks an optional source snapshot. */
    @Test
    fun initialManifestAllowsMissingOptionalSourceSnapshot() {
        val manifestJson = """
            {
              "version":1,
              "variantKind":"PLUGIN",
              "sourceKey":"100",
              "variantKey":"first-release",
              "updatedAtMillis":1,
              "pages":[]
            }
        """.trimIndent()

        val manifest = Json.decodeFromString<ReaderChapterManifest>(manifestJson)

        assertNull(manifest.sourceLabel)
        assertNull(manifest.chapterName)
    }

    /** Verify the caption of the manga to be removed with the manga-level cache clean-up. */
    @Test
    fun storesMangaCoverAndDeletesItWithMangaCache() = runTest {
        val fixture = createFixture(this)
        val page = Page(0, "0", "https://example/cover/0")
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, listOf(page))
        fixture.repository.putPluginPage(SOURCE_ID, page.imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))
        fixture.repository.putMangaCover(MANGA_TITLE, ByteArrayInputStream(byteArrayOf(7, 8, 9)))

        assertEquals(listOf<Byte>(7, 8, 9), fixture.repository.readMangaCover(MANGA_TITLE)?.toList())

        fixture.repository.clearCachedManga(MANGA_TITLE)

        assertNull(fixture.repository.readMangaCover(MANGA_TITLE))
    }

    /** Verifies that manga snapshots and stable chapter identities restore cache-only reading without a library lookup. */
    @Test
    fun cachedMangaSnapshotSupportsReadingOutsideLibrary() = runTest {
        val fixture = createFixture(this)
        val manga = mockk<Manga> {
            every { id } returns 88L
            every { source } returns SOURCE_ID
            every { title } returns MANGA_TITLE
            every { thumbnailUrl } returns "https://example/cover.jpg"
            every { viewerFlags } returns 7L
            every { author } returns "缓存作者"
            every { description } returns "第一段\n\n**第二段**"
            every { status } returns SManga.ONGOING.toLong()
        }
        val page = Page(0, "0", "https://example/standalone/0")
        fixture.repository.registerMangaSnapshot(manga, "缓存图源 (ZH)")
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, listOf(page))
        fixture.repository.putPluginPage(SOURCE_ID, page.imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))

        val summary = fixture.repository.getCachedManga(fixture.repository.mangaIdentity(MANGA_TITLE))
        val chapterId = summary?.chapters?.single()?.id

        assertEquals(88L, summary?.originMangaId)
        assertEquals(SOURCE_ID, summary?.sourceId)
        assertEquals("缓存图源 (ZH)", summary?.sourceLabel)
        assertEquals(SManga.ONGOING.toLong(), summary?.status)
        assertEquals("https://example/cover.jpg", summary?.thumbnailUrl)
        assertEquals(7L, summary?.viewerFlags)
        assertEquals("缓存作者", summary?.author)
        assertEquals("第一段\n\n**第二段**", summary?.description)
        assertNotNull(chapterId?.let(fixture.repository::getReadableManifest))

        fixture.repository.updateCachedViewerFlags(summary!!.identity, 11L)

        assertEquals(11L, fixture.repository.getCachedManga(summary.identity)?.viewerFlags)

        // Empty source metadata must not erase the snapshot; a new repository instance must still restore author and description independently.
        every { manga.author } returns " "
        every { manga.description } returns null
        every { manga.status } returns SManga.UNKNOWN.toLong()
        every { manga.thumbnailUrl } returns null
        fixture.repository.registerMangaSnapshot(manga, " ")
        val restoredRepository = createFixture(this).repository
        val restored = restoredRepository.getCachedManga(summary.identity)

        assertEquals("缓存作者", restored?.author)
        assertEquals("第一段\n\n**第二段**", restored?.description)
        assertEquals("https://example/cover.jpg", restored?.thumbnailUrl)
        assertEquals("缓存图源 (ZH)", restored?.sourceLabel)
        assertEquals(SManga.ONGOING.toLong(), restored?.status)

        // The old information should be replaced by the next valid snapshot after the source update status or name.
        every { manga.status } returns SManga.COMPLETED.toLong()
        restoredRepository.registerMangaSnapshot(manga, "更新后的图源")
        val updated = restoredRepository.getCachedManga(summary.identity)
        assertEquals("更新后的图源", updated?.sourceLabel)
        assertEquals(SManga.COMPLETED.toLong(), updated?.status)
    }

    /** Verifies that deleting a manga cache removes both page data and its management index. */
    @Test
    fun deletesAllCacheForManga() = runTest {
        val fixture = createFixture(this)
        val page = Page(0, "0", "https://example/delete/0")
        fixture.repository.savePluginManifest(MANGA_TITLE, fixture.chapter, SOURCE_ID, listOf(page))
        fixture.repository.putPluginPage(SOURCE_ID, page.imageUrl!!, ByteArrayInputStream(byteArrayOf(1)))

        val result = fixture.repository.clearCachedManga(MANGA_TITLE)

        assertEquals(true, result.entryCount > 0)
        assertEquals(false, fixture.repository.containsPluginPage(SOURCE_ID, page.imageUrl!!))
        assertEquals(emptyList<ReaderCachedMangaSummary>(), fixture.repository.listCachedManga())
    }

    /** Creates the cache, chapter-identity resolver, and serialization dependencies used by repository tests. */
    private fun createFixture(scope: TestScope): Fixture {
        val context = mockk<Context> {
            every { cacheDir } returns temporaryDirectory.resolve("cache")
            every { filesDir } returns temporaryDirectory.resolve("files")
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
    private fun createChapter(
        expectedMangaId: Long,
        expectedUrl: String,
        expectedName: String,
        expectedChapterNumber: Double = 51.0,
    ): Chapter {
        return mockk {
            every { mangaId } returns expectedMangaId
            every { url } returns expectedUrl
            every { name } returns expectedName
            every { scanlator } returns null
            every { chapterNumber } returns expectedChapterNumber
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

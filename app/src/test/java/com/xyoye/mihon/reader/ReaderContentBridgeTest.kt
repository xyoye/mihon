package com.xyoye.mihon.reader

import android.content.Context
import com.xyoye.mihon.cache.ReaderCacheAccess
import com.xyoye.mihon.cache.ReaderCacheRepository
import com.xyoye.mihon.cache.ReaderCacheVariantKind
import com.xyoye.mihon.cache.ReaderChapterManifest
import com.xyoye.mihon.thirdparty.content.ThirdPartyContentResolver
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.matchers.shouldBe
import io.mockk.Called
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.IOException

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies source-bridge fallback order, visible source reporting, cancellation, and cache-only behavior.
 */
class ReaderContentBridgeTest {
    /** Restoring resource expansion after testing to avoid affecting other tests. */
    @AfterEach
    fun tearDown() = unmockkStatic("tachiyomi.core.common.i18n.LocalizeKt")

    /** Releases the failed loader when the first entry fails and tries the next source sequentially. */
    @Test
    fun fallsBackAfterFirstOpenFailure() = runTest {
        val context = context()
        val resolver = mockk<ThirdPartyContentResolver>()
        every { resolver.getSourceOrder() } returns listOf(ContentSourceKind.PLUGIN, ContentSourceKind.LOCAL)
        val downloads = mockk<DownloadManager>()
        coEvery { downloads.isChapterDownloadedOnDisk(any(), any(), any(), any(), any()) } returns true
        val failed = mockk<PageLoader>(relaxed = true)
        coEvery { failed.getPages() } throws IOException("first open")
        val fallback = mockk<PageLoader>()
        val pages = listOf(ReaderPage(0))
        coEvery { fallback.getPages() } returns pages
        val bridge = ReaderContentBridge(
            context, downloads, mockk(), mockk(), Manga.create(), mockk(), resolver, mockk(), ReaderSourceRequest(),
        )
        val result = bridge.load(ReaderChapter(Chapter.create()), { _, _ -> failed }, { fallback })
        result shouldBe (fallback to pages)
        verify(exactly = 1) { failed.recycle() }
    }

    /** Specifies that the plugin source diagnosis fails to be reported directly and cannot be downloaded quietly back at cost. */
    @Test
    fun neverFallsBackFromExplicitSource() = runTest {
        val downloads = mockk<DownloadManager>()
        coEvery { downloads.isChapterDownloadedOnDisk(any(), any(), any(), any(), any()) } returns true
        val failed = mockk<PageLoader>(relaxed = true)
        coEvery { failed.getPages() } throws IOException("explicit source")
        var fallbackUsed = false
        val bridge = ReaderContentBridge(
            context(), downloads, mockk(), mockk(), Manga.create(), mockk(), mockk(), mockk(),
            ReaderSourceRequest(sourceOverride = ContentSourceKind.PLUGIN),
        )
        assertThrows<IOException> {
            bridge.load(ReaderChapter(Chapter.create()), { _, cacheFirst ->
                cacheFirst shouldBe false
                failed
            }, {
                fallbackUsed = true
                mockk()
            })
        }
        fallbackUsed shouldBe false
        verify(exactly = 1) { failed.recycle() }
    }

    /** Cancellations resulting from page exits must be disseminated up and not become the next source network request. */
    @Test
    fun propagatesCancellationWithoutFallback() = runTest {
        val resolver = mockk<ThirdPartyContentResolver>()
        every { resolver.getSourceOrder() } returns listOf(ContentSourceKind.PLUGIN, ContentSourceKind.LOCAL)
        val downloads = mockk<DownloadManager>()
        coEvery { downloads.isChapterDownloadedOnDisk(any(), any(), any(), any(), any()) } returns true
        val cancelled = mockk<PageLoader>(relaxed = true)
        coEvery { cancelled.getPages() } throws CancellationException("leave reader")
        var fallbackUsed = false
        val bridge = ReaderContentBridge(
            context(), downloads, mockk(), mockk(), Manga.create(), mockk(), resolver, mockk(), ReaderSourceRequest(),
        )
        assertThrows<CancellationException> {
            bridge.load(ReaderChapter(Chapter.create()), { _, _ -> cancelled }, {
                fallbackUsed = true
                mockk()
            })
        }
        fallbackUsed shouldBe false
        verify(exactly = 1) { cancelled.recycle() }
    }

    /** Cache Management portal only reads the manifest of specified sources and does not query the download directory or plugin source. */
    @Test
    fun standaloneCacheNeverQueriesNativeSources() = runTest {
        val repository = mockk<ReaderCacheRepository>()
        every { repository.getReadableManifest("chapter", ReaderCacheVariantKind.PLUGIN, "source") } returns
            ReaderChapterManifest(
                variantKind = ReaderCacheVariantKind.PLUGIN,
                sourceKey = "source",
                variantKey = "variant",
                updatedAtMillis = 1L,
                pages = emptyList(),
            )
        val downloads = mockk<DownloadManager>()
        val resolver = mockk<ThirdPartyContentResolver>()
        val bridge = ReaderContentBridge(
            context(), downloads, mockk<ReaderCacheAccess>(), repository, Manga.create(), mockk(), resolver, mockk(),
            ReaderSourceRequest(
                cacheMangaIdentity = "manga",
                cacheChapterIdentity = "chapter",
                cacheVariantKind = ReaderCacheVariantKind.PLUGIN,
                cacheSourceKey = "source",
                cacheSourceLabel = "snapshot source",
            ),
        )
        val chapter = ReaderChapter(Chapter.create().copy(url = "chapter"))
        bridge.load(chapter, { _, _ -> error("unexpected plugin access") }, { error("unexpected download access") })
            .second shouldBe emptyList()
        chapter.contentSourceLabel shouldBe "snapshot source"
        verify { downloads wasNot Called }
        verify { resolver wasNot Called }
    }

    /**
     * Dissociate Android Resource Parsing and Test Only Source Strategy.
     *
     * @return A context with a fixed source name.
     */
    private fun context(): Context {
        mockkStatic("tachiyomi.core.common.i18n.LocalizeKt")
        return mockk<Context>().also { context -> every { context.stringResource(any()) } returns "source" }
    }
}

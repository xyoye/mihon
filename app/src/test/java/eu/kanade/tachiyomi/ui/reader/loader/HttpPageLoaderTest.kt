package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import java.io.ByteArrayInputStream

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/15
 * desc  : Verifies that plugin chapter loading reuses or bypasses unified reader cache according to global source order.
 */
class HttpPageLoaderTest {

    /** When validating the cache priority, a plugin page that already exists in the body can be readable without a queue. */
    @Test
    fun restoresCachedPluginPagesWhenCacheIsPreferred() = runTest {
        val chapter = ReaderChapter(createChapter())
        val source = mockk<HttpSource> {
            every { id } returns SOURCE_ID
        }
        val chapterCache = mockk<ChapterCache> {
            every { getFreshPageListFromCache(MANGA_TITLE, chapter.chapter, SOURCE_ID) } returns
                listOf(Page(0, PAGE_URL, IMAGE_URL))
            every { isImageInCache(SOURCE_ID, IMAGE_URL) } returns true
            every { openImage(SOURCE_ID, IMAGE_URL) } returns ByteArrayInputStream(byteArrayOf(1, 2, 3))
        }
        val loader = HttpPageLoader(
            chapter = chapter,
            mangaTitle = MANGA_TITLE,
            source = source,
            chapterCache = chapterCache,
            appScope = backgroundScope,
            canLoadAhead = { false },
            preferReaderCache = true,
        )

        val pages = loader.getPages()

        pages.shouldHaveSize(1)
        pages.single().status shouldBe Page.State.Ready
        pages.single().stream!!.invoke().use { input -> input.readBytes().toList() } shouldBe listOf(1, 2, 3)
        coVerify(exactly = 0) { source.getPageList(any()) }
        loader.recycle()
    }

    /** Does not read the cache page manifest when validating the source priority of the plugin, but requests the plugin page manifest again. */
    @Test
    fun refreshesPageListWhenPluginIsPreferred() = runTest {
        val chapter = ReaderChapter(createChapter())
        val source = mockk<HttpSource> {
            every { id } returns SOURCE_ID
            coEvery { getPageList(any()) } returns emptyList()
        }
        val chapterCache = mockk<ChapterCache>()
        val loader = HttpPageLoader(
            chapter = chapter,
            mangaTitle = MANGA_TITLE,
            source = source,
            chapterCache = chapterCache,
            appScope = backgroundScope,
            canLoadAhead = { false },
            preferReaderCache = false,
        )

        loader.getPages() shouldHaveSize 0

        verify(exactly = 0) {
            chapterCache.getFreshPageListFromCache(any(), any(), any())
        }
        coVerify(exactly = 1) { source.getPageList(any()) }
        loader.recycle()
    }

    /** Creates test chapters with fields for which the plugin page request is available. */
    private fun createChapter(): Chapter {
        return Chapter.create().copy(
            id = 1L,
            mangaId = 2L,
            url = "/chapter/1",
            name = "第 1 话",
            chapterNumber = 1.0,
        )
    }

    companion object {
        private const val SOURCE_ID = 100L
        private const val MANGA_TITLE = "测试漫画"
        private const val PAGE_URL = "/chapter/1/page/1"
        private const val IMAGE_URL = "https://example.com/page-1.webp"
    }
}

package com.xyoye.mihon.reader

import com.xyoye.mihon.thirdparty.content.ThirdPartyPageLoader
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies page-load boundaries shared by viewers, avoiding off-screen network work and reusing prefetched pages.
 */
class ReaderPageLoadBridgeTest {
    /** The screen page is only waiting for a cache and is selected for the current page before allowing remote reading. */
    @Test
    fun waitsForCacheUntilPrioritized() = runTest {
        val loader = RemoteLoader()
        val page = page(loader)
        lateinit var bridge: ReaderPageLoadBridge
        bridge = ReaderPageLoadBridge(backgroundScope, { page }) { bridge.read() }
        bridge.bind()
        runCurrent()
        loader.remoteReads shouldBe 0
        loader.cachedReads shouldBe 0

        bridge.prioritize()
        runCurrent()
        loader.remoteReads shouldBe 1
        bridge.detach()
    }

    /** Decoding triggering the cache submission cannot be interrupted by descreening logic. */
    @Test
    fun preservesCachedDecodeWhenCurrentPageChanges() = runTest {
        val loader = RemoteLoader()
        val page = page(loader)
        var cancelled = false
        lateinit var bridge: ReaderPageLoadBridge
        bridge = ReaderPageLoadBridge(backgroundScope, { page }) {
            bridge.read()
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        bridge.bind()
        loader.cachedPageIndexes.value = setOf(0)
        runCurrent()
        bridge.cancelRemote()
        runCurrent()
        loader.cachedReads shouldBe 1
        loader.remoteReads shouldBe 0
        cancelled shouldBe false
        bridge.detach()
        runCurrent()
        cancelled shouldBe true
    }

    /** The remote reading should be terminated after the current page is off the screen, allowing restarting when re-checked. */
    @Test
    fun cancelsAndRestartsRemoteRead() = runTest {
        val loader = RemoteLoader()
        val page = page(loader)
        var started = 0
        var cancelled = 0
        val bridge = ReaderPageLoadBridge(backgroundScope, { page }) {
            started++
            try {
                awaitCancellation()
            } finally {
                cancelled++
            }
        }
        bridge.bind()
        bridge.prioritize()
        runCurrent()
        bridge.cancelRemote()
        runCurrent()
        cancelled shouldBe 1
        bridge.prioritize()
        runCurrent()
        started shouldBe 2
        bridge.detach()
    }

    /** The long line Holder can no longer respond to the cache submission of the old page after changing the tie. */
    @Test
    fun ignoresOldPageAfterRebind() = runTest {
        val oldLoader = RemoteLoader()
        val newLoader = RemoteLoader()
        var current = page(oldLoader)
        val decoded = mutableListOf<ReaderPage>()
        val bridge = ReaderPageLoadBridge(backgroundScope, { current }) { decoded += current }
        bridge.bind()
        runCurrent()
        current = page(newLoader)
        bridge.bind(changed = true)
        oldLoader.cachedPageIndexes.value = setOf(0)
        runCurrent()
        decoded shouldBe emptyList()
        newLoader.cachedPageIndexes.value = setOf(0)
        runCurrent()
        decoded shouldBe listOf(current)
        bridge.detach()
    }

    /** Pages that are shown should not repeat the request; replaced with a new page must reset the state of completion. */
    @Test
    fun resetsCompletionOnlyForDifferentPage() = runTest {
        var current = page(RemoteLoader())
        var starts = 0
        val bridge = ReaderPageLoadBridge(backgroundScope, { current }) { starts++ }
        bridge.bind()
        bridge.prioritize()
        runCurrent()
        bridge.complete()
        bridge.detach()
        bridge.attach()
        bridge.prioritize()
        runCurrent()
        starts shouldBe 1
        current = page(RemoteLoader())
        bridge.bind(changed = true)
        bridge.prioritize()
        runCurrent()
        starts shouldBe 2
        bridge.detach()
    }

    /** The original loader is still active when tied and does not await a third-party cache notification. */
    @Test
    fun startsNativePageImmediately() = runTest {
        val native = object : PageLoader() {
            override var isLocal = true
            override suspend fun getPages() = emptyList<ReaderPage>()
        }
        val page = page(native)
        var starts = 0
        val bridge = ReaderPageLoadBridge(backgroundScope, { page }) { starts++ }
        bridge.bind()
        runCurrent()
        starts shouldBe 1
        bridge.prioritize()
        runCurrent()
        starts shouldBe 1
        bridge.detach()
    }

    /**
     * Creates a page associated with the supplied loader.
     *
     * @param loader Page Source.
     * @return Test Page.
     */
    private fun page(loader: PageLoader): ReaderPage = ReaderPage(0).apply {
        chapter = ReaderChapter(Chapter.create()).also { it.pageLoader = loader }
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/18
     * desc  : Separately records remote reads and cache-write submissions.
     */
    private class RemoteLoader : PageLoader(), ThirdPartyPageLoader {
        override var isLocal = false
        override val thirdPartySourceId = "test"
        override val cachedPageIndexes = MutableStateFlow(emptySet<Int>())

        // Number of remote readings.
        var remoteReads = 0

        // Number of disk readings.
        var cachedReads = 0

        override suspend fun getPages() = emptyList<ReaderPage>()
        override fun onPageSelected(page: ReaderPage) = Unit
        override fun onChapterDeselected() = Unit
        override suspend fun readPage(page: ReaderPage): Buffer {
            remoteReads++
            return Buffer().writeUtf8("remote")
        }
        override suspend fun readCachedPage(page: ReaderPage): Buffer {
            cachedReads++
            return Buffer().writeUtf8("cached")
        }
    }
}

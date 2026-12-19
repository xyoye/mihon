package com.xyoye.mihon.manga

import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanSnapshot
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanner
import com.xyoye.mihon.thirdparty.content.ThirdPartySourceRefreshState
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferDirection
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferManager
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferState
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferTask
import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetMangaWithChapters
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.util.concurrent.atomic.AtomicInteger

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies that rapid cancellation and retry on the details screen cannot be overwritten by an older task and still preserves scan-failure feedback.
 */
class MangaThirdPartyCoordinatorTest {
    /** Retry immediately after cancellation, so that the completion of the old task does not clean up the new task or restore the old state. */
    @Test
    fun restartsImmediatelyAfterCancellation() = runTest {
        val scanner = mockk<ThirdPartyMangaScanner>()
        every { scanner.getCachedSnapshot(any(), any(), any()) } returns ThirdPartyMangaScanSnapshot()
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val secondResult = CompletableDeferred<ThirdPartyMangaScanSnapshot>()
        val scanAttempt = AtomicInteger()
        coEvery { scanner.scan(any(), any(), any()) } coAnswers {
            when (scanAttempt.getAndIncrement()) {
                // Keep the cancelled request suspended until its job propagates cancellation.
                0 -> {
                    firstStarted.complete(Unit)
                    awaitCancellation()
                }
                // Hold the replacement request so its refreshing state can be observed deterministically.
                else -> {
                    secondStarted.complete(Unit)
                    secondResult.await()
                }
            }
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = coordinator(backgroundScope, scanner, dispatcher = dispatcher)

        coordinator.refreshThirdPartySources()
        runCurrent()
        firstStarted.isCompleted shouldBe true
        coordinator.cancelThirdPartySourceRefresh()
        coordinator.uiState.first { it.refresh == ThirdPartySourceRefreshState.NOT_REFRESHED }

        coordinator.refreshThirdPartySources()
        runCurrent()
        secondStarted.isCompleted shouldBe true
        coordinator.uiState.first { it.refresh == ThirdPartySourceRefreshState.REFRESHING }
        secondResult.complete(ThirdPartyMangaScanSnapshot(hasEnabledSources = true, matchedChapterIds = setOf(9)))
        runCurrent()
        val result = coordinator.uiState.first {
            it.refresh == ThirdPartySourceRefreshState.COMPLETE && 9L in it.scan.matchedChapterIds
        }
        result.scan.matchedChapterIds shouldBe setOf(9L)
    }

    /** When an instance fails to scan, the titlebar should display a failure, while retaining the available matching provided by the scanner. */
    @Test
    fun keepsMatchesWhenScanReportsPartialFailure(): Unit = runBlocking {
        val scanner = mockk<ThirdPartyMangaScanner>()
        every { scanner.getCachedSnapshot(any(), any(), any()) } returns ThirdPartyMangaScanSnapshot()
        coEvery { scanner.scan(any(), any(), any()) } returns ThirdPartyMangaScanSnapshot(
            hasEnabledSources = true,
            matchedChapterIds = setOf(9L),
            failedSourceCount = 1,
            failedSourceIds = setOf("unreachable"),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = coordinator(scope, scanner)
            coordinator.refreshThirdPartySources()
            val result = withTimeout(5_000) {
                coordinator.uiState.first {
                    it.refresh == ThirdPartySourceRefreshState.FAILED && 9L in it.scan.matchedChapterIds
                }
            }
            result.scan.matchedChapterIds shouldBe setOf(9L)
        } finally {
            scope.cancel()
        }
    }

    /**
     * Upload completion and chapter-list changes must both update title-bar coverage using only current chapters in the numerator.
     */
    @Test
    fun updatesCoverageAfterUploadAndChapterListChanges(): Unit = runBlocking {
        val scanner = mockk<ThirdPartyMangaScanner>()
        every { scanner.getCachedSnapshot(any(), any(), any()) } returns ThirdPartyMangaScanSnapshot()
        coEvery { scanner.scan(any(), any(), any()) } returns ThirdPartyMangaScanSnapshot(
            hasEnabledSources = true,
            matchedChapterIds = setOf(9L, 99L),
        )
        val chapterIds = MutableStateFlow(setOf(9L, 10L, 11L, 12L))
        val task = ThirdPartyTransferTask(
            direction = ThirdPartyTransferDirection.UPLOAD,
            mangaId = 1L,
            mangaTitle = "漫画",
            chapterId = 10L,
            chapterName = "第10话",
            thirdPartySourceId = "dav",
        )
        val tasks = MutableStateFlow(listOf(task))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = coordinator(scope, scanner, chapterIds, tasks)
            coordinator.refreshThirdPartySources()
            val scanned = withTimeout(5_000) {
                coordinator.uiState.first {
                    it.refresh == ThirdPartySourceRefreshState.COMPLETE && it.syncCoverage.syncedChapters == 1
                }
            }
            scanned.syncCoverage.progress shouldBe 0.25f

            tasks.value = listOf(task.copy(state = ThirdPartyTransferState.COMPLETED))
            val uploaded = withTimeout(5_000) { coordinator.uiState.first { it.syncCoverage.syncedChapters == 2 } }
            uploaded.syncCoverage.progress shouldBe 0.5f

            chapterIds.value += 13L
            val updated = withTimeout(5_000) { coordinator.uiState.first { it.syncCoverage.totalChapters == 5 } }
            updated.syncCoverage.progress shouldBe 0.4f
        } finally {
            scope.cancel()
        }
    }

    /**
     * Creates a coordinator with controlled database flows and transfer queue state.
     *
     * @param scope Test Life Cycle.
     * @param scanner Controllable Scanning Service.
     * @param chapterIds The current manga full chapter identity is independent of the page filter.
     * @param tasks Controllable Transfer Tray.
     * @return Test Concoder.
     */
    private fun coordinator(
        scope: CoroutineScope,
        scanner: ThirdPartyMangaScanner,
        chapterIds: MutableStateFlow<Set<Long>> = MutableStateFlow(emptySet()),
        tasks: MutableStateFlow<List<ThirdPartyTransferTask>> = MutableStateFlow(emptyList()),
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): MangaThirdPartyCoordinator {
        val manga = Manga.create().copy(id = 1L, source = 2L)
        val getManga = mockk<GetMangaWithChapters>()
        coEvery { getManga.subscribe(1L, false) } returns chapterIds.map { ids ->
            manga to ids.map { Chapter.create().copy(id = it) }
        }
        val sources = mockk<SourceManager>()
        coEvery { sources.getOrStub(2L) } returns mockk<Source>()
        val transfers = mockk<ThirdPartyTransferManager>()
        every { transfers.tasks } returns tasks
        return MangaThirdPartyCoordinator(1L, scope, getManga, sources, scanner, transfers, dispatcher)
    }
}

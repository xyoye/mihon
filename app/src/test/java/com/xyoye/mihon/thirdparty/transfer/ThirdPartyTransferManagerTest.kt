package com.xyoye.mihon.thirdparty.transfer

import android.content.Context
import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.content.WebDavChapterSyncer
import eu.kanade.tachiyomi.data.download.DownloadManager
import io.kotest.matchers.shouldBe
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/09
 * @desc Verifies chapter download routing and fallback behavior after third-party failures.
 */
class ThirdPartyTransferManagerTest {
    /** Dissociate foreground Walker to start, avoid unit test access to Android WorkManager. */
    @BeforeEach
    fun setUp() {
        mockkObject(ThirdPartyTransferWorker.Companion)
        every { ThirdPartyTransferWorker.start(any()) } returns Unit
    }

    /** Restore the Worker companion to avoid influencing other tests. */
    @AfterEach
    fun tearDown() {
        unmockkObject(ThirdPartyTransferWorker.Companion)
    }

    /** Validates the obvious plugin route to download directly on top of the original and does not create a third-party task. */
    @Test
    fun explicitPluginRouteBypassesThirdPartyQueue() = runTest {
        val fixture = createFixture()
        val chapterId = fixture.chapter.id

        fixture.manager.routeDownloads(
            manga = fixture.manga,
            chapters = listOf(fixture.chapter),
            prioritize = true,
            route = ThirdPartyDownloadRoute.PLUGIN_ONLY,
        )

        coVerify(exactly = 1) { fixture.downloadManager.startDownloadNow(chapterId) }
        fixture.manager.tasks.value shouldBe emptyList()
    }

    /** Validates the obvious third-party route by creating a permanent task that prohibits the return of the plugin source. */
    @Test
    fun explicitThirdPartyRouteDisablesFailureFallback() = runTest {
        val fixture = createFixture()

        fixture.manager.routeDownloads(
            manga = fixture.manga,
            chapters = listOf(fixture.chapter),
            prioritize = true,
            route = ThirdPartyDownloadRoute.THIRD_PARTY_ONLY,
        )

        val task = fixture.manager.tasks.value.single()
        task.direction shouldBe ThirdPartyTransferDirection.DOWNLOAD
        task.fallbackToPluginOnFailure shouldBe false
        verify(exactly = 1) { ThirdPartyTransferWorker.start(any()) }
    }

    /** Validates the autopath to create a third-party task that allows the plugin source to be returned. */
    @Test
    fun automaticRouteRetainsPluginFallback() = runTest {
        val fixture = createFixture()

        fixture.manager.routeDownloads(
            manga = fixture.manga,
            chapters = listOf(fixture.chapter),
            route = ThirdPartyDownloadRoute.AUTO,
        )

        fixture.manager.tasks.value.single().fallbackToPluginOnFailure shouldBe true
    }

    /** Verifies that downloading immediately moves an existing queued task to the front while preserving its source policy. */
    @Test
    fun promotesQueuedThirdPartyTaskForImmediateDownload() = runTest {
        val first = task(id = "first", chapterId = 1L)
        val target = task(id = "target", chapterId = 2L, fallbackToPluginOnFailure = false)
        val last = task(id = "last", chapterId = 3L)
        val fixture = createFixture(initialTasks = listOf(first, target, last))

        fixture.manager.routeDownloads(
            manga = fixture.manga,
            chapters = listOf(fixture.chapter),
            prioritize = true,
            route = ThirdPartyDownloadRoute.AUTO,
        )

        fixture.manager.tasks.value.map(ThirdPartyTransferTask::id) shouldBe listOf("target", "first", "last")
        fixture.manager.tasks.value.first().fallbackToPluginOnFailure shouldBe false
    }

    /** Verifies that downloading immediately only reorders queued tasks and does not preempt the active third-party task. */
    @Test
    fun movesQueuedTaskAfterCurrentTaskForImmediateDownload() = runTest {
        val active = task(id = "active", chapterId = 1L, state = ThirdPartyTransferState.TRANSFERRING)
        val firstQueued = task(id = "first_queued", chapterId = 3L)
        val target = task(id = "target", chapterId = 2L, fallbackToPluginOnFailure = false)
        val fixture = createFixture(initialTasks = listOf(active, firstQueued, target))

        fixture.manager.routeDownloads(
            manga = fixture.manga,
            chapters = listOf(fixture.chapter),
            prioritize = true,
            route = ThirdPartyDownloadRoute.AUTO,
        )

        fixture.manager.tasks.value.map(ThirdPartyTransferTask::id) shouldBe
            listOf("active", "target", "first_queued")
    }

    /** Validation of repeated triggers for immediate downloads does not repeat creation or continue to change third-party waiting queues. */
    @Test
    fun repeatedImmediateDownloadKeepsQueueIdempotent() = runTest {
        val first = task(id = "first", chapterId = 1L)
        val target = task(id = "target", chapterId = 2L)
        val fixture = createFixture(initialTasks = listOf(first, target))

        repeat(2) {
            fixture.manager.routeDownloads(
                manga = fixture.manga,
                chapters = listOf(fixture.chapter),
                prioritize = true,
                route = ThirdPartyDownloadRoute.AUTO,
            )
        }

        fixture.manager.tasks.value.map(ThirdPartyTransferTask::id) shouldBe listOf("target", "first")
    }

    /** Validation failed task removes the record and is consistent with the cancellation of the original download queue. */
    @Test
    fun removesFailedTaskWhenCancelled() = runTest {
        val failed = task(id = "failed", chapterId = 1L, state = ThirdPartyTransferState.FAILED)
        val queued = task(id = "queued", chapterId = 2L)
        val fixture = createFixture(initialTasks = listOf(failed, queued))

        fixture.manager.cancel(failed.id)

        fixture.manager.tasks.value shouldBe listOf(queued)
    }

    /** Creates the dependencies for download route testing. */
    private fun createFixture(initialTasks: List<ThirdPartyTransferTask> = emptyList()): Fixture {
        val context = mockk<Context>(relaxed = true)
        val preferenceStore = InMemoryPreferenceStore()
        val preferences = ThirdPartySourcePreferences(preferenceStore, Json { ignoreUnknownKeys = true })
        val store = mockk<ThirdPartyTransferStore> {
            every { load() } returns initialTasks
            every { save(any()) } returns Unit
        }
        val manga = mockk<Manga> {
            every { id } returns 1L
            every { title } returns "漫画"
        }
        val chapter = mockk<Chapter> {
            every { id } returns 2L
            every { name } returns "第 1 话"
        }
        val downloadManager = mockk<DownloadManager>(relaxed = true)
        val manager = ThirdPartyTransferManager(
            context = context,
            preferences = preferences,
            store = store,
            getManga = mockk<GetManga>(),
            getChapter = mockk<GetChapter>(),
            sourceManager = mockk<SourceManager>(),
            downloadManager = downloadManager,
            chapterSyncer = mockk<WebDavChapterSyncer>(),
            chapterDownloader = mockk<WebDavChapterDownloader>(),
        )
        return Fixture(manager, downloadManager, manga, chapter)
    }

    /** Create a third-party download task to verify the queue order. */
    private fun task(
        id: String,
        chapterId: Long,
        state: ThirdPartyTransferState = ThirdPartyTransferState.QUEUED,
        fallbackToPluginOnFailure: Boolean = true,
    ): ThirdPartyTransferTask {
        return ThirdPartyTransferTask(
            id = id,
            direction = ThirdPartyTransferDirection.DOWNLOAD,
            mangaId = 1L,
            mangaTitle = "漫画",
            chapterId = chapterId,
            chapterName = "第 $chapterId 话",
            fallbackToPluginOnFailure = fallbackToPluginOnFailure,
            state = state,
        )
    }

    /**
     * @author xyoye1997@outlook.com
     * @time 2026/12/09
     * @desc Holds dependencies used by download-routing tests.
     */
    private data class Fixture(
        // Monitored Transfer Manager.
        val manager: ThirdPartyTransferManager,
        // Verify the original manager used for the plugin download.
        val downloadManager: DownloadManager,
        // Test manga.
        val manga: Manga,
        // Test chapter.
        val chapter: Chapter,
    )
}

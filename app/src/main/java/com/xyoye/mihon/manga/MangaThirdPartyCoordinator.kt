package com.xyoye.mihon.manga

import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanSnapshot
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanner
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import com.xyoye.mihon.thirdparty.content.ThirdPartySourceRefreshState
import com.xyoye.mihon.thirdparty.content.reconcileConfirmedMatches
import com.xyoye.mihon.thirdparty.content.withMatchedChapter
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyDownloadRoute
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferDirection
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferManager
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferState
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferTask
import eu.kanade.tachiyomi.data.download.model.Download
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetMangaWithChapters
import tachiyomi.domain.source.service.SourceManager

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Coordinates third-party scanning, upload state, and download routing for manga details without owning UI or navigation.
 */
class MangaThirdPartyCoordinator(
    // Current manga ID.
    private val mangaId: Long,
    // Detail-screen lifecycle scope provided by the ViewModel.
    private val viewModelScope: CoroutineScope,
    // Reads the latest manga and chapters.
    private val getMangaAndChapters: GetMangaWithChapters,
    // Resolves plugin sources.
    private val sourceManager: SourceManager,
    // Third-party scan service.
    private val thirdPartyMangaScanner: ThirdPartyMangaScanner,
    // Upload and download task service.
    private val thirdPartyTransferManager: ThirdPartyTransferManager,
    // Runs blocking scan work off the UI thread while allowing deterministic test scheduling.
    private val scanDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    // Show the persisted scan snapshot immediately, then replace it with the background scan result.
    private val thirdPartyScanSnapshot = MutableStateFlow(ThirdPartyMangaScanSnapshot())

    // Keep successful uploads in a confirmation overlay until a later scan observes them, preventing stale concurrent scans from reverting UI state.
    private val confirmedUploadMatches = MutableStateFlow(emptyMap<String, Set<Long>>())

    // Merge persisted scan results with upload confirmations from this session for detail-screen consumers.
    private val effectiveThirdPartyScanSnapshot = combine(
        thirdPartyScanSnapshot,
        confirmedUploadMatches,
    ) { snapshot, confirmedMatches ->
        confirmedMatches.entries.fold(snapshot) { current, (sourceId, chapterIds) ->
            chapterIds.fold(current) { result, chapterId ->
                result.withMatchedChapter(sourceId, chapterId)
            }
        }
    }

    // Latest refresh state shown by the toolbar cloud icon.
    private val thirdPartySourceRefreshState = MutableStateFlow(ThirdPartySourceRefreshState.NOT_REFRESHED)

    // Automatic and manual scans share one job to avoid duplicate directory requests for the same manga.
    private var thirdPartyScanJob: Job? = null

    // Preserve the stable pre-scan state so cancellation can restore it without racing repeated taps.
    private var thirdPartySourceRefreshStateBeforeScan = ThirdPartySourceRefreshState.NOT_REFRESHED

    // Upload state is independent of scan presentation and aggregates all target tasks for each chapter.
    private val thirdPartyUploadUiState = thirdPartyTransferManager.tasks
        .map { tasks ->
            val activeTasks = tasks.filter { task ->
                task.mangaId == mangaId &&
                    task.direction == ThirdPartyTransferDirection.UPLOAD &&
                    !task.isTerminal()
            }
            val activeGroupIds = activeTasks.mapTo(HashSet()) { it.groupId }
            val progressByChapterId = tasks
                .filter { task ->
                    task.mangaId == mangaId &&
                        task.direction == ThirdPartyTransferDirection.UPLOAD &&
                        task.groupId in activeGroupIds
                }
                .groupBy(ThirdPartyTransferTask::chapterId)
                .mapNotNull { (chapterId, chapterTasks) ->
                    val taskProgress = chapterTasks.map(ThirdPartyTransferTask::uploadProgressFraction)
                    // Keep indeterminate progress when any active target cannot report a total.
                    val progress = taskProgress.takeIf { values -> values.all { it != null } }
                        ?.filterNotNull()
                        ?.average()
                        ?.toFloat()
                    progress?.let { chapterId to it }
                }
                .toMap()
            ThirdPartyUploadUiState(
                syncingChapterIds = activeTasks.mapTo(HashSet()) { it.chapterId },
                progressByChapterId = progressByChapterId,
            )
        }
        .distinctUntilChanged()

    // Recalculate coverage only from chapter IDs and matches, not from every upload byte update.
    private val scanWithCoverage = combine(
        effectiveThirdPartyScanSnapshot,
        flow { emitAll(getMangaAndChapters.subscribe(mangaId, applyScanlatorFilter = false)) }
            .map { (_, chapters) -> chapters.mapTo(HashSet()) { it.id } }
            .distinctUntilChanged(),
    ) { scan, chapterIds ->
        scan to ThirdPartyMangaSyncCoverage.from(chapterIds, scan.matchedChapterIds)
    }

    // Expose one third-party state object to the detail UI.
    val uiState = combine(
        scanWithCoverage,
        thirdPartySourceRefreshState,
        thirdPartyUploadUiState,
    ) { (scan, coverage), refresh, upload ->
        ThirdPartyMangaUiState(
            scan = scan,
            refresh = refresh,
            syncingChapterIds = upload.syncingChapterIds,
            progressByChapterId = upload.progressByChapterId,
            syncCoverage = coverage,
        )
    }

    init {
        viewModelScope.launch {
            var observedStates = thirdPartyTransferManager.tasks.value.associate { it.id to it.state }
            thirdPartyTransferManager.tasks.collect { tasks ->
                val successfulTasks = tasks.filter { task ->
                    task.mangaId == mangaId &&
                        task.direction == ThirdPartyTransferDirection.UPLOAD &&
                        task.state in SUCCESSFUL_UPLOAD_STATES &&
                        observedStates[task.id] !in SUCCESSFUL_UPLOAD_STATES
                }
                observedStates = tasks.associate { it.id to it.state }
                successfulTasks.forEach { task ->
                    val sourceId = task.thirdPartySourceId ?: return@forEach
                    confirmedUploadMatches.update { matches ->
                        matches + (sourceId to (matches[sourceId].orEmpty() + task.chapterId))
                    }
                }
            }
        }
    }

    // Expose only active third-party download tasks.
    val downloads = thirdPartyTransferManager.tasks.map { tasks ->
        tasks.filter { it.direction == ThirdPartyTransferDirection.DOWNLOAD && !it.isTerminal() }
    }

    /**
     * Projects third-party downloads into upstream download state while preserving completed on-disk state.
     *
     * @param states Latest upstream download states.
     * @param queuedChapterIds Chapter IDs still present in the upstream queue.
     * @param tasks Active third-party download tasks.
     * @param progress Upstream progress map, updated only for active downloads.
     * @return Combined state for both queues.
     */
    fun mergeDownloadStates(
        states: Map<Long, Download.State>,
        queuedChapterIds: Set<Long>,
        tasks: List<ThirdPartyTransferTask>,
        progress: MutableMap<Long, Int>,
    ): Map<Long, Download.State> {
        val projected = tasks.associate { task ->
            val state = when (task.state) {
                // Queued third-party tasks use the upstream queue icon.
                ThirdPartyTransferState.QUEUED -> Download.State.QUEUE
                // Preparation, transfer, and verification all remain active download states.
                ThirdPartyTransferState.PREPARING,
                ThirdPartyTransferState.TRANSFERRING,
                ThirdPartyTransferState.VERIFYING,
                -> Download.State.DOWNLOADING
                // Paused and failed tasks no longer show active progress.
                else -> Download.State.NOT_DOWNLOADED
            }
            if (state == Download.State.DOWNLOADING) {
                progress[task.chapterId] = if (task.progressTotal > 0) {
                    (task.progressCurrent * 100 / task.progressTotal).toInt()
                } else {
                    0
                }
            }
            task.chapterId to state
        }
        return states.filterKeys { it in queuedChapterIds || it in projected } + projected
    }

    /**
     * Routes chapter downloads according to the selected source policy.
     *
     * @param manga Manga information.
     * @param chapters Chapters to download.
     * @param prioritize Whether to promote the tasks ahead of other queued work.
     * @param route Source-selection policy.
     */
    suspend fun routeDownloads(
        manga: tachiyomi.domain.manga.model.Manga,
        chapters: List<tachiyomi.domain.chapter.model.Chapter>,
        prioritize: Boolean,
        route: ThirdPartyDownloadRoute,
    ) = thirdPartyTransferManager.routeDownloads(manga, chapters, prioritize, route)

    /**
     * Cancel the active third-party download of the current chapter.
     *
     * @param chapterId Chapter ID.
     * @return Returns true when the task exists and is cancelled.
     */
    suspend fun cancelDownload(chapterId: Long): Boolean {
        val task = thirdPartyTransferManager.tasks.value.firstOrNull {
            it.chapterId == chapterId && it.direction == ThirdPartyTransferDirection.DOWNLOAD && !it.isTerminal()
        } ?: return false
        thirdPartyTransferManager.cancel(task.id)
        return true
    }

    /**
     * Loads cached matches and scans the current manga's third-party directories.
     */
    fun refreshThirdPartySources() {
        if (thirdPartyScanJob?.isActive == true) return
        thirdPartySourceRefreshStateBeforeScan = thirdPartySourceRefreshState.value
        thirdPartySourceRefreshState.value = ThirdPartySourceRefreshState.REFRESHING
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            refreshThirdPartySourcesNow()
        }
        thirdPartyScanJob = job
        job.invokeOnCompletion {
            // Completion of an older job must not clear a newer job that started immediately afterward.
            if (thirdPartyScanJob === job) {
                thirdPartyScanJob = null
            }
        }
        job.start()
    }

    /**
     * Starts a refresh or cancels the active third-party scan according to current state.
     */
    fun toggleThirdPartySourceRefresh() {
        val activeJob = thirdPartyScanJob
        if (activeJob?.isActive == true) {
            cancelThirdPartySourceRefresh()
            return
        }
        refreshThirdPartySources()
    }

    /**
     * Cancels the shared scan used by both page exit and the toolbar action.
     */
    fun cancelThirdPartySourceRefresh() {
        val job = thirdPartyScanJob ?: return
        job.cancel()
        // Allow an immediate new scan; identity checks ignore completion from the cancelled job.
        if (thirdPartyScanJob === job) {
            thirdPartyScanJob = null
            thirdPartySourceRefreshState.value = thirdPartySourceRefreshStateBeforeScan
        }
    }

    /** Updates the third-party source scan status based on the latest chapter list in the database. */
    private suspend fun refreshThirdPartySourcesNow() {
        try {
            // Match the same complete chapter list used by the library, independent of scanlator filtering in the UI.
            val (manga, chapters) = getMangaAndChapters.subscribe(mangaId, applyScanlatorFilter = false).first()
            val source = sourceManager.getOrStub(manga.source)
            val cached = withContext(scanDispatcher) {
                thirdPartyMangaScanner.getCachedSnapshot(manga, chapters, source)
            }
            thirdPartyScanSnapshot.value = cached
            val snapshot = withContext(scanDispatcher) {
                thirdPartyMangaScanner.scan(manga, chapters, source)
            }
            thirdPartyScanSnapshot.value = snapshot
            confirmedUploadMatches.update(snapshot::reconcileConfirmedMatches)
            thirdPartySourceRefreshState.value = if (snapshot.failedSourceCount > 0) {
                ThirdPartySourceRefreshState.FAILED
            } else {
                ThirdPartySourceRefreshState.COMPLETE
            }
        } catch (error: CancellationException) {
            // User cancellation and page exit are not failures; the caller restores the pre-scan state.
            throw error
        } catch (error: Exception) {
            // Preparation and aggregation errors outside the scanner still require toolbar feedback.
            thirdPartySourceRefreshState.value = ThirdPartySourceRefreshState.FAILED
            logcat(LogPriority.ERROR, error) { "Failed to refresh third-party sources" }
        }
    }
}

private val SUCCESSFUL_UPLOAD_STATES = setOf(
    ThirdPartyTransferState.COMPLETED,
    ThirdPartyTransferState.SKIPPED,
)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/08
 * desc  : Aggregates active upload state and determinate chapter progress for manga details.
 */
private data class ThirdPartyUploadUiState(
    // Chapter IDs with at least one active upload target.
    val syncingChapterIds: Set<Long>,
    // Aggregate progress for chapters whose active targets all report a total.
    val progressByChapterId: Map<Long, Float>,
)

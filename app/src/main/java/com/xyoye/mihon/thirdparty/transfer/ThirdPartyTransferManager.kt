package com.xyoye.mihon.thirdparty.transfer

import android.content.Context
import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.content.ChapterSyncResult
import com.xyoye.mihon.thirdparty.content.WebDavChapterSyncer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.util.UUID

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/07
 * desc  : Manages the persistent third-party upload/download queue and plugin fallback after eligible download failures.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyTransferManager(
    private val context: Context,
    private val preferences: ThirdPartySourcePreferences,
    private val store: ThirdPartyTransferStore,
    private val getManga: GetManga,
    private val getChapter: GetChapter,
    private val sourceManager: SourceManager,
    private val downloadManager: DownloadManager,
    private val chapterSyncer: WebDavChapterSyncer,
    private val chapterDownloader: WebDavChapterDownloader,
) {
    // Queue updates, task acquisition, and high-frequency progress updates share one lock so cancellation cannot be overwritten.
    private val queueMutex = Mutex()
    private val _tasks = MutableStateFlow(store.load())
    val tasks: StateFlow<List<ThirdPartyTransferTask>> = _tasks.asStateFlow()

    /**
     * Adds chapters to multi-target synchronization queues.
     *
     * @param manga Manga information.
     * @param chapters To synchronize the chapter.
     * @param sourceIds The identifier for the target third-party instance.
     * @param deleteLocalAfterSuccess Whether to delete the original local download after all targets in the same chapter have been successful.
     */
    suspend fun enqueueUploads(
        manga: Manga,
        chapters: List<Chapter>,
        sourceIds: Set<String>,
        deleteLocalAfterSuccess: Boolean,
    ) {
        val instances = preferences.settings.get().instances.associateBy { it.id }
        val additions = chapters.flatMap { chapter ->
            val groupId = UUID.randomUUID().toString()
            sourceIds.mapNotNull { sourceId ->
                val instance = instances[sourceId]?.takeIf { it.enabled } ?: return@mapNotNull null
                ThirdPartyTransferTask(
                    groupId = groupId,
                    direction = ThirdPartyTransferDirection.UPLOAD,
                    mangaId = manga.id,
                    mangaTitle = manga.title,
                    chapterId = chapter.id,
                    chapterName = chapter.name,
                    thirdPartySourceId = instance.id,
                    thirdPartySourceName = instance.name,
                    deleteLocalAfterSuccess = deleteLocalAfterSuccess,
                )
            }
        }
        if (additions.isEmpty()) return
        updateTasks { current -> current + additions }
        ThirdPartyTransferWorker.start(context)
    }

    /**
     * Distribute downloads to third party or original plugin queues by the specified source route.
     *
     * @param manga Manga information.
     * @param chapters To be downloaded.
     * @param prioritize Whether to place the task at the front of the current third party queue.
     */
    suspend fun routeDownloads(manga: Manga, chapters: List<Chapter>, prioritize: Boolean = false) {
        if (!preferences.downloadFromThirdParty.get()) {
            if (prioritize && chapters.size == 1) {
                downloadManager.startDownloadNow(chapters.single().id)
            } else {
                downloadManager.downloadChapters(manga, chapters)
            }
            return
        }
        val additions = chapters.map { chapter ->
            ThirdPartyTransferTask(
                direction = ThirdPartyTransferDirection.DOWNLOAD,
                mangaId = manga.id,
                mangaTitle = manga.title,
                chapterId = chapter.id,
                chapterName = chapter.name,
            )
        }
        updateTasks { current ->
            val activeChapterIds = current.filterNot(ThirdPartyTransferTask::isTerminal).mapTo(mutableSetOf()) {
                it.chapterId
            }
            val filteredAdditions = additions.filterNot { it.chapterId in activeChapterIds }
            if (prioritize) filteredAdditions + current else current + filteredAdditions
        }
        ThirdPartyTransferWorker.start(context)
    }

    /** Start or Restore Queue. */
    fun resume() {
        ThirdPartyTransferWorker.start(context)
    }

    /** Pause Queue and the current task will be restored to waiting status. */
    fun pause() {
        ThirdPartyTransferWorker.stop(context)
    }

    /**
     * Cancels the assignment.
     *
     * @param taskId Task identifier.
     */
    suspend fun cancel(taskId: String) {
        updateTasks { tasks ->
            tasks.map { task ->
                if (task.id == taskId && !task.isTerminal()) {
                    task.copy(
                        state = ThirdPartyTransferState.CANCELLED,
                        completedAtMillis = System.currentTimeMillis(),
                    )
                } else {
                    task
                }
            }
        }
    }

    /** Cancel all open tasks. */
    suspend fun cancelAll() {
        ThirdPartyTransferWorker.stop(context)
        updateTasks { tasks ->
            tasks.map { task ->
                if (task.isTerminal()) {
                    task
                } else {
                    task.copy(
                        state = ThirdPartyTransferState.CANCELLED,
                        completedAtMillis = System.currentTimeMillis(),
                    )
                }
            }
        }
    }

    /**
     * Retry failed, cancelled or retreated tasks.
     *
     * @param taskId Task identifier.
     */
    suspend fun retry(taskId: String) {
        updateTasks { tasks ->
            tasks.map { task ->
                if (task.id == taskId && task.state in RETRYABLE_STATES) {
                    task.copy(
                        state = ThirdPartyTransferState.QUEUED,
                        progressCurrent = 0,
                        progressTotal = 0,
                        progressUnit = ThirdPartyTransferProgressUnit.NONE,
                        failureReason = null,
                        completedAtMillis = null,
                    )
                } else {
                    task
                }
            }
        }
        ThirdPartyTransferWorker.start(context)
    }

    /** Clears all terminal tasks. */
    suspend fun clearFinished() {
        updateTasks { tasks -> tasks.filterNot(ThirdPartyTransferTask::isTerminal) }
    }

    /**
     * Tasks by Walker until the queue is exhausted or the Worker is cancelled.
     */
    suspend fun runUntilIdle() {
        while (true) {
            val task = queueMutex.withLock {
                _tasks.value.firstOrNull { it.state == ThirdPartyTransferState.QUEUED }
            } ?: return
            try {
                execute(task)
            } catch (error: CancellationException) {
                if (tasks.value.firstOrNull { it.id == task.id }?.state == ThirdPartyTransferState.CANCELLED) {
                    continue
                }
                // Keep a task while the system or user is paused, next time the Walker is securely retryed from the top.
                updateTask(task.id) { current ->
                    if (current.state == ThirdPartyTransferState.CANCELLED) {
                        current
                    } else {
                        current.copy(
                            state = ThirdPartyTransferState.QUEUED,
                            progressCurrent = 0,
                            progressTotal = 0,
                            progressUnit = ThirdPartyTransferProgressUnit.NONE,
                        )
                    }
                }
                throw error
            }
        }
    }

    /** Performs individual upload or download tasks. */
    private suspend fun execute(task: ThirdPartyTransferTask) {
        val manga = getManga.await(task.mangaId)
        val chapter = getChapter.await(task.chapterId)
        val source = manga?.let { sourceManager.get(it.source) }
        if (manga == null || chapter == null || source == null) {
            finish(task.id, ThirdPartyTransferState.FAILED, "content_removed")
            return
        }
        when (task.direction) {
            ThirdPartyTransferDirection.UPLOAD -> executeUpload(task, manga, chapter, source)
            ThirdPartyTransferDirection.DOWNLOAD -> executeDownload(task, manga, chapter, source)
        }
    }

    /** Perform upload tasks and process local deletions after all of the same groups have been successful. */
    private suspend fun executeUpload(
        task: ThirdPartyTransferTask,
        manga: Manga,
        chapter: Chapter,
        source: eu.kanade.tachiyomi.source.Source,
    ) {
        val sourceId = task.thirdPartySourceId
        if (sourceId == null) {
            finish(task.id, ThirdPartyTransferState.FAILED, "source_unavailable")
            return
        }
        val result = chapterSyncer.sync(sourceId, manga, chapter, source) { progress ->
            updateProgress(task.id, progress)
        }
        when (result) {
            ChapterSyncResult.Success -> finish(task.id, ThirdPartyTransferState.COMPLETED)
            ChapterSyncResult.Skipped -> finish(task.id, ThirdPartyTransferState.SKIPPED)
            is ChapterSyncResult.Failed -> finish(task.id, ThirdPartyTransferState.FAILED, result.reason)
        }
        deleteLocalIfGroupCompleted(task.groupId, manga, chapter, source)
    }

    /** Execute third-party downloads; hands the chapter over to the plugin downloader when remote is not available. */
    private suspend fun executeDownload(
        task: ThirdPartyTransferTask,
        manga: Manga,
        chapter: Chapter,
        source: eu.kanade.tachiyomi.source.Source,
    ) {
        val result = chapterDownloader.download(
            manga = manga,
            chapter = chapter,
            source = source,
            onSourceChanged = { remote ->
                updateTask(task.id, persist = false) { current ->
                    current.copy(
                        thirdPartySourceId = remote.source.id,
                        thirdPartySourceName = remote.source.name,
                    )
                }
            },
            onProgress = { progress -> updateProgress(task.id, progress) },
        )
        when (result) {
            ThirdPartyDownloadResult.Success -> finish(task.id, ThirdPartyTransferState.COMPLETED)
            ThirdPartyDownloadResult.Unavailable -> fallbackToPlugin(task.id, manga, chapter)
            is ThirdPartyDownloadResult.Failed -> fallbackToPlugin(task.id, manga, chapter, result.reason)
        }
    }

    /** After third party candidates are exhausted, join the original queue and record the reasons for the rectification that can be diagnosed. */
    private suspend fun fallbackToPlugin(
        taskId: String,
        manga: Manga,
        chapter: Chapter,
        reason: String? = null,
    ) {
        downloadManager.downloadChapters(manga, listOf(chapter))
        finish(taskId, ThirdPartyTransferState.FALLBACK_TO_PLUGIN, reason)
    }

    /** Local downloads are allowed to be deleted only after all targets have been completed or skipped. */
    private suspend fun deleteLocalIfGroupCompleted(
        groupId: String,
        manga: Manga,
        chapter: Chapter,
        source: eu.kanade.tachiyomi.source.Source,
    ) {
        val group = tasks.value.filter { it.groupId == groupId }
        val shouldDelete = group.isNotEmpty() &&
            group.all { it.state in SUCCESS_STATES } &&
            group.any { it.deleteLocalAfterSuccess }
        if (shouldDelete) downloadManager.deleteChapters(listOf(chapter), manga, source)
    }

    /** Update HF Progress; Synchronous Lasting at Phase Switches. */
    private fun updateProgress(taskId: String, progress: ThirdPartyTransferProgress) {
        if (tasks.value.firstOrNull { it.id == taskId }?.state == ThirdPartyTransferState.CANCELLED) {
            throw CancellationException("Third-party transfer cancelled")
        }
        val previousState = tasks.value.firstOrNull { it.id == taskId }?.state
        updateTask(taskId, persist = previousState != progress.state) { task ->
            task.copy(
                state = progress.state,
                progressCurrent = progress.current,
                progressTotal = progress.total,
                progressUnit = progress.unit,
            )
        }
    }

    /** Puts the task to the end and immediately lasts. */
    private suspend fun finish(taskId: String, state: ThirdPartyTransferState, reason: String? = null) {
        updateTask(taskId) { task ->
            task.copy(
                state = state,
                failureReason = reason,
                completedAtMillis = System.currentTimeMillis(),
            )
        }
    }

    /** Updates the full list of tasks and lasts over time. */
    private suspend fun updateTasks(transform: (List<ThirdPartyTransferTask>) -> List<ThirdPartyTransferTask>) {
        queueMutex.withLock {
            val updated = transform(_tasks.value)
            _tasks.value = updated
            store.save(updated)
        }
    }

    /** Updates a single task; HF progress can only update memory. */
    private fun updateTask(
        taskId: String,
        persist: Boolean = true,
        transform: (ThirdPartyTransferTask) -> ThirdPartyTransferTask,
    ) {
        val updated = _tasks.value.map { task -> if (task.id == taskId) transform(task) else task }
        _tasks.value = updated
        if (persist) store.save(updated)
    }

    companion object {
        private val SUCCESS_STATES = setOf(
            ThirdPartyTransferState.COMPLETED,
            ThirdPartyTransferState.SKIPPED,
        )
        private val RETRYABLE_STATES = setOf(
            ThirdPartyTransferState.FAILED,
            ThirdPartyTransferState.FALLBACK_TO_PLUGIN,
            ThirdPartyTransferState.CANCELLED,
        )
    }
}

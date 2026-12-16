package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.cache.ReaderCacheRepository
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okio.Buffer
import okio.ByteString
import tachiyomi.core.common.util.system.logcat
import java.io.InputStream

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Describes a remote page request shared by foreground reading and background preloading.
 */
internal data class RemotePageRequest(
    // Stable page key in the unified cache.
    val cacheKey: String,
    // Expected full page-body length.
    val expectedLength: Long?,
    // Whether this request may reuse an existing persisted cache entry.
    val readCacheFirst: Boolean,
    // Opens the remote stream; the page job propagates cancellation into the bridge layer.
    val source: (Job) -> InputStream,
)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Deduplicates concurrent reads for one remote page and cancels the underlying task when its last waiter leaves.
 */
internal class RemotePageLoadCoordinator(
    private val scope: CoroutineScope,
    private val openPage: (RemotePageRequest, Boolean, Job) -> InputStream,
    private val isCached: (String) -> Boolean,
) {
    // Protects active tasks and pages completed during this reading session.
    private val mutex = Mutex()

    // Stable page key merges foreground reads with preload work.
    private val inFlight = mutableMapOf<String, InFlight>()

    // Completed pages from this source remain reusable even when source priority bypasses older cache entries.
    private val completedKeys = mutableSetOf<String>()

    /**
     * Reads a complete page; concurrent callers share one task but receive independent buffers.
     *
     * @param request Page request.
     * @return Complete page body.
     */
    suspend fun read(request: RemotePageRequest): Buffer {
        val task = acquire(request)
        return try {
            Buffer().write(task.deferred.await().getOrThrow())
        } finally {
            // Only the last departing waiter may cancel the underlying stream.
            withContext(NonCancellable) {
                release(request.cacheKey, task)
            }
        }
    }

    /**
     * Gets or creates the shared task for a page.
     *
     * Keep a completed failure until its waiters consume it so one page failure does not cancel caller-owned coordination scopes.
     *
     * @param request Page request.
     * @return Shared task with its waiter count incremented.
     */
    private suspend fun acquire(request: RemotePageRequest): InFlight {
        val task = mutex.withLock {
            inFlight[request.cacheKey]?.also { existing ->
                existing.waiterCount++
            } ?: run {
                val readCompletedCache = request.cacheKey in completedKeys
                val deferred = scope.async(start = CoroutineStart.LAZY) {
                    try {
                        val buffer = readThirdPartyPageStream {
                            openPage(
                                request,
                                request.readCacheFirst || readCompletedCache,
                                coroutineContext.job,
                            )
                        }
                        val content = buffer.readByteString()
                        if (isCached(request.cacheKey)) {
                            mutex.withLock { completedKeys += request.cacheKey }
                        }
                        Result.success(content)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        Result.failure(error)
                    }
                }
                InFlight(deferred = deferred, waiterCount = 1).also { created ->
                    inFlight[request.cacheKey] = created
                }
            }
        }
        task.deferred.start()
        return task
    }

    /**
     * Releases one waiter and cancels or removes the shared task when nobody still needs it.
     *
     * @param cacheKey Stable page cache key.
     * @param task Shared task held by this read.
     */
    private suspend fun release(cacheKey: String, task: InFlight) {
        mutex.withLock {
            if (inFlight[cacheKey] !== task) return
            task.waiterCount--
            if (task.waiterCount <= 0) {
                inFlight.remove(cacheKey)
                if (!task.deferred.isCompleted) task.deferred.cancel()
            }
        }
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/16
     * desc  : Holds a shared page task and its current waiter count.
     */
    private data class InFlight(
        // Fully read and verified page body.
        val deferred: Deferred<Result<ByteString>>,
        // Waiters that have not cancelled or completed consumption.
        var waiterCount: Int,
    )
}

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/16
 * desc  : Manages foreground reads, direction-aware preloads, and task lifecycle for one remote chapter.
 */
internal class RemotePageLoadSession(
    private val readerCache: ReaderCacheRepository,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    prefetchPageCount: Int = ThirdPartySourceConfig.DEFAULT_READER_PREFETCH_PAGES,
) {
    // Configured number of consecutive pages to preload; background work remains single-file.
    private val prefetchPageCount = prefetchPageCount.coerceAtLeast(0)

    // Checks whether the full page has been committed to unified disk cache.
    private val isCached = readerCache::hasThirdPartyPage

    // Deduplicates foreground and preload reads by cache key.
    private val coordinator = RemotePageLoadCoordinator(
        scope = scope,
        openPage = { request, readCacheFirst, pageJob ->
            readerCache.openOrCacheThirdPartyPage(
                cacheKey = request.cacheKey,
                expectedLength = request.expectedLength,
                readCacheFirst = readCacheFirst,
                source = { request.source(pageJob) },
            )
        },
        isCached = isCached,
    )

    // Background preloads only pages that can be committed completely to unified cache.
    private val canPrefetch = readerCache::canCacheThirdPartyPage

    // Stable request map by page index, published after page-list creation.
    private var requests: List<RemotePageRequest> = emptyList()

    // Pages completed during this session keep the preload window continuous without duplicate tasks.
    private val completedPages = mutableSetOf<Int>()

    // Source order may allow persisted pages to be decoded directly during holder binding.
    private val _cachedPageIndexes = MutableStateFlow<Set<Int>>(emptySet())
    val cachedPageIndexes: StateFlow<Set<Int>> = _cachedPageIndexes.asStateFlow()

    // Current page and most recent reading direction.
    private var selectedPage = -1
    private var direction = 1

    // Single background preload job and its target page.
    private var prefetchJob: Job? = null
    private var prefetchPage = -1

    /**
     * Publishes the current chapter's page requests.
     *
     * @param value Requests ordered by page index.
     */
    @Synchronized
    fun setRequests(value: List<RemotePageRequest>) {
        requests = value
        // Cache-first order exposes persisted history; source-first order exposes only pages completed in this session.
        _cachedPageIndexes.value = value.mapIndexedNotNullTo(mutableSetOf()) { index, request ->
            index.takeIf { request.readCacheFirst && isCached(request.cacheKey) }
        }
    }

    /**
     * Records a newly selected page and cancels preloading that no longer matches the reading direction.
     *
     * @param page Currently selected reader page.
     */
    @Synchronized
    fun selectPage(page: ReaderPage) {
        val index = page.index
        if (selectedPage >= 0 && index != selectedPage) {
            direction = if (index < selectedPage) -1 else 1
        }
        selectedPage = index
        if (prefetchPage != index) cancelPrefetchLocked()
        if (index in completedPages) schedulePrefetchLocked()
    }

    /**
     * Cancels this chapter's background preload while retaining completed pages for a later return.
     */
    @Synchronized
    fun cancelPrefetch() {
        cancelPrefetchLocked()
    }

    /**
     * Reads the current page and starts disk-backed preloading in the observed reading direction after success.
     *
     * @param page Page to read.
     * @return Complete page body.
     */
    suspend fun readPage(page: ReaderPage): Buffer {
        val request = synchronized(this) { requests.getOrNull(page.index) }
            ?: throw IllegalStateException("Missing remote page request ${page.index}")
        return coordinator.read(request).also {
            synchronized(this) {
                recordCompletedPageLocked(page.index, request)
                if (selectedPage == page.index) schedulePrefetchLocked()
            }
        }
    }

    /**
     * Reads only committed unified-cache pages so off-screen decoding never starts an unexpected remote request.
     *
     * @param page Page to read.
     * @return Complete page body, or null on a cache miss.
     */
    suspend fun readCachedPage(page: ReaderPage): Buffer? {
        val request = synchronized(this) { requests.getOrNull(page.index) } ?: return null
        val stream = readerCache.openThirdPartyPage(request.cacheKey) ?: run {
            synchronized(this) {
                _cachedPageIndexes.value = _cachedPageIndexes.value - page.index
            }
            return null
        }
        return runInterruptible(Dispatchers.IO) {
            stream.use { Buffer().readFrom(it) }
        }
    }

    /** Cancels all page tasks in the chapter. */
    @Synchronized
    fun recycle() {
        cancelPrefetchLocked()
        scope.cancel()
    }

    /**
     * Starts the single background preload from the current page and reading direction.
     */
    private fun schedulePrefetchLocked() {
        val firstTarget = nextPrefetchRequestLocked() ?: return
        val target = firstTarget.first
        if (prefetchPage == target && prefetchJob?.isActive == true) return
        cancelPrefetchLocked()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (true) {
                    val targetRequest = synchronized(this@RemotePageLoadSession) {
                        nextPrefetchRequestLocked()?.also { prefetchPage = it.first }
                    } ?: break
                    coordinator.read(targetRequest.second).clear()
                    synchronized(this@RemotePageLoadSession) {
                        recordCompletedPageLocked(targetRequest.first, targetRequest.second)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // Preload failure does not alter page state; an actual foreground open retries the request.
                val failedPage = synchronized(this@RemotePageLoadSession) { prefetchPage }
                logcat(LogPriority.WARN, error) { "Failed to preload third-party remote page ${failedPage + 1}" }
            } finally {
                synchronized(this@RemotePageLoadSession) {
                    if (prefetchJob === coroutineContext[Job]) {
                        prefetchJob = null
                        prefetchPage = -1
                    }
                }
            }
        }
        prefetchPage = target
        prefetchJob = job
        job.start()
    }

    /**
     * Finds the first incomplete page in the current directional preload window.
     *
     * @return Page index and request, or null when the window is complete or cannot advance contiguously.
     */
    private fun nextPrefetchRequestLocked(): Pair<Int, RemotePageRequest>? {
        if (prefetchPageCount <= 0 || selectedPage < 0) return null
        for (offset in 1..prefetchPageCount) {
            val target = selectedPage + direction * offset
            val request = requests.getOrNull(target) ?: return null
            if (!canPrefetch(request.expectedLength)) return null
            if (target !in completedPages) return target to request
        }
        return null
    }

    /**
     * Records a fully read page and notifies the display layer only after it is committed to disk.
     *
     * @param index Page index.
     * @param request Page request.
     */
    private fun recordCompletedPageLocked(index: Int, request: RemotePageRequest) {
        completedPages += index
        if (isCached(request.cacheKey)) {
            _cachedPageIndexes.value = _cachedPageIndexes.value + index
        }
    }

    /**
     * Cancels the active background preload and clears its target page.
     */
    private fun cancelPrefetchLocked() {
        prefetchJob?.cancel()
        prefetchJob = null
        prefetchPage = -1
    }
}

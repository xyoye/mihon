package com.xyoye.mihon.reader

import com.xyoye.mihon.thirdparty.content.ThirdPartyPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okio.Buffer

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Owns per-holder page tasks and reads only committed cache content for off-screen decoding.
 */
class ReaderPageLoadBridge(
    // Holder lifecycle scope.
    private val scope: CoroutineScope,
    // Page currently bound to this reusable holder.
    private val page: () -> ReaderPage?,
    // Native state collection and image-decoding job.
    private val load: suspend () -> Unit,
) {
    // Current page-body read task.
    private var loadJob: Job? = null

    // Job waiting for a committed disk-cache page.
    private var observer: Job? = null

    // Whether the current page has reached the display layer.
    private var completed = false

    // Off-screen work never competes for network priority.
    private var cacheOnly = false

    /**
     * Binds or reattaches a page.
     *
     * @param changed Whether a different page replaced the previous binding and completion state must reset.
     */
    fun bind(changed: Boolean = false) {
        detach()
        if (changed) completed = false
        if (isRemote()) observe() else start(false)
    }

    /** Resumes cache waiting after reattachment. */
    fun attach() {
        if (isRemote() && !completed && observer?.isActive != true) observe()
    }

    /** Stops page reads and cache observation when leaving the screen. */
    fun detach() {
        loadJob?.cancel()
        loadJob = null
        observer?.cancel()
        observer = null
        cacheOnly = false
    }

    /** Raises network priority for the current remote page. */
    fun prioritize() {
        if (isRemote()) start(false)
    }

    /** Cancels non-current network reads while retaining active off-screen cache decoding. */
    fun cancelRemote() {
        if (!isRemote() || completed || cacheOnly) return
        loadJob?.cancel()
        loadJob = null
    }

    /** Records that the current page reached the display layer. */
    fun complete() {
        completed = true
    }

    /**
     * Reads page body according to the current task type.
     *
     * @return Page body; returns null when missing pages or streams are not available.
     */
    suspend fun read(): Buffer? {
        val current = page() ?: return null
        val loader = current.chapter.pageLoader ?: return null
        val remote = loader as? ThirdPartyPageLoader
        if (remote != null) {
            if (!cacheOnly) return remote.readPage(current)
            return remote.readCachedPage(current) ?: run {
                // A committed entry may be evicted before decode; wait for another commit without starting a remote read.
                val previous = loadJob
                loadJob = null
                cacheOnly = false
                observer?.cancel()
                observe()
                previous?.cancel()
                null
            }
        }
        val stream = current.stream ?: return null
        return runInterruptible(Dispatchers.IO) { stream().use { Buffer().readFrom(it) } }
    }

    /**
     * Starts primary state collection without reloading the same page.
     *
     * @param cached Whether this task may read disk cache only.
     */
    private fun start(cached: Boolean) {
        if (loadJob?.isActive == true || completed) return
        cacheOnly = cached
        loadJob = scope.launch { load() }
    }

    /** Triggers primary decode after the current bound page is committed. */
    private fun observe() {
        val observed = page() ?: return
        val remote = observed.chapter.pageLoader as? ThirdPartyPageLoader ?: return
        observer = scope.launch {
            remote.cachedPageIndexes.first { observed.index in it }
            if (page() === observed) start(true)
        }
    }

    /**
     * Checks whether the page is provided by a third-party loader.
     *
     * @return True when the current page is remote.
     */
    private fun isRemote(): Boolean = page()?.chapter?.pageLoader is ThirdPartyPageLoader
}

package com.xyoye.mihon.library

import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanner
import com.xyoye.mihon.thirdparty.content.ThirdPartyScanSession
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Refreshes remote directories for the entire library, coalesces concurrent requests, and preserves failed-source caches.
 */
@Inject
@SingleIn(AppScope::class)
class LibrarySyncRefresher(
    private val getLibraryManga: GetLibraryManga,
    private val sourcePreferences: ThirdPartySourcePreferences,
    private val sourceManager: SourceManager,
    private val scanner: ThirdPartyMangaScanner,
) {
    // Tab switches and lifecycle resumes may retrigger refresh, but only one full scan may run at a time.
    private val refreshMutex = Mutex()

    /**
     * Reads the unfiltered library from the database and refreshes every enabled instance's manga directories.
     *
     * Concurrent refresh requests are coalesced. Cancellation propagates and releases the lock for a later retry.
     * Cache notifications project successful directory changes; failed instances retain their last successful results.
     */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        // Ignore duplicate triggers while the current scan is active instead of queuing more network work.
        if (!refreshMutex.tryLock()) return@withContext
        try {
            // No library or remote access is required if no instance is enabled.
            if (sourcePreferences.settings.get().instances.none { it.enabled }) return@withContext
            val library = getLibraryManga.await().map { it.manga }.distinctBy(Manga::id)
            val session = ThirdPartyScanSession()
            scanner.withBatchedCacheUpdates {
                coroutineScope {
                    val pending = Channel<Manga>(capacity = MAX_CONCURRENT_SCANS)
                    launch {
                        try {
                            library.forEach { pending.send(it) }
                        } finally {
                            // Close the queue on completion or cancellation so every worker exits with this refresh scope.
                            pending.close()
                        }
                    }
                    repeat(MAX_CONCURRENT_SCANS) {
                        launch {
                            for (manga in pending) refreshManga(manga, session)
                        }
                    }
                }
            }
        } finally {
            refreshMutex.unlock()
        }
    }

    /**
     * Updates one manga's directory cache without repeating chapter matching in this pass.
     *
     * @param manga Current library manga.
     * @param session Failure limits shared by this refresh cycle and recreated for the next cycle.
     */
    private suspend fun refreshManga(manga: Manga, session: ThirdPartyScanSession) {
        try {
            val source = sourceManager.getOrStub(manga.source)
            // This pass refreshes directories only; the cache change triggers one later coverage projection.
            val snapshot = scanner.scan(manga, chapters = emptyList(), source = source, session = session)
            if (snapshot.failedSourceCount > 0) {
                // Preserve the previous cloud state when a source is unavailable instead of treating it as empty.
                logcat(LogPriority.WARN) { "Library sync refresh retained cached results for unavailable sources" }
            }
        } catch (error: CancellationException) {
            // ViewModel destruction and app exit are normal cancellation paths, not scan failures.
            throw error
        } catch (error: Exception) {
            // A preparation failure for one manga must not stop the remaining library; retain its last successful cache.
            logcat(LogPriority.WARN, error) { "Failed to refresh library manga sync state" }
        }
    }

    companion object {
        // Bound remote connections and coroutine fan-out when scanning a large library.
        private const val MAX_CONCURRENT_SCANS = 2
    }
}

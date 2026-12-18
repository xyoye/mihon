package com.xyoye.mihon.thirdparty.content

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentHashMapOf
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Persists third-party manga scan results in a versioned cache file.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyMangaScanCacheStore(
    context: Context,
    private val json: Json,
) {
    // Serialize in-process updates so concurrent scans cannot overwrite one another.
    private val updateMutex = Mutex()

    // Load the on-disk cache at most once.
    private val loadLock = Any()

    // Scan results are rebuildable and stay in the system cache directory outside backups.
    private val cacheFile = File(context.cacheDir, CACHE_FILE_NAME)

    // In-memory key index avoids scanning the full cache for each manga lookup.
    @Volatile
    private var memoryCache: PersistentMap<String, ThirdPartyMangaScanCacheEntry>? = null

    // Content version for each instance/manga directory; timestamp-only updates do not invalidate badges.
    private val revisions = MutableStateFlow(persistentHashMapOf<String, Long>())

    // StateFlow retains all latest key versions so slow consumers observe coalesced manga updates.
    val changes = revisions.asStateFlow()

    // All mutable state remains protected by updateMutex.
    private var batchCount = 0

    // Retain a dirty flag after write failure and retry on the next update or upload confirmation.
    private var persistencePending = false

    /**
     * Reads records by stable cache key.
     *
     * @param keys Cache keys for all currently enabled instances for a manga.
     * @return Scan records from one in-memory snapshot.
     */
    fun getEntries(keys: Set<String>): Map<String, ThirdPartyMangaScanCacheEntry> {
        val cache = currentCache()
        return keys.mapNotNull { key -> cache[key]?.let { key to it } }.toMap()
    }

    /**
     * Merges successful instance scans and returns the final snapshot under one lock.
     *
     * @param entries Successful scan records.
     * @param keys Every instance/manga key to return, including failed instances.
     * @param baseline Snapshot captured before requests started, used to retain concurrent upload confirmations.
     * @return Merged records with the latest available result retained for failed instances.
     */
    suspend fun merge(
        entries: List<ThirdPartyMangaScanCacheEntry>,
        keys: Set<String> = entries.mapTo(HashSet(), ThirdPartyMangaScanCacheEntry::key),
        baseline: Map<String, ThirdPartyMangaScanCacheEntry>? = null,
    ): Map<String, ThirdPartyMangaScanCacheEntry> = updateMutex.withLock {
        val cache = currentCache()
        val replacements = entries.associateBy(ThirdPartyMangaScanCacheEntry::key).values.map { entry ->
            val previous = cache[entry.key]
            // If a stale scan returns after an upload confirmation, retain the confirmed chapter and semantic index.
            if (previous != null &&
                (
                    previous.scannedAtMillis > entry.scannedAtMillis ||
                        (baseline != null && previous != baseline[entry.key])
                    )
            ) {
                previous.copy(
                    resourceNames = entry.resourceNames + previous.resourceNames,
                    mangaIndex = ThirdPartyMangaIndex(
                        entries = (entry.mangaIndex.entries + previous.mangaIndex.entries)
                            .associateBy(ThirdPartyChapterIndexEntry::key).values.toList(),
                    ),
                )
            } else {
                // A newer complete scan can confirm remote deletion, so it must not retain missing chapters forever.
                entry
            }
        }
        publish(replacements, immediatePersistence = false)
        // Return a snapshot from this merge instead of records captured before network requests began.
        getEntries(keys)
    }

    /**
     * Atomically records a confirmed remote chapter; upload confirmations are persisted immediately.
     *
     * @param key Cache key for the current instance and manga directory.
     * @param resourceName Valid remote resource name confirmed.
     * @param indexEntry Optional semantic index entry for the chapter.
     */
    suspend fun recordResource(key: String, resourceName: String, indexEntry: ThirdPartyChapterIndexEntry?) {
        updateMutex.withLock {
            val previous = currentCache()[key]
            val index = previous?.mangaIndex ?: ThirdPartyMangaIndex()
            // Without a semantic key, retain names; with one, replace only the corresponding chapter entry.
            val updatedIndex = if (indexEntry == null) {
                index
            } else {
                index.copy(entries = index.entries.filterNot { it.key == indexEntry.key } + indexEntry)
            }
            val entry = ThirdPartyMangaScanCacheEntry(
                key = key,
                resourceNames = previous?.resourceNames.orEmpty() + resourceName,
                mangaIndex = updatedIndex,
                scannedAtMillis = System.currentTimeMillis(),
            )
            publish(listOf(entry), immediatePersistence = true)
        }
    }

    /**
     * Batches full-library scan writes at 500 ms intervals and performs one final save on completion or cancellation.
     *
     * Only disk writes are delayed; memory and badge notifications update immediately, while upload confirmations still persist at once.
     *
     * @param block Batch scan that shares this cache.
     */
    suspend fun withBatchedPersistence(block: suspend () -> Unit) {
        updateMutex.withLock { batchCount += 1 }
        try {
            coroutineScope {
                val writer = launch {
                    while (isActive) {
                        delay(500)
                        updateMutex.withLock { flushPending() }
                    }
                }
                try {
                    block()
                } finally {
                    // Stop periodic writes before the final save so no writer outlives the batch scope.
                    withContext(NonCancellable) { writer.cancelAndJoin() }
                }
            }
        } finally {
            // Persist completed manga updates; incomplete requests never register empty results.
            withContext(NonCancellable + Dispatchers.IO) {
                updateMutex.withLock {
                    batchCount -= 1
                    flushPending()
                }
            }
        }
    }

    /**
     * Publishes records under the update lock and advances key versions only when content changes.
     *
     * @param entries Merged records to publish.
     * @param immediatePersistence Whether to persist immediately instead of waiting for batch flush.
     */
    private fun publish(entries: List<ThirdPartyMangaScanCacheEntry>, immediatePersistence: Boolean) {
        val previous = currentCache()
        val replacements = entries.filter { previous[it.key] != it }
        // Avoid a new snapshot when nothing changed, while still allowing a failed disk write to retry.
        if (replacements.isNotEmpty()) {
            memoryCache = previous.puttingAll(replacements.associateBy(ThirdPartyMangaScanCacheEntry::key))
            persistencePending = true
            val changedKeys = replacements.filter { entry ->
                val old = previous[entry.key]
                old?.resourceNames != entry.resourceNames || old.mangaIndex != entry.mangaIndex
            }.map(ThirdPartyMangaScanCacheEntry::key)
            // Timestamps support merge and diagnostics but do not affect coverage, so they do not trigger recalculation.
            if (changedKeys.isNotEmpty()) {
                val versions = revisions.value
                revisions.value = versions.puttingAll(changedKeys.associateWith { (versions[it] ?: 0L) + 1L })
            }
        }
        // Detail scans persist synchronously; bulk directory scans may be batched.
        if (immediatePersistence || batchCount == 0) flushPending()
    }

    /**
     * Persists the dirty snapshot under the update lock and retains the retry flag on failure.
     */
    private fun flushPending() {
        if (!persistencePending) return
        val snapshot = ThirdPartyMangaScanCache(
            entries = currentCache().values.sortedByDescending(ThirdPartyMangaScanCacheEntry::scannedAtMillis),
        )
        // Disk failure never rolls back memory; the next update, periodic save, or upload retries persistence.
        if (persist(snapshot)) persistencePending = false
    }

    /**
     * Builds key indexes after the first disk load.
     *
     * @return Immutable record snapshot for the current process.
     */
    private fun currentCache(): PersistentMap<String, ThirdPartyMangaScanCacheEntry> {
        memoryCache?.let { return it }
        return synchronized(loadLock) {
            memoryCache ?: loadCache().entries.associateBy(ThirdPartyMangaScanCacheEntry::key).toPersistentMap()
                .also { memoryCache = it }
        }
    }

    /**
     * Loads the scan cache from disk.
     *
     * @return The currently available scan cache.
     */
    private fun loadCache(): ThirdPartyMangaScanCache {
        if (cacheFile.isFile) {
            return runCatching { decodeCache(cacheFile.readText()) }
                .getOrDefault(ThirdPartyMangaScanCache())
        }
        return ThirdPartyMangaScanCache()
    }

    /**
     * Writes a sibling temporary file and atomically replaces the final cache, preserving the original on failure.
     *
     * @param cache Complete scan cache to persist.
     * @return True when the final file is published successfully.
     */
    private fun persist(cache: ThirdPartyMangaScanCache): Boolean {
        val parent = cacheFile.parentFile ?: return false
        if (!parent.exists() && !parent.mkdirs()) return false
        val temporary = File(parent, "$CACHE_FILE_NAME.tmp")
        return try {
            val bytes = json.encodeToString(cache).encodeToByteArray()
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    cacheFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(),
                    cacheFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            temporary.delete()
        }
    }

    /**
     * Decodes the scan cache and falls back to an empty cache when its version is incompatible.
     *
     * @param raw Persisted JSON.
     * @return Usable scan cache.
     */
    private fun decodeCache(raw: String): ThirdPartyMangaScanCache {
        return try {
            json.decodeFromString<ThirdPartyMangaScanCache>(raw)
                .takeIf { it.schemaVersion == ThirdPartyMangaScanCache.CURRENT_SCHEMA_VERSION }
                ?: ThirdPartyMangaScanCache()
        } catch (_: SerializationException) {
            ThirdPartyMangaScanCache()
        } catch (_: IllegalArgumentException) {
            ThirdPartyMangaScanCache()
        }
    }

    companion object {
        private const val CACHE_FILE_NAME = "xyoye_third_party_manga_scan_cache.json"
    }
}

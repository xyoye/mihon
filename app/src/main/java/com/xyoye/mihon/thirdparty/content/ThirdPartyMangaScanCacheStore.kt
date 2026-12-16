package com.xyoye.mihon.thirdparty.content

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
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
    preferenceStore: PreferenceStore,
    private val json: Json,
) {
    // Serialize in-process updates so concurrent scans cannot overwrite one another.
    private val updateMutex = Mutex()

    // Load the on-disk cache at most once.
    private val loadLock = Any()

    // Scan results are rebuildable and stay in the system cache directory outside backups.
    private val cacheFile = File(context.cacheDir, CACHE_FILE_NAME)

    // Used only to migrate preference JSON saved by older versions into the file once.
    private val legacyCache = preferenceStore.getObjectFromString(
        key = Preference.appStateKey(CACHE_KEY),
        defaultValue = ThirdPartyMangaScanCache(),
        serializer = json::encodeToString,
        deserializer = ::decodeCache,
    )

    // Keep the latest scan result available to this process after a disk-write failure so the UI does not revert to stale state.
    @Volatile
    private var memoryCache: ThirdPartyMangaScanCache? = null

    /**
     * Reads records by stable cache key.
     *
     * @param keys Cache keys for all currently enabled instances for a manga.
     * @return Scan records from one in-memory snapshot.
     */
    fun getEntries(keys: Set<String>): Map<String, ThirdPartyMangaScanCacheEntry> {
        return currentCache().entries.filter { it.key in keys }.associateBy(ThirdPartyMangaScanCacheEntry::key)
    }

    /**
     * @return Merged records with the latest available result retained for failed instances.
     *
     * @param entries Successful scan records.
     */
    suspend fun merge(entries: List<ThirdPartyMangaScanCacheEntry>) {
        if (entries.isEmpty()) return
        updateMutex.withLock {
            val replacements = entries.associateBy(ThirdPartyMangaScanCacheEntry::key).values
            val replacementKeys = replacements.mapTo(HashSet(), ThirdPartyMangaScanCacheEntry::key)
            val merged = (replacements + currentCache().entries.filterNot { it.key in replacementKeys })
                .sortedByDescending(ThirdPartyMangaScanCacheEntry::scannedAtMillis)
            val updated = ThirdPartyMangaScanCache(entries = merged)
            memoryCache = updated
            persist(updated)
        }
    }

    /**
     * Reads the current process snapshot and attempts legacy preference-cache migration when the file is absent.
     *
     * @return Usable scan cache.
     */
    private fun currentCache(): ThirdPartyMangaScanCache {
        memoryCache?.let { return it }
        return synchronized(loadLock) {
            memoryCache ?: loadCache().also { memoryCache = it }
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
        if (!legacyCache.isSet()) return ThirdPartyMangaScanCache()

        val legacy = legacyCache.get()
        // Delete legacy preferences only after successful file publication so a failed migration can retry on next startup.
        if (persist(legacy)) legacyCache.delete()
        return legacy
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
        private const val CACHE_KEY = "xyoye_third_party_manga_scan_cache"
        private const val CACHE_FILE_NAME = "xyoye_third_party_manga_scan_cache.json"
    }
}

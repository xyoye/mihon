package com.xyoye.mihon.thirdparty.content

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Persists third-party manga scan results in a versioned cache file.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyMangaScanCacheStore(
    preferenceStore: PreferenceStore,
    private val json: Json,
) {
    // Serialize in-process updates so concurrent scans cannot overwrite one another.
    private val updateMutex = Mutex()

    // Scan results are rebuildable and stay in the system cache directory outside backups.
    private val cache = preferenceStore.getObjectFromString(
        key = Preference.appStateKey(CACHE_KEY),
        defaultValue = ThirdPartyMangaScanCache(),
        serializer = json::encodeToString,
        deserializer = ::decodeCache,
    )

    /**
     * Reads records by stable cache key.
     *
     * @param keys Cache keys for all currently enabled instances for a manga.
     * @return Scan records from one in-memory snapshot.
     */
    fun getEntries(keys: Set<String>): Map<String, ThirdPartyMangaScanCacheEntry> {
        return cache.get().entries.filter { it.key in keys }.associateBy(ThirdPartyMangaScanCacheEntry::key)
    }

    /**
     * @return Merged records with the latest available result retained for failed instances.
     *
     * @param entries Successful scan records.
     */
    suspend fun merge(entries: List<ThirdPartyMangaScanCacheEntry>) {
        if (entries.isEmpty()) return
        updateMutex.withLock {
            val replacementKeys = entries.mapTo(HashSet(), ThirdPartyMangaScanCacheEntry::key)
            val merged = (entries + cache.get().entries.filterNot { it.key in replacementKeys })
                .take(MAX_CACHE_ENTRIES)
            cache.set(ThirdPartyMangaScanCache(entries = merged))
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
        private const val MAX_CACHE_ENTRIES = 200
    }
}

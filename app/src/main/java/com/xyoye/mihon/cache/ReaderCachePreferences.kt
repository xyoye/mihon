package com.xyoye.mihon.cache

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Stores unified reader disk-cache policy and cache-management sorting preferences.
 */
@Inject
@SingleIn(AppScope::class)
class ReaderCachePreferences(
    // Use the same preference storage to save the chapter order of each cached manga.
    private val preferenceStore: PreferenceStore,
) {
    // The maximum number of bytes allowed for the reader cache.
    val maxSizeBytes: Preference<Long> = preferenceStore.getLong(
        MAX_SIZE_KEY,
        DEFAULT_MAX_SIZE_BYTES,
    )

    // The page body expires after not being accessed for a certain number of days. Zero indicates that it will not be proactively cleared based on time.
    val retentionDays: Preference<Int> = preferenceStore.getInt(
        RETENTION_DAYS_KEY,
        DEFAULT_RETENTION_DAYS,
    )

    // Cache management is independent of the sorting method of the library. The user's selection is restored when re-entering the page.
    internal val sortType: Preference<ReaderCacheSortType> = preferenceStore.getEnum(
        "xyoye_reader_cache_sort_type",
        ReaderCacheSortType.TIME,
    )

    // Cache management sorting direction. By default, recently cached manga are displayed first.
    val sortDescending: Preference<Boolean> = preferenceStore.getBoolean(
        "xyoye_reader_cache_sort_descending",
        true,
    )

    /**
     * Get the chapter sorting method for a single cached manga. The default is to sort by name.
     *
     * @param mangaIdentity Stable identity of cached manga.
     * @return Independent, persistent sorting preference for the current manga.
     */
    internal fun chapterSortType(mangaIdentity: String): Preference<ReaderCacheChapterSortType> {
        return preferenceStore.getEnum(
            "xyoye_reader_cache_chapter_sort_type_$mangaIdentity",
            ReaderCacheChapterSortType.NAME,
        )
    }

    /**
     * Get the chapter sort order for a single cached manga. The default is name in ascending order.
     *
     * @param mangaIdentity Stable identity of cached manga.
     * @return The independent, persistent sort order for the current manga.
     */
    internal fun chapterSortDescending(mangaIdentity: String): Preference<Boolean> {
        return preferenceStore.getBoolean("xyoye_reader_cache_chapter_sort_descending_$mangaIdentity", false)
    }

    companion object {
        const val DEFAULT_RETENTION_DAYS = 30
        const val NEVER_EXPIRE_DAYS = 0
        const val MIN_CUSTOM_RETENTION_DAYS = 1
        const val MAX_CUSTOM_RETENTION_DAYS = 3650

        const val MIN_CACHE_SIZE_BYTES = 256L * 1024 * 1024
        const val DEFAULT_MAX_SIZE_BYTES = 1024L * 1024 * 1024
        const val MAX_CACHE_SIZE_BYTES = 64L * 1024 * 1024 * 1024

        private const val MAX_SIZE_KEY = "xyoye_reader_cache_max_size_bytes"
        private const val RETENTION_DAYS_KEY = "xyoye_reader_cache_retention_days"
    }
}

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/17
 * desc  : Defines persisted manga sorting options for the cache management screen.
 */
internal enum class ReaderCacheSortType {
    // Sort by most recent caching time.
    TIME,

    // Sort by cached text size.
    SIZE,

    // Sort by manga title.
    NAME,

    // Sort by the number of chapters with readable caches.
    CHAPTERS,
}

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/17
 * desc  : Defines chapter sorting options for the cached manga details screen.
 */
internal enum class ReaderCacheChapterSortType {
    // Sort by the cache update time of the current source.
    TIME,

    // Sort by chapter name as saved by the current source.
    NAME,
}

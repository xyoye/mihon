package com.xyoye.mihon.cache

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Stores unified reader disk-cache policy and cache-management sorting preferences.
 */
@Inject
@SingleIn(AppScope::class)
class ReaderCachePreferences(
    preferenceStore: PreferenceStore,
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

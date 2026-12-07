package com.xyoye.mihon.thirdparty.content

import kotlinx.serialization.Serializable

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Third-party source scanning snapshots that can be consumed directly on manga details pages.
 */
data class ThirdPartyMangaScanSnapshot(
    // Whether at least one third-party source is configured and enabled.
    val hasEnabledSources: Boolean = false,
    // Chapter IDs matched by any enabled instance.
    val matchedChapterIds: Set<Long> = emptySet(),
    // Whether cached scans for all enabled instances of the current manga remain within the automatic-scan validity period.
    val isFresh: Boolean = false,
)

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc The last successful scan of a manga by a single third party instance.
 */
@Serializable
data class ThirdPartyMangaScanCacheEntry(
    // Stable cache key derived from the instance configuration and remote manga directory.
    val key: String,
    // Valid chapter resource names found by the scan.
    val resourceNames: Set<String>,
    // Timestamp in milliseconds of the latest successful scan or upload confirmation.
    val scannedAtMillis: Long,
)

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Persisted third-party source scan cache envelope.
 */
@Serializable
data class ThirdPartyMangaScanCache(
    // Cache structure version.
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    // Manga scan records ordered by most recent update.
    val entries: List<ThirdPartyMangaScanCacheEntry> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

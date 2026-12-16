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
    // Global third-party downloads are enabled and at least one enabled instance permits downloads.
    val hasEnabledDownloadSources: Boolean = false,
    // Chapter IDs matched by any enabled instance.
    val matchedChapterIds: Set<Long> = emptySet(),
    // Chapter IDs matched by each instance, used to calculate pending counts in the sync dialog.
    val matchedChapterIdsBySourceId: Map<String, Set<Long>> = emptyMap(),
    // Number of third-party instances that failed during this scan; zero for a cached snapshot.
    val failedSourceCount: Int = 0,
    // Stable keys of failed instances, used to retain tentative matches that a failed scan could not confirm.
    val failedSourceIds: Set<String> = emptySet(),
)

/**
 * Merges a confirmed upload into the current scan snapshot.
 *
 * @param sourceId Third-party instance that received the upload.
 * @param chapterId Uploaded chapter ID.
 * @return Scan snapshot containing the new match.
 */
fun ThirdPartyMangaScanSnapshot.withMatchedChapter(sourceId: String, chapterId: Long): ThirdPartyMangaScanSnapshot {
    val sourceChapterIds = matchedChapterIdsBySourceId[sourceId].orEmpty() + chapterId
    return copy(
        hasEnabledSources = true,
        matchedChapterIds = matchedChapterIds + chapterId,
        matchedChapterIdsBySourceId = matchedChapterIdsBySourceId + (sourceId to sourceChapterIds),
    )
}

/**
 * Reconciles tentative upload matches with a completed scan.
 *
 * Successful instances use the complete remote directory as authoritative. Failed instances retain tentative matches so a network error does not incorrectly revert the UI.
 *
 * @param confirmedMatches Uploaded chapter matches not yet confirmed by a successful scan.
 * @return A snapshot retaining tentative matches only for failed instances.
 */
fun ThirdPartyMangaScanSnapshot.reconcileConfirmedMatches(
    confirmedMatches: Map<String, Set<Long>>,
): Map<String, Set<Long>> {
    return confirmedMatches.filterKeys(failedSourceIds::contains)
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/07
 * desc  : Represents the current third-party refresh interaction state on the manga details screen.
 */
enum class ThirdPartySourceRefreshState {
    // No refresh has run for the current details-screen session.
    NOT_REFRESHED,

    // Third-party directories are being scanned; clicking cancels the scan.
    REFRESHING,

    // The last scan failed for at least one instance; clicking retries it.
    FAILED,

    // The last scan completed for all enabled instances; clicking refreshes again.
    COMPLETE,
}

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
    // Manga index maintained by app uploads; older caches decode this field as empty.
    val mangaIndex: ThirdPartyMangaIndex = ThirdPartyMangaIndex(),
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

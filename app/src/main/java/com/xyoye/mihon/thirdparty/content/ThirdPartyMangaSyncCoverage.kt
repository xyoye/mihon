package com.xyoye.mihon.thirdparty.content

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Represents current chapter synchronization coverage shared by library and details UI, excluding per-transfer byte progress.
 */
data class ThirdPartyMangaSyncCoverage private constructor(
    // Number of current distinct chapters; an empty manga is never considered fully synchronized.
    val totalChapters: Int,
    // Number of current chapters available from at least one enabled instance.
    val syncedChapters: Int,
) {
    // Synchronized chapter ratio, or zero when the manga has no current chapters.
    val progress: Float = if (totalChapters > 0) syncedChapters.toFloat() / totalChapters else 0f

    // Completion requires at least one current chapter and a match for every current chapter.
    val isComplete: Boolean = totalChapters > 0 && syncedChapters == totalChapters

    companion object {
        // Default state when there are no current chapters or no valid matches.
        val Empty = ThirdPartyMangaSyncCoverage(0, 0)

        /**
         * Calculates coverage for current chapters, ignoring duplicate instance matches and stale chapter identities.
         *
         * @param chapterIds IDs of all current chapters for the manga.
         * @param matchedChapterIds Chapter IDs matched across enabled instances.
         * @return Synchronization coverage for the current manga.
         */
        fun from(chapterIds: Set<Long>, matchedChapterIds: Set<Long>): ThirdPartyMangaSyncCoverage {
            return ThirdPartyMangaSyncCoverage(chapterIds.size, chapterIds.count { it in matchedChapterIds })
        }
    }
}

package com.xyoye.mihon.library

import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import tachiyomi.core.common.preference.TriState

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Represents how completely the current library chapters are available from enabled third-party sources.
 */
enum class LibrarySyncState {
    // No current chapter is confirmed on any enabled third-party source.
    NOT_SYNCED,

    // Only some current chapters are confirmed remotely.
    PARTIALLY_SYNCED,

    // Every current chapter exists in at least one enabled third-party source.
    FULLY_SYNCED,
    ;

    companion object {
        /**
         * Calculates state from current chapter identities, excluding stale matches and never treating an empty list as complete.
         *
         * @param chapterIds All current chapter IDs for the manga.
         * @param matchedChapterIds Chapter IDs matched across enabled instances.
         * @return Synchronization state for the current chapters.
         */
        fun from(chapterIds: Set<Long>, matchedChapterIds: Set<Long>): LibrarySyncState {
            return from(ThirdPartyMangaSyncCoverage.from(chapterIds, matchedChapterIds))
        }

        /**
         * Converts shared chapter coverage into the library's three filter states.
         *
         * @param coverage Coverage of current manga chapters.
         * @return Synchronization status for library filters.
         */
        fun from(coverage: ThirdPartyMangaSyncCoverage): LibrarySyncState {
            return when {
                // An empty list or a completely unmatched manga has no confirmed remote chapters.
                coverage.syncedChapters == 0 -> NOT_SYNCED
                // Coverage already considers only current chapters and deduplicates matches across instances.
                coverage.isComplete -> FULLY_SYNCED
                // At least one chapter matches, but some are still missing.
                else -> PARTIALLY_SYNCED
            }
        }
    }
}

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Applies the library's tri-state filters, unioning included states while exclusions take priority.
 */
data class LibrarySyncFilters(
    // Filter condition for unsynchronized manga.
    val notSynced: TriState,
    // Filter condition for partially synchronized manga.
    val partiallySynced: TriState,
    // Filter condition for fully synchronized manga.
    val fullySynced: TriState,
) {
    // Tri-state condition for each synchronization state.
    private val conditions = mapOf(
        LibrarySyncState.NOT_SYNCED to notSynced,
        LibrarySyncState.PARTIALLY_SYNCED to partiallySynced,
        LibrarySyncState.FULLY_SYNCED to fullySynced,
    )

    // A filter activation hint for the library toolbar.
    val isActive: Boolean = conditions.values.any { it != TriState.DISABLED }

    /**
     * Determines whether the state meets the inclusion and exclusion conditions.
     *
     * @param state Manga synchronization state to evaluate.
     * @return True when the state is not excluded and satisfies the active inclusions.
     */
    fun matches(state: LibrarySyncState): Boolean {
        val included = conditions.filterValues { it == TriState.ENABLED_IS }.keys
        return conditions[state] != TriState.ENABLED_NOT && (included.isEmpty() || state in included)
    }
}

package com.xyoye.mihon.thirdparty.ui

import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import com.xyoye.mihon.thirdparty.content.ThirdPartySourceRefreshState

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Represents manga-level cloud icon states, separating chapter coverage from directory refresh feedback.
 */
internal data class ThirdPartyMangaCloudState(
    // Reuse the chapter-row cloud icon's base, progress, completion, and error visuals.
    val icon: ThirdPartySourceRefreshState,
    // Partial coverage carries the actual chapter ratio; refreshing uses null for indeterminate animation.
    val progress: Float? = null,
) {
    companion object {
        /**
         * Gives active and failed refresh feedback priority, then falls back to current chapter coverage.
         *
         * @param coverage Current manga chapter synchronization coverage.
         * @param refresh Current directory refresh state.
         * @return Final cloud icon state.
         */
        fun from(
            coverage: ThirdPartyMangaSyncCoverage,
            refresh: ThirdPartySourceRefreshState,
        ): ThirdPartyMangaCloudState {
            return when {
                // Refresh feedback takes precedence over cached coverage so progress or errors remain visible.
                refresh == ThirdPartySourceRefreshState.REFRESHING || refresh == ThirdPartySourceRefreshState.FAILED ->
                    ThirdPartyMangaCloudState(refresh)
                // A completed scan does not imply full coverage; empty manga remain unsynchronized.
                coverage.syncedChapters == 0 -> ThirdPartyMangaCloudState(ThirdPartySourceRefreshState.NOT_REFRESHED)
                // Show completion only when every current chapter is confirmed.
                coverage.isComplete -> ThirdPartyMangaCloudState(ThirdPartySourceRefreshState.COMPLETE)
                // When chapters are missing, show their actual completed ratio in the progress ring.
                else -> ThirdPartyMangaCloudState(ThirdPartySourceRefreshState.REFRESHING, coverage.progress)
            }
        }
    }
}

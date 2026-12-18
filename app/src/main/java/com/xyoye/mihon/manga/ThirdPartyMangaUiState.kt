package com.xyoye.mihon.manga

import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanSnapshot
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import com.xyoye.mihon.thirdparty.content.ThirdPartySourceRefreshState

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Aggregates third-party display state for the manga details screen.
 */
data class ThirdPartyMangaUiState(
    // Scan and Confirmed Upload Results.
    val scan: ThirdPartyMangaScanSnapshot = ThirdPartyMangaScanSnapshot(),
    // Refresh button status.
    val refresh: ThirdPartySourceRefreshState = ThirdPartySourceRefreshState.NOT_REFRESHED,
    // Synchronizing chapters.
    val syncingChapterIds: Set<Long> = emptySet(),
    // Measurable Overall Synchronization Progress.
    val progressByChapterId: Map<Long, Float> = emptyMap(),
    // The title bar uses coverage for all chapters, independent of unread, downloaded, or scanlator filters.
    val syncCoverage: ThirdPartyMangaSyncCoverage = ThirdPartyMangaSyncCoverage.Empty,
)

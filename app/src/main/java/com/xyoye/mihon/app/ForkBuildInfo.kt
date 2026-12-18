package com.xyoye.mihon.app

import eu.kanade.tachiyomi.BuildConfig

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Fork project information shared by the About page and the release portal.
 */
object ForkBuildInfo {
    // Fork project link, keeping fork-specific issue reports away from the upstream repository.
    val repositoryUrl = "https://github.com/${BuildConfig.FORK_REPOSITORY}"

    // Still provides a valid release list entry when the proprietary tag has not yet been released.
    val releasesUrl = "$repositoryUrl/releases"

    // Retain traceable attribution of upstream releases.
    val upstreamReleaseUrl = "https://github.com/mihonapp/mihon/releases/tag/v${BuildConfig.UPSTREAM_VERSION_NAME}"
}

package com.xyoye.mihon.app

import androidx.compose.foundation.lazy.LazyListScope
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.BuildConfig
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Keep separate entries for the fork repository and the upstream baseline on the About page.
 *
 * @param openUri Open external project link.
 */
fun LazyListScope.forkAboutItems(openUri: (String) -> Unit) {
    item {
        TextPreferenceWidget(
            title = stringResource(MR.strings.xyoye_fork_repository),
            subtitle = BuildConfig.FORK_REPOSITORY,
            onPreferenceClick = { openUri(ForkBuildInfo.repositoryUrl) },
        )
    }
    item {
        TextPreferenceWidget(
            title = stringResource(MR.strings.xyoye_upstream_base),
            subtitle = stringResource(MR.strings.xyoye_based_on_mihon, BuildConfig.UPSTREAM_VERSION_NAME),
            onPreferenceClick = { openUri(ForkBuildInfo.upstreamReleaseUrl) },
        )
    }
}

package com.xyoye.mihon.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import com.xyoye.mihon.thirdparty.ui.ThirdPartyMangaCloudIcon
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

/**
 * Draws a compact cloud badge on library covers, including actual chapter progress for partial synchronization.
 *
 * @param coverage Current manga chapter coverage; null or unmatched coverage draws nothing.
 */
@Composable
fun LibrarySyncBadge(coverage: ThirdPartyMangaSyncCoverage?) {
    // Hidden or unmatched badges occupy no cover space.
    if (coverage == null || coverage.syncedChapters == 0) return
    val state = LibrarySyncState.from(coverage)
    val description = stringResource(
        when (state) {
            // This branch is unreachable after the early return but keeps the state mapping exhaustive.
            LibrarySyncState.NOT_SYNCED -> MR.strings.xyoye_library_not_synced
            // Partial synchronization uses the progress-ring description.
            LibrarySyncState.PARTIALLY_SYNCED -> MR.strings.xyoye_library_partially_synced
            // Full synchronization uses the completed description.
            LibrarySyncState.FULLY_SYNCED -> MR.strings.xyoye_library_fully_synced
        },
    )
    Box(
        modifier = Modifier
            .size(21.dp)
            .background(MaterialTheme.colorScheme.surface, CircleShape)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        ThirdPartyMangaCloudIcon(coverage = coverage, compact = true)
    }
}

/**
 * Refreshes cloud state whenever the library tab becomes active and resumes visibility.
 *
 * @param active Whether the library is the currently selected home tab.
 * @param onRefresh Requests a full library refresh; the ViewModel owns the job lifecycle.
 */
@Composable
fun LibrarySyncRefreshEffect(active: Boolean, onRefresh: () -> Unit) {
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    // A retained navigation tree can keep inactive tabs resumed, so gate the effect on the selected tab.
    if (active) {
        LifecycleResumeEffect(Unit) {
            currentOnRefresh()
            onPauseOrDispose {
                // Tab changes do not cancel the shared refresh; ViewModel destruction cancels it centrally.
            }
        }
    }
}

/**
 * Adds synchronization states to the upstream library filter using tri-state include and exclude controls.
 *
 * @param preferences Persistent synchronization filter preferences.
 */
@Composable
fun LibrarySyncFilterItems(preferences: LibrarySyncPreferences) {
    HeadingItem(MR.strings.xyoye_library_sync_status)
    val options = listOf(
        MR.strings.xyoye_library_not_synced to preferences.filterNotSynced,
        MR.strings.xyoye_library_partially_synced to preferences.filterPartiallySynced,
        MR.strings.xyoye_library_fully_synced to preferences.filterFullySynced,
    )
    options.forEach { (label, preference) ->
        val state by preference.collectAsState()
        TriStateItem(
            label = stringResource(label),
            state = state,
            onClick = { preference.getAndSet(TriState::next) },
        )
    }
}

/**
 * Adds the cloud-badge visibility checkbox to the upstream library display settings.
 *
 * @param preferences Library synchronization display preferences.
 */
@Composable
fun LibrarySyncDisplayItem(preferences: LibrarySyncPreferences) {
    CheckboxItem(
        label = stringResource(MR.strings.xyoye_library_show_sync_badge),
        pref = preferences.showBadge,
    )
}

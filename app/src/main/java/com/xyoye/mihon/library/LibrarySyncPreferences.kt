package com.xyoye.mihon.library

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.core.common.preference.getEnum

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Stores Fork-owned library synchronization badges and tri-state filters separately from upstream preferences.
 */
@Inject
@SingleIn(AppScope::class)
class LibrarySyncPreferences(preferenceStore: PreferenceStore) {
    // Badges are visible by default; hiding them does not change filtering.
    val showBadge = preferenceStore.getBoolean("xyoye_library_show_sync_badge", true)

    // Unsynchronized manga are not filtered by default.
    val filterNotSynced = preferenceStore.getEnum("xyoye_library_filter_not_synced", TriState.DISABLED)

    // Partially synchronized manga are not filtered by default.
    val filterPartiallySynced = preferenceStore.getEnum("xyoye_library_filter_partially_synced", TriState.DISABLED)

    // Fully synchronized manga are not filtered by default.
    val filterFullySynced = preferenceStore.getEnum("xyoye_library_filter_fully_synced", TriState.DISABLED)

    // Observe all three preferences as one filter snapshot so returning to the page restores the selection.
    val filters: Flow<LibrarySyncFilters> = combine(
        filterNotSynced.changes(),
        filterPartiallySynced.changes(),
        filterFullySynced.changes(),
        ::LibrarySyncFilters,
    )
}

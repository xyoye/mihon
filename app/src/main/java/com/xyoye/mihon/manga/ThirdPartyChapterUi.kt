package com.xyoye.mihon.manga

import eu.kanade.tachiyomi.ui.manga.ChapterList

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Chapter rows accept only one third-party extension object and avoid business parameters intrusion into upstream components.
 */
data class ThirdPartyChapterUi(
    // Remote Matching State.
    val matched: Boolean,
    // Uploading Status.
    val syncing: Boolean,
    // Upload progress.
    val progress: Float?,
    // Disable cloud operations in multi-option mode.
    val enabled: Boolean,
    // Open the operation in a visible way.
    val open: () -> Unit,
    // Synchronize operations.
    val sync: () -> Unit,
    // Diagnostic Operations.
    val diagnose: () -> Unit,
    // Third-party download operation.
    val downloadThirdParty: (() -> Unit)?,
    // Plugin Download Operation.
    val downloadPlugin: (() -> Unit)?,
)

/**
 * State and callbacks required to add third-party actions to a chapter row.
 *
 * @param state Current third-party status.
 * @param item Current Chapter.
 * @param enabled Whether to allow in-line operations.
 * @return Returns null when the source is not enabled.
 */
fun ThirdPartyMangaActions.chapter(
    state: ThirdPartyMangaUiState,
    item: ChapterList.Item,
    enabled: Boolean,
): ThirdPartyChapterUi? {
    if (!state.scan.hasEnabledSources) return null
    return ThirdPartyChapterUi(
        matched = item.id in state.scan.matchedChapterIds,
        syncing = item.id in state.syncingChapterIds,
        progress = state.progressByChapterId[item.id],
        enabled = enabled,
        open = { open(item.chapter) },
        sync = { sync(listOf(item.chapter)) },
        diagnose = { diagnose(item.chapter) },
        downloadThirdParty = downloadThirdParty?.takeIf { state.scan.hasEnabledDownloadSources }?.let { { it(item) } },
        downloadPlugin = downloadPlugin?.takeIf { state.scan.hasEnabledDownloadSources }?.let { { it(item) } },
    )
}

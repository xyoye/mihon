package com.xyoye.mihon.manga

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.xyoye.mihon.thirdparty.model.ChapterSourceDiagnostic
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.ui.ChapterSourceDiagnosticDialog
import com.xyoye.mihon.thirdparty.ui.SyncTargetDialog
import eu.kanade.tachiyomi.source.isLocalOrStub
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import tachiyomi.domain.chapter.model.Chapter

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Assembles third-party actions shared by compact and expanded manga details layouts.
 */
data class ThirdPartyMangaActions(
    // Opens a chapter from a third party.
    val open: (Chapter) -> Unit,
    // Download from a third party.
    val downloadThirdParty: ((ChapterList.Item) -> Unit)?,
    // Download from plugin.
    val downloadPlugin: ((ChapterList.Item) -> Unit)?,
    // Refresh or Cancel Scanning.
    val refresh: (() -> Unit)?,
    // Shows synchronised window.
    val sync: (List<Chapter>) -> Unit,
    // Show Source Diagnosis.
    val diagnose: (Chapter) -> Unit,
)

/**
 * Focuss third-party window and navigation behaviour on the Fork page extension.
 *
 * @param context Page Context.
 * @param successState Current manga and chapter information.
 * @param refresh Scan-refresh callback.
 * @param clearSelection Clears original multiple states.
 * @param downloadThirdParty Third-party download entrance.
 * @param downloadPlugin Plugin Download Entry.
 * @return A third-party operation pool for the current page.
 */
@Composable
fun thirdPartyMangaActions(
    context: Context,
    successState: MangaViewModel.State.Success,
    refresh: () -> Unit,
    clearSelection: () -> Unit,
    downloadThirdParty: (ChapterList.Item) -> Unit,
    downloadPlugin: (ChapterList.Item) -> Unit,
): ThirdPartyMangaActions {
    val graph = context.appGraph
    val scope = rememberCoroutineScope()
    var diagnosticChapter by remember { mutableStateOf<Chapter?>(null) }
    var diagnostics by remember { mutableStateOf<List<ChapterSourceDiagnostic>?>(null) }
    var syncChapters by remember { mutableStateOf<List<Chapter>?>(null) }
    syncChapters?.let { chapters ->
        val settings = graph.thirdPartySourcePreferences.settings.get().normalized()
        val instances = settings.instances.filter { it.enabled }
        val selectedChapterIds = chapters.mapTo(HashSet(), Chapter::id)
        val downloadedChapterIds = successState.chapters
            .filterIsInstance<ChapterList.Item>()
            .filter { it.isDownloaded && it.id in selectedChapterIds }
            .mapTo(HashSet()) { it.id }
        SyncTargetDialog(
            instances = instances,
            chapterIds = selectedChapterIds,
            downloadedChapterIds = downloadedChapterIds,
            matchedChapterIdsBySourceId = successState.thirdParty.scan.matchedChapterIdsBySourceId,
            onDismissRequest = { syncChapters = null },
            onConfirm = { selection ->
                graph.thirdPartySourcePreferences.settings.set(
                    settings.copy(
                        lastSyncTargetIds = selection.sourceIds,
                    ),
                )
                scope.launch {
                    graph.thirdPartyTransferManager.enqueueUploads(
                        manga = successState.manga,
                        chapters = chapters,
                        sourceIds = selection.sourceIds,
                        existingChapterIdsBySourceId =
                        successState.thirdParty.scan.matchedChapterIdsBySourceId,
                        downloadedChapterIds = downloadedChapterIds,
                        overwriteExisting = selection.overwriteExisting,
                        deleteLocalAfterSuccess = selection.deleteLocalAfterSuccess,
                        migrateToLocalAfterSuccess = selection.migrateToLocalAfterSuccess,
                    )
                }
                clearSelection()
                syncChapters = null
            },
        )
    }

    diagnosticChapter?.let { chapter ->
        ChapterSourceDiagnosticDialog(
            diagnostics = diagnostics,
            onDismissRequest = {
                diagnosticChapter = null
                diagnostics = null
            },
            onOpenOnce = { diagnostic ->
                diagnosticChapter = null
                diagnostics = null
                clearSelection()
                context.startActivity(
                    ReaderActivity.newIntent(
                        context = context,
                        mangaId = chapter.mangaId,
                        chapterId = chapter.id,
                        sourceKind = diagnostic.sourceKind,
                        thirdPartySourceId = diagnostic.sourceId,
                    ),
                )
            },
        )
    }

    return ThirdPartyMangaActions(
        open = { chapter ->
            context.startActivity(
                ReaderActivity.newIntent(
                    context = context,
                    mangaId = chapter.mangaId,
                    chapterId = chapter.id,
                    sourceKind = ContentSourceKind.THIRD_PARTY,
                ),
            )
        },
        downloadThirdParty = downloadThirdParty.takeIf { !successState.source.isLocalOrStub() },
        downloadPlugin = downloadPlugin.takeIf { !successState.source.isLocalOrStub() },
        refresh = refresh.takeIf { successState.thirdParty.scan.hasEnabledSources },
        sync = { syncChapters = it },
        diagnose = { chapter ->
            diagnosticChapter = chapter
            diagnostics = null
            scope.launch {
                diagnostics = graph.chapterSourceDiagnoser.diagnose(
                    successState.manga,
                    chapter,
                    successState.source,
                )
            }
        },
    )
}

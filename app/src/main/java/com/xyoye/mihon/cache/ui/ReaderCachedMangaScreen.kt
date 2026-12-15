package com.xyoye.mihon.cache.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.xyoye.mihon.cache.ReaderCacheVariantKind
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.manga.components.MangaBottomActionMenu
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.FlipToBack
import mihon.icons.materialsymbols.rounded.SelectAll
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TabText
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.selectedBackground

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/12
 * desc  : Displays one manga's cached chapters by source and starts source-locked cache-only reading.
 */
internal data class ReaderCachedMangaScreen(
    // The normalized manga ID used by the cache index.
    val mangaIdentity: String,
    // The manga title registered in the cache index.
    val mangaTitle: String,
) : Screen() {
    /** Draw the list of cached chapters. */
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val repository = remember { context.appGraph.readerCacheRepository }
        val scope = rememberCoroutineScope()
        var refreshToken by remember { mutableIntStateOf(0) }
        val sources by produceState<List<CachedSourceTab>?>(
            null,
            refreshToken,
            mangaIdentity,
            mangaTitle,
        ) {
            value = withContext(Dispatchers.IO) {
                loadCachedSources(repository, mangaIdentity)
            }
        }
        val sourceTabs = sources.orEmpty()
        val pagerState = rememberPagerState { sourceTabs.size }
        var selectedChapterIds by remember(mangaIdentity) { mutableStateOf(emptySet<String>()) }
        var deleteSelectionTarget by remember { mutableStateOf<List<CachedSourceChapterItem>?>(null) }

        LaunchedEffect(sourceTabs.size) {
            if (sourceTabs.isNotEmpty() && pagerState.currentPage > sourceTabs.lastIndex) {
                // After deleting the last source, return to the new end to prevent the Pager from retaining out-of-bounds page numbers.
                pagerState.scrollToPage(sourceTabs.lastIndex)
            }
        }
        LaunchedEffect(pagerState.currentPage) {
            // Chapters from different sources belong to separate selection fields. When switching tabs, the current selection mode is exited.
            selectedChapterIds = emptySet()
        }

        deleteSelectionTarget?.takeIf { targets -> targets.isNotEmpty() }?.let { targets ->
            val target = targets.first()
            val sourceName = cacheSourceDisplayName(
                target.summary.variantKind,
                target.summary.sourceKey,
                target.summary.sourceLabel,
                disambiguate = shouldDisambiguateSource(
                    sourceTabs,
                    target.summary.sourceLabel,
                ),
            )
            CacheDeleteDialog(
                title = stringResource(MR.strings.xyoye_reader_cache_delete_chapter),
                message = stringResource(
                    MR.strings.xyoye_reader_cache_delete_source_chapters_confirm,
                    sourceName,
                    targets.size,
                ),
                onDismiss = { deleteSelectionTarget = null },
                onConfirm = {
                    deleteSelectionTarget = null
                    selectedChapterIds = emptySet()
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            repository.clearCachedSourceChapters(
                                mangaTitle = mangaTitle,
                                chapterIds = targets.mapTo(mutableSetOf(), CachedSourceChapterItem::chapterId),
                                variantKind = target.summary.variantKind,
                                sourceKey = target.summary.sourceKey,
                            )
                        }
                        refreshToken++
                    }
                },
            )
        }

        BackHandler(enabled = selectedChapterIds.isNotEmpty()) {
            selectedChapterIds = emptySet()
        }

        val currentSource = sourceTabs.getOrNull(pagerState.currentPage)
        Scaffold(
            topBar = {
                AppBar(
                    title = mangaTitle,
                    navigateUp = navigator::pop,
                    actionModeCounter = selectedChapterIds.size,
                    onCancelActionMode = { selectedChapterIds = emptySet() },
                    actionModeActions = {
                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_select_all),
                                    icon = MaterialSymbols.Rounded.SelectAll,
                                    onClick = {
                                        selectedChapterIds = currentSource
                                            ?.chapters
                                            ?.mapTo(mutableSetOf()) { item -> item.chapterId }
                                            .orEmpty()
                                    },
                                ),
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_select_inverse),
                                    icon = MaterialSymbols.Rounded.FlipToBack,
                                    onClick = {
                                        // Each source is an independent selection field, and the inverse selection only processes the chapters in the current tab.
                                        selectedChapterIds = currentSource
                                            ?.chapters
                                            ?.mapNotNullTo(mutableSetOf()) { item ->
                                                item.chapterId.takeUnless(selectedChapterIds::contains)
                                            }
                                            .orEmpty()
                                    },
                                ),
                            ),
                        )
                    },
                )
            },
            bottomBar = {
                MangaBottomActionMenu(
                    visible = selectedChapterIds.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onDeleteClicked = {
                        deleteSelectionTarget = currentSource
                            ?.chapters
                            ?.filter { item -> item.chapterId in selectedChapterIds }
                    },
                )
            },
        ) { contentPadding ->
            when {
                // The cache index and page summary are read in the background to prevent disk scanning from blocking the first frame.
                sources == null -> LoadingScreen(modifier = Modifier.padding(contentPadding))

                // Show the empty state after the final complete chapter is deleted.
                sources.orEmpty().isEmpty() -> EmptyScreen(
                    stringRes = MR.strings.xyoye_reader_cache_no_chapters,
                    modifier = Modifier.padding(contentPadding),
                )

                // The cache index already contains the page structure required for reading, so manga and chapters need not remain in the database.
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = contentPadding.calculateTopPadding()),
                    ) {
                        PrimaryScrollableTabRow(
                            selectedTabIndex = pagerState.currentPage,
                            edgePadding = 0.dp,
                        ) {
                            sourceTabs.forEachIndexed { index, source ->
                                Tab(
                                    selected = pagerState.currentPage == index,
                                    onClick = {
                                        scope.launch { pagerState.animateScrollToPage(index) }
                                    },
                                    text = {
                                        TabText(
                                            text = cacheSourceDisplayName(
                                                source.variantKind,
                                                source.sourceKey,
                                                source.sourceLabel,
                                                disambiguate = shouldDisambiguateSource(
                                                    sourceTabs,
                                                    source.sourceLabel,
                                                ),
                                            ),
                                            badgeCount = source.chapters.size,
                                        )
                                    },
                                    unselectedContentColor = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.Top,
                            key = { page ->
                                val source = sourceTabs[page]
                                source.variantKind to source.sourceKey
                            },
                        ) { page ->
                            val currentSource = sourceTabs[page]
                            LazyColumn(
                                contentPadding = PaddingValues(
                                    bottom = contentPadding.calculateBottomPadding(),
                                ),
                            ) {
                                items(currentSource.chapters, key = CachedSourceChapterItem::chapterId) { item ->
                                    val selected = item.chapterId in selectedChapterIds
                                    val sourceLabel = cacheSourceDisplayName(
                                        item.summary.variantKind,
                                        item.summary.sourceKey,
                                        item.summary.sourceLabel,
                                        disambiguate = shouldDisambiguateSource(
                                            sourceTabs,
                                            item.summary.sourceLabel,
                                        ),
                                    )
                                    ListItem(
                                        supportingContent = {
                                            Text(
                                                stringResource(
                                                    MR.strings.xyoye_reader_cache_chapter_summary,
                                                    item.summary.cachedPageCount,
                                                    item.summary.pageCount,
                                                    formatCacheSize(item.summary.bytes),
                                                ),
                                            )
                                        },
                                        modifier = Modifier
                                            .selectedBackground(selected)
                                            .combinedClickable(
                                                onLongClick = {
                                                    selectedChapterIds = selectedChapterIds.toggle(item.chapterId)
                                                },
                                                onClick = {
                                                    if (selectedChapterIds.isNotEmpty()) {
                                                        // In selection mode, clicking only adjusts the selection and does not enter reading mode.
                                                        selectedChapterIds = selectedChapterIds.toggle(item.chapterId)
                                                    } else {
                                                        // In normal mode, clicking maintains the original cache-only reading behavior.
                                                        context.startActivity(
                                                            ReaderActivity.newCacheIntent(
                                                                context = context,
                                                                mangaIdentity = mangaIdentity,
                                                                chapterId = item.chapterId,
                                                                variantKind = item.summary.variantKind,
                                                                sourceKey = item.summary.sourceKey,
                                                                sourceLabel = sourceLabel,
                                                            ),
                                                        )
                                                    }
                                                },
                                            ),
                                    ) { Text(item.displayName) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Toggles a chapter's stable identity in the selected set.
 *
 * @param chapterId Stable identity of the logical chapter.
 * @return The new collection after switching.
 */
private fun Set<String>.toggle(chapterId: String): Set<String> {
    return if (chapterId in this) {
        // Deselect the selected chapter when it is operated again.
        this - chapterId
    } else {
        // Add to the current selection when operating on an unselected chapter.
        this + chapterId
    }
}

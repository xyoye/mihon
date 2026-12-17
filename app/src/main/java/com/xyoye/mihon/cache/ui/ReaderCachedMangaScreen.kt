package com.xyoye.mihon.cache.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.xyoye.mihon.cache.ReaderCacheClearResult
import com.xyoye.mihon.cache.ReaderCacheSourceIdentity
import com.xyoye.mihon.cache.ReaderCacheVariantKind
import eu.kanade.core.preference.asState
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.manga.components.ChapterHeader
import eu.kanade.presentation.manga.components.MangaBottomActionMenu
import eu.kanade.presentation.util.Screen
import eu.kanade.presentation.util.isTabletUi
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.FlipToBack
import mihon.icons.materialsymbols.rounded.SelectAll
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.TwoPanelBox
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.TabText
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen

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
        val haptic = LocalHapticFeedback.current
        val tabletUi = isTabletUi()
        val layoutDirection = LocalLayoutDirection.current
        val infoScrollState = rememberScrollState()
        val preferences = remember { context.appGraph.readerCachePreferences }
        var sortType by remember(mangaIdentity) { preferences.chapterSortType(mangaIdentity).asState(scope) }
        var sortDescending by remember(mangaIdentity) {
            preferences.chapterSortDescending(mangaIdentity).asState(scope)
        }
        var showSortDialog by rememberSaveable { mutableStateOf(false) }
        var descriptionExpanded by rememberSaveable(mangaIdentity) { mutableStateOf(false) }
        var refreshToken by remember { mutableIntStateOf(0) }
        val cachedManga by produceState<CachedMangaItem?>(null, mangaIdentity, refreshToken) {
            value = withContext(Dispatchers.IO) {
                loadCachedManga(context, repository, mangaIdentity).firstOrNull()
            }
        }
        var sources by remember(mangaIdentity) { mutableStateOf<List<CachedSourceTab>?>(null) }
        LaunchedEffect(mangaIdentity) {
            sources = withContext(Dispatchers.IO) { loadCachedSources(repository, mangaIdentity) }
        }
        val snackbarHostState = remember { SnackbarHostState() }
        var isDeleting by remember { mutableStateOf(false) }
        var showDeleteSources by remember { mutableStateOf(false) }
        val sourceTabs = remember(sources, sortType, sortDescending) {
            sources.orEmpty().map { source ->
                source.copy(chapters = source.chapters.sortedWith(cachedChapterComparator(sortType, sortDescending)))
            }
        }
        val pagerState = rememberPagerState { sourceTabs.size }
        val chapterListStates = sourceTabs.map { source ->
            key(source.variantKind, source.sourceKey) { rememberLazyListState() }
        }
        val appBarFadeDistance = with(LocalDensity.current) { 64.dp.toPx() }
        val headerScrollState = rememberSaveable(
            mangaIdentity,
            saver = Saver<ReaderCachedMangaHeaderScrollState, Float>(
                save = { it.offset },
                restore = { ReaderCachedMangaHeaderScrollState(it) },
            ),
        ) { ReaderCachedMangaHeaderScrollState() }
        val appBarAlpha by remember(appBarFadeDistance, tabletUi, infoScrollState, headerScrollState) {
            derivedStateOf {
                // Both layouts control the title bar based on the vertical position of the shared information area, and switching sources does not change the background state.
                val offset = if (tabletUi) infoScrollState.value.toFloat() else -headerScrollState.offset
                (offset / appBarFadeDistance).coerceIn(0f, 1f)
            }
        }
        var selectedChapterIds by remember(mangaIdentity) { mutableStateOf(emptySet<String>()) }
        var deleteSelectionTarget by remember { mutableStateOf<List<CachedSourceChapterItem>?>(null) }

        /**
         * After deletion is complete, first reload the source, then refresh the information or return to the management page to avoid leaving behind empty chapters and invalid tabs.
         *
         * @param operation Cache deletion operation performed in the IO thread.
         */
        fun deleteCache(operation: () -> ReaderCacheClearResult) {
            // Duplicate submissions are not accepted until the same deletion is completed.
            if (isDeleting) return
            isDeleting = true
            selectedChapterIds = emptySet()
            scope.launch {
                val (result, remaining) = try {
                    withContext(Dispatchers.IO) {
                        operation() to loadCachedSources(repository, mangaIdentity)
                    }
                } finally {
                    isDeleting = false
                }
                if (remaining.isEmpty()) {
                    // After the last chapter is deleted, the management page receives feedback and refreshes. The details no longer remain on an empty page.
                    ReaderCacheManagementScreen.reportDeletion(result)
                    navigator.pop()
                } else {
                    // Retain the scroll position of the shared information area and only update the source list and cache summary.
                    sources = remaining
                    refreshToken++
                    snackbarHostState.showCacheDeletion(
                        context.stringResource(
                            MR.strings.xyoye_reader_cache_deleted,
                            formatCacheSize(result.bytes),
                        ),
                    )
                }
            }
        }

        if (showDeleteSources) {
            val current = sourceTabs.getOrNull(pagerState.currentPage)
            ReaderCacheDeleteSourcesDialog(
                sources = sourceTabs,
                initialSource = current?.let { ReaderCacheSourceIdentity(it.variantKind, it.sourceKey) },
                onDismiss = { showDeleteSources = false },
                onConfirm = { selected ->
                    showDeleteSources = false
                    deleteCache { repository.clearCachedSources(mangaTitle, selected) }
                },
            )
        }

        if (showSortDialog) {
            ReaderCachedChapterSortDialog(
                type = sortType,
                descending = sortDescending,
                onDismiss = { showSortDialog = false },
                onSelect = { selected ->
                    if (selected == sortType) {
                        // Switch direction when repeatedly selecting the current sort item, consistent with regular manga details.
                        sortDescending = !sortDescending
                    } else {
                        // When switching the sorting method, the direction is retained, and the selection is immediately persisted for the current manga.
                        sortType = selected
                    }
                },
            )
        }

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
                    deleteCache {
                        repository.clearCachedSourceChapters(
                            mangaTitle = mangaTitle,
                            chapterIds = targets.mapTo(mutableSetOf(), CachedSourceChapterItem::chapterId),
                            variantKind = target.summary.variantKind,
                            sourceKey = target.summary.sourceKey,
                        )
                    }
                },
            )
        }

        BackHandler(enabled = isDeleting || selectedChapterIds.isNotEmpty()) {
            selectedChapterIds = emptySet()
        }

        val currentSource = sourceTabs.getOrNull(pagerState.currentPage)
        Scaffold(
            topBar = {
                AppBar(
                    title = null,
                    backgroundColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp)
                        .copy(alpha = if (selectedChapterIds.isNotEmpty()) 1f else appBarAlpha),
                    navigateUp = { if (!isDeleting) navigator.pop() },
                    actions = {
                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_sort),
                                    icon = MaterialSymbols.Rounded.FilterList,
                                    onClick = { showSortDialog = true },
                                    enabled = !isDeleting,
                                ),
                                AppBar.Action(
                                    title = stringResource(MR.strings.xyoye_reader_cache_delete_sources),
                                    icon = MaterialSymbols.Rounded.Delete,
                                    enabled = !isDeleting && sourceTabs.isNotEmpty(),
                                    onClick = { showDeleteSources = true },
                                ),
                            ),
                        )
                    },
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
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                MangaBottomActionMenu(
                    visible = selectedChapterIds.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().wrapContentWidth(Alignment.End)
                        .fillMaxWidth(if (tabletUi) 0.5f else 1f),
                    onDeleteClicked = {
                        deleteSelectionTarget = currentSource
                            ?.chapters
                            ?.filter { item -> item.chapterId in selectedChapterIds }
                    },
                )
            },
        ) { contentPadding ->
            val mangaInfo: @Composable (Boolean) -> Unit = { large ->
                Column {
                    ReaderCachedMangaHeader(
                        coverData = cachedManga?.coverData,
                        title = mangaTitle,
                        author = cachedManga?.summary?.author,
                        status = cachedManga?.summary?.status ?: SManga.UNKNOWN.toLong(),
                        sourceLabel = cachedManga?.summary?.sourceLabel,
                        onTitleClick = { navigator.push(GlobalSearchScreen(mangaTitle)) },
                        onTitleLongClick = { context.copyToClipboard(mangaTitle, mangaTitle) },
                        isTabletUi = large,
                        appBarPadding = contentPadding.calculateTopPadding(),
                    )
                    cachedManga?.let { manga ->
                        ReaderCachedMangaActionRow(
                            inLibrary = manga.libraryMangaId != null,
                            cacheSize = formatCacheSize(manga.summary.bytes),
                            lastRead = manga.lastReadAt?.let { date ->
                                relativeTimeSpanString(date.toEpochMilliseconds())
                            } ?: stringResource(MR.strings.xyoye_reader_cache_no_read_history),
                            onOpenManga = {
                                manga.libraryMangaId?.let { id -> navigator.push(MangaScreen(id)) }
                            },
                        )
                    }
                    ReaderCachedMangaDescription(
                        description = cachedManga?.summary?.description,
                        expanded = descriptionExpanded,
                        onToggle = { descriptionExpanded = !descriptionExpanded },
                    )
                }
            }
            val sourceNavigation: @Composable () -> Unit = {
                Column {
                    ChapterHeader(
                        enabled = false,
                        chapterCount = currentSource?.chapters?.size,
                        missingChapterCount = 0,
                        onClick = {},
                    )
                    // Single sources also show attribution, and empty lists do not create invalid TabRows.
                    if (sourceTabs.isNotEmpty()) {
                        PrimaryScrollableTabRow(
                            selectedTabIndex = pagerState.currentPage.coerceAtMost(sourceTabs.lastIndex),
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
                    }
                }
            }
            val chapterContent: @Composable () -> Unit = {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.Top,
                    key = { page ->
                        val source = sourceTabs[page]
                        source.variantKind to source.sourceKey
                    },
                ) { page ->
                    val currentSource = sourceTabs.getOrNull(page) ?: return@HorizontalPager
                    val listState = chapterListStates.getOrNull(page) ?: return@HorizontalPager
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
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
                            ReaderCachedChapterItem(
                                title = item.displayName,
                                summary = stringResource(
                                    MR.strings.xyoye_reader_cache_chapter_summary,
                                    item.summary.cachedPageCount,
                                    item.summary.pageCount,
                                    formatCacheSize(item.summary.bytes),
                                ),
                                selected = selected,
                                modifier = Modifier.fillMaxWidth(),
                                onLongClick = {
                                    selectedChapterIds = selectedChapterIds.toggle(item.chapterId)
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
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
                            )
                        }
                    }
                }
            }
            when {
                // The cache index and page summary are read in the background to prevent disk scanning from blocking the first frame.
                sources == null -> LoadingScreen(modifier = Modifier.padding(contentPadding))
                // A clear empty state is still provided when the cache has been discarded upon initial access.
                sourceTabs.isEmpty() -> EmptyScreen(
                    stringRes = MR.strings.xyoye_reader_cache_no_chapters,
                    modifier = Modifier.padding(contentPadding),
                )
                // The large screen continues to use the left and right columns of the upstream details, with each side scrolling independently.
                tabletUi -> TwoPanelBox(
                    modifier = Modifier.padding(
                        start = contentPadding.calculateStartPadding(layoutDirection),
                        end = contentPadding.calculateEndPadding(layoutDirection),
                    ),
                    startContent = {
                        Column(
                            modifier = Modifier
                                .verticalScroll(infoScrollState)
                                .padding(bottom = contentPadding.calculateBottomPadding()),
                        ) { mangaInfo(true) }
                    },
                    endContent = {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()),
                        ) {
                            sourceNavigation()
                            Box(modifier = Modifier.weight(1f)) { chapterContent() }
                        }
                    },
                )
                // The mobile phone's portrait mode continues to use a layout with continuous scrolling of materials and chapters.
                else -> ReaderCachedMangaCollapsingHeader(
                    state = headerScrollState,
                    topPadding = contentPadding.calculateTopPadding(),
                    header = { mangaInfo(false) },
                    navigation = sourceNavigation,
                    content = chapterContent,
                    modifier = Modifier.padding(
                        start = contentPadding.calculateStartPadding(layoutDirection),
                        end = contentPadding.calculateEndPadding(layoutDirection),
                    ),
                )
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

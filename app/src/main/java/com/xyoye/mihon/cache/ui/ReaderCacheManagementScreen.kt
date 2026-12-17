package com.xyoye.mihon.cache.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.xyoye.mihon.cache.ReaderCacheClearResult
import com.xyoye.mihon.cache.ReaderCacheSortType
import eu.kanade.core.preference.asState
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import eu.kanade.presentation.manga.components.MangaBottomActionMenu
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.LocalBackPress
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.FlipToBack
import mihon.icons.materialsymbols.rounded.SelectAll
import mihon.icons.materialsymbols.rounded.Settings
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.compareToWithCollator
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.Badge
import tachiyomi.presentation.core.components.BadgeGroup
import tachiyomi.presentation.core.components.SortItem
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import tachiyomi.presentation.core.util.selectedBackground
import androidx.compose.foundation.lazy.grid.items as gridItems

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/12
 * desc  : Displays readable unified-cache content using library display preferences and provides manga-level cleanup actions.
 */
data object ReaderCacheManagementScreen : Screen() {
    // Pass the deletion result of the last chapter across parent-child navigation. The feedback is only consumed once.
    private val deletionResults = Channel<ReaderCacheClearResult>(Channel.CONFLATED)

    /**
     * Register the deletion results before exiting the details page. The management page, which will be redisplayed, is responsible for refreshing and providing prompts.
     *
     * @param result Completed cache cleanup results.
     */
    internal fun reportDeletion(result: ReaderCacheClearResult) {
        deletionResults.trySend(result)
    }

    /** Render the cached manga list. */
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val backPress = LocalBackPress.current
        val context = LocalContext.current
        val repository = remember { context.appGraph.readerCacheRepository }
        val scope = rememberCoroutineScope()
        val libraryPreferences = remember { context.appGraph.libraryPreferences }
        val displayModeState = remember { libraryPreferences.displayMode.asState(scope) }
        val displayMode by displayModeState
        val isLandscape =
            LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val columnsState = remember(isLandscape) {
            (if (isLandscape) libraryPreferences.landscapeColumns else libraryPreferences.portraitColumns).asState(
                scope,
            )
        }
        val columns by columnsState
        var refreshToken by remember { mutableIntStateOf(0) }
        val items by produceState<List<CachedMangaItem>?>(null, refreshToken) {
            value = withContext(Dispatchers.IO) { loadCachedManga(context, repository) }
        }
        var selectedIdentities by remember { mutableStateOf(emptySet<String>()) }
        var deleteTargets by remember { mutableStateOf<List<CachedMangaItem>?>(null) }
        val cachePreferences = remember { context.appGraph.readerCachePreferences }
        var sortType by remember { cachePreferences.sortType.asState(scope) }
        var sortDescending by remember { cachePreferences.sortDescending.asState(scope) }
        var showSortDialog by remember { mutableStateOf(false) }

        val snackbarHostState = remember { SnackbarHostState() }
        LaunchedEffect(Unit) {
            for (result in deletionResults) {
                selectedIdentities = emptySet()
                refreshToken++
                snackbarHostState.showCacheDeletion(
                    context.stringResource(MR.strings.xyoye_reader_cache_deleted, formatCacheSize(result.bytes)),
                )
            }
        }

        val sortedItems = remember(items, sortType, sortDescending) {
            items.orEmpty().sortedWith(cacheComparator(sortType, sortDescending))
        }

        deleteTargets?.takeIf { it.isNotEmpty() }?.let { targets ->
            CacheDeleteDialog(
                title = stringResource(MR.strings.xyoye_reader_cache_delete_manga),
                message = stringResource(
                    MR.strings.xyoye_reader_cache_delete_manga_selection_confirm,
                    targets.size,
                ),
                onDismiss = { deleteTargets = null },
                onConfirm = {
                    deleteTargets = null
                    selectedIdentities = emptySet()
                    scope.launch {
                        val releasedBytes = withContext(Dispatchers.IO) {
                            targets.sumOf { target -> repository.clearCachedManga(target.mangaTitle).bytes }
                        }
                        refreshToken++
                        snackbarHostState.showCacheDeletion(
                            context.stringResource(
                                MR.strings.xyoye_reader_cache_deleted,
                                formatCacheSize(releasedBytes),
                            ),
                        )
                    }
                },
            )
        }

        if (showSortDialog) {
            TabbedDialog(
                onDismissRequest = { showSortDialog = false },
                tabTitles = listOf(stringResource(MR.strings.xyoye_reader_cache_sort)),
            ) { _ ->
                Column(
                    modifier = Modifier
                        .padding(vertical = TabbedDialogPaddings.Vertical)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ReaderCacheSortType.entries.forEach { type ->
                        SortItem(
                            label = stringResource(
                                when (type) {
                                    ReaderCacheSortType.TIME -> MR.strings.xyoye_reader_cache_sort_time
                                    ReaderCacheSortType.SIZE -> MR.strings.xyoye_reader_cache_sort_size
                                    ReaderCacheSortType.NAME -> MR.strings.xyoye_reader_cache_sort_name
                                    ReaderCacheSortType.CHAPTERS -> MR.strings.xyoye_reader_cache_sort_chapters
                                },
                            ),
                            sortDescending = sortDescending.takeIf { sortType == type },
                            onClick = {
                                if (sortType == type) {
                                    // Consistent with the library, clicking on the current sorting item only switches the direction and keeps the pop-up layer open.
                                    sortDescending = !sortDescending
                                } else {
                                    // Consistent with the library, the current direction is retained when switching sort items.
                                    sortType = type
                                }
                            },
                        )
                    }
                }
            }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.xyoye_reader_cache_management),
                    navigateUp = { backPress?.invoke() ?: navigator.pop() },
                    actionModeCounter = selectedIdentities.size,
                    onCancelActionMode = { selectedIdentities = emptySet() },
                    actionModeActions = {
                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_select_all),
                                    icon = MaterialSymbols.Rounded.SelectAll,
                                    onClick = {
                                        selectedIdentities = items.orEmpty()
                                            .mapTo(mutableSetOf()) { it.summary.identity }
                                    },
                                ),
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_select_inverse),
                                    icon = MaterialSymbols.Rounded.FlipToBack,
                                    onClick = {
                                        selectedIdentities = items.orEmpty()
                                            .mapTo(mutableSetOf()) { it.summary.identity }
                                            .filterNotTo(mutableSetOf(), selectedIdentities::contains)
                                    },
                                ),
                            ),
                        )
                    },
                    actions = {
                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.xyoye_reader_cache_sort),
                                    icon = MaterialSymbols.Rounded.FilterList,
                                    onClick = { showSortDialog = true },
                                ),
                                AppBar.Action(
                                    title = stringResource(MR.strings.xyoye_reader_cache),
                                    icon = MaterialSymbols.Rounded.Settings,
                                    onClick = { navigator.push(ReaderCacheSettingsScreen) },
                                ),
                            ),
                        )
                    },
                )
            },
            bottomBar = {
                MangaBottomActionMenu(
                    visible = selectedIdentities.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onDeleteClicked = {
                        deleteTargets = items.orEmpty().filter { it.summary.identity in selectedIdentities }
                    },
                )
            },
        ) { contentPadding ->
            BackHandler(enabled = selectedIdentities.isNotEmpty()) {
                selectedIdentities = emptySet()
            }
            when {
                // Display the confirmed loading status when index reading is not yet complete.
                items == null -> LoadingScreen(modifier = Modifier.padding(contentPadding))

                // Do not display empty manga with only metadata when there are no readable pages.
                items.orEmpty().isEmpty() -> EmptyScreen(
                    stringRes = MR.strings.xyoye_reader_cache_no_manga,
                    modifier = Modifier.padding(contentPadding),
                )

                else -> {
                    val gridColumns = if (columns == 0) GridCells.Adaptive(128.dp) else GridCells.Fixed(columns)
                    val openItem: (CachedMangaItem) -> Unit = { item ->
                        // Details take up the entire page independently to avoid further sub-columns in the right column on tablets.
                        (navigator.parent ?: navigator).push(
                            ReaderCachedMangaScreen(
                                mangaIdentity = item.summary.identity,
                                mangaTitle = item.mangaTitle,
                            ),
                        )
                    }
                    when (displayMode) {
                        // List mode displays a cache summary, making it easy to directly compare the size of the cached content.
                        LibraryDisplayMode.List -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                top = contentPadding.calculateTopPadding() + 8.dp,
                                bottom = contentPadding.calculateBottomPadding() + 8.dp,
                            ),
                        ) {
                            items(sortedItems, key = { it.summary.identity }) { item ->
                                CachedMangaListItem(
                                    item = item,
                                    context = context,
                                    repository = repository,
                                    scope = scope,
                                    selected = item.summary.identity in selectedIdentities,
                                    onClick = {
                                        if (selectedIdentities.isNotEmpty()) {
                                            selectedIdentities = selectedIdentities.toggle(item.summary.identity)
                                        } else {
                                            openItem(item)
                                        }
                                    },
                                    onLongClick = {
                                        selectedIdentities = selectedIdentities.toggle(item.summary.identity)
                                    },
                                )
                            }
                        }
                        // The three grid modes share the number of columns setting for the library and only change the information density of the cards.
                        else -> LazyVerticalGrid(
                            modifier = Modifier.fillMaxSize(),
                            columns = gridColumns,
                            contentPadding = PaddingValues(
                                start = 8.dp,
                                top = contentPadding.calculateTopPadding() + 8.dp,
                                end = 8.dp,
                                bottom = contentPadding.calculateBottomPadding() + 8.dp,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            gridItems(sortedItems, key = { it.summary.identity }) { item ->
                                CachedMangaGridItem(
                                    item = item,
                                    displayMode = displayMode,
                                    context = context,
                                    repository = repository,
                                    scope = scope,
                                    selected = item.summary.identity in selectedIdentities,
                                    onClick = {
                                        if (selectedIdentities.isNotEmpty()) {
                                            selectedIdentities = selectedIdentities.toggle(item.summary.identity)
                                        } else {
                                            openItem(item)
                                        }
                                    },
                                    onLongClick = {
                                        selectedIdentities = selectedIdentities.toggle(item.summary.identity)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Switch the status of the manga's stable identity in the current batch selection. */
private fun Set<String>.toggle(identity: String): Set<String> {
    return if (identity in this) this - identity else this + identity
}

/** Create a directional sorting comparator consistent with the library based on the cache summary. */
private fun cacheComparator(
    type: ReaderCacheSortType,
    descending: Boolean,
): Comparator<CachedMangaItem> {
    val comparator = when (type) {
        ReaderCacheSortType.TIME -> compareBy<CachedMangaItem> {
            it.summary.chapters.maxOfOrNull { chapter -> chapter.updatedAtMillis } ?: 0L
        }
        ReaderCacheSortType.SIZE -> compareBy { it.summary.bytes }
        ReaderCacheSortType.NAME -> Comparator { first, second ->
            first.mangaTitle.compareToWithCollator(second.mangaTitle)
        }
        ReaderCacheSortType.CHAPTERS -> compareBy { it.summary.chapters.size }
    }
    return if (descending) comparator.reversed() else comparator
}

/** Draw grid cards for cached manga and control the density of titles and summaries based on the library display mode. */
@Composable
private fun CachedMangaGridItem(
    item: CachedMangaItem,
    displayMode: LibraryDisplayMode,
    context: android.content.Context,
    repository: com.xyoye.mihon.cache.ReaderCacheRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val selectionColor = MaterialTheme.colorScheme.secondary
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onSecondary
    } else {
        LocalContentColor.current
    }
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .drawBehind {
                if (selected) drawRect(selectionColor)
            }
            .padding(4.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(MangaCover.Book.ratio),
                ) {
                    CachedMangaCover(
                        item = item,
                        cover = MangaCover.Book,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(if (selected) GRID_SELECTED_COVER_ALPHA else 1f),
                        context = context,
                        repository = repository,
                        scope = scope,
                    )
                    BadgeGroup(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp),
                    ) {
                        Badge(text = formatCacheSize(item.summary.bytes))
                    }
                    if (displayMode == LibraryDisplayMode.CompactGrid) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(bottomStart = 4.dp, bottomEnd = 4.dp))
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        1f to Color(0xAA000000),
                                    ),
                                )
                                .fillMaxHeight(0.33f)
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter),
                        )
                        Row(
                            modifier = Modifier.align(Alignment.BottomStart),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Text(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(8.dp),
                                text = item.mangaTitle,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                minLines = 1,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    color = Color.White,
                                    shadow = Shadow(
                                        color = Color.Black,
                                        blurRadius = 4f,
                                    ),
                                ),
                            )
                        }
                    }
                }
                if (displayMode == LibraryDisplayMode.ComfortableGrid) {
                    Text(
                        modifier = Modifier.padding(4.dp),
                        text = item.mangaTitle,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
    }
}

/** Renders cached manga in list mode, retaining the square covers and compact line height of the library list. */
@Composable
private fun CachedMangaListItem(
    item: CachedMangaItem,
    context: android.content.Context,
    repository: com.xyoye.mihon.cache.ReaderCacheRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .selectedBackground(selected)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CachedMangaCover(
            item = item,
            cover = MangaCover.Square,
            modifier = Modifier.fillMaxHeight(),
            context = context,
            repository = repository,
            scope = scope,
        )
        Text(
            text = item.mangaTitle,
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
        BadgeGroup {
            Badge(text = formatCacheSize(item.summary.bytes))
        }
    }
}

private const val GRID_SELECTED_COVER_ALPHA = 0.76f

/** Load the cached cover and, if the cover only has a web source, add it to the unified cache. */
@Composable
private fun CachedMangaCover(
    item: CachedMangaItem,
    cover: MangaCover,
    modifier: Modifier,
    context: android.content.Context,
    repository: com.xyoye.mihon.cache.ReaderCacheRepository,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    var isCoverPersisting by remember(item.summary.identity) { mutableStateOf(false) }
    var isCoverPersisted by remember(item.summary.identity) {
        mutableStateOf(!item.shouldPersistLoadedCover)
    }
    cover(
        data = item.coverData,
        modifier = modifier,
        onSuccess = { image ->
            // Covers in the network or Coil cache are only added once. If the write fails, subsequent load retries are allowed.
            if (!isCoverPersisted && !isCoverPersisting) {
                isCoverPersisting = true
                scope.launch {
                    isCoverPersisted = persistLoadedCover(
                        context = context,
                        repository = repository,
                        mangaTitle = item.mangaTitle,
                        image = image,
                    )
                    isCoverPersisting = false
                }
            }
        },
    )
}

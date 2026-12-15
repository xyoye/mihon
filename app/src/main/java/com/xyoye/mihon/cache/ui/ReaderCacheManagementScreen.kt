package com.xyoye.mihon.cache.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Delete
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import androidx.compose.foundation.lazy.grid.items as gridItems

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/12
 * desc  : Displays readable unified-cache content using library display preferences and provides manga-level cleanup actions.
 */
data object ReaderCacheManagementScreen : Screen() {
    /** Render the cached manga list. */
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val repository = remember { context.appGraph.readerCacheRepository }
        val scope = rememberCoroutineScope()
        var refreshToken by remember { mutableIntStateOf(0) }
        val items by produceState<List<CachedMangaItem>?>(null, refreshToken) {
            value = withContext(Dispatchers.IO) { loadCachedManga(context, repository) }
        }
        var deleteTarget by remember { mutableStateOf<CachedMangaItem?>(null) }

        deleteTarget?.let { target ->
            CacheDeleteDialog(
                title = stringResource(MR.strings.xyoye_reader_cache_delete_manga),
                message = stringResource(MR.strings.xyoye_reader_cache_delete_manga_confirm, target.mangaTitle),
                onDismiss = { deleteTarget = null },
                onConfirm = {
                    deleteTarget = null
                    scope.launch {
                        withContext(Dispatchers.IO) { repository.clearCachedManga(target.mangaTitle) }
                        refreshToken++
                    }
                },
            )
        }

        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.xyoye_reader_cache_management),
                    navigateUp = navigator::pop,
                )
            },
        ) { contentPadding ->
            when {
                // Display the confirmed loading status when index reading is not yet complete.
                items == null -> LoadingScreen(modifier = Modifier.padding(contentPadding))

                // Do not display empty manga with only metadata when there are no readable pages.
                items.orEmpty().isEmpty() -> EmptyScreen(
                    stringRes = MR.strings.xyoye_reader_cache_no_manga,
                    modifier = Modifier.padding(contentPadding),
                )

                // Reuse the library cover ratio to present manga-level cache entries in a grid.
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(128.dp),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        top = contentPadding.calculateTopPadding() + 12.dp,
                        end = 12.dp,
                        bottom = contentPadding.calculateBottomPadding() + 12.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    gridItems(items.orEmpty(), key = { item -> item.summary.identity }) { item ->
                        var isCoverPersisting by remember(item.summary.identity) { mutableStateOf(false) }
                        var isCoverPersisted by remember(item.summary.identity) {
                            mutableStateOf(!item.shouldPersistLoadedCover)
                        }
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.clickable {
                                navigator.push(
                                    ReaderCachedMangaScreen(
                                        mangaIdentity = item.summary.identity,
                                        mangaTitle = item.mangaTitle,
                                    ),
                                )
                            },
                        ) {
                            Box {
                                MangaCover.Book(
                                    data = item.coverData,
                                    modifier = Modifier.fillMaxWidth(),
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
                                IconButton(
                                    onClick = { deleteTarget = item },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(36.dp)
                                        .background(
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                            shape = CircleShape,
                                        ),
                                ) {
                                    Icon(
                                        imageVector = MaterialSymbols.Rounded.Delete,
                                        contentDescription = stringResource(MR.strings.action_delete),
                                    )
                                }
                            }
                            Text(
                                text = item.mangaTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    MR.strings.xyoye_reader_cache_manga_summary,
                                    item.summary.chapters.size,
                                    item.summary.sourceCount,
                                    formatCacheSize(item.summary.bytes),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

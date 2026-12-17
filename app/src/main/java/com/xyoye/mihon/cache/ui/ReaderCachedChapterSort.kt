package com.xyoye.mihon.cache.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.xyoye.mihon.cache.ReaderCacheChapterSortType
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import tachiyomi.core.common.util.lang.compareToWithCollator
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.SortItem
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Render the bottom pop-up layer for cached chapter sorting, using the same sorting items and direction interaction as in regular manga details.
 *
 * @param type Sorting method for the current manga.
 * @param descending Whether to sort in descending order.
 * @param onDismiss Close pop-up callback.
 * @param onSelect Callback for selecting the sorting method. When the current item is selected repeatedly, the page switches direction.
 */
@Composable
internal fun ReaderCachedChapterSortDialog(
    type: ReaderCacheChapterSortType,
    descending: Boolean,
    onDismiss: () -> Unit,
    onSelect: (ReaderCacheChapterSortType) -> Unit,
) {
    TabbedDialog(
        onDismissRequest = onDismiss,
        tabTitles = listOf(stringResource(MR.strings.action_sort)),
    ) { _ ->
        Column(
            modifier = Modifier
                .padding(vertical = TabbedDialogPaddings.Vertical)
                .verticalScroll(rememberScrollState()),
        ) {
            ReaderCacheChapterSortType.entries.forEach { item ->
                SortItem(
                    label = stringResource(
                        when (item) {
                            // The time corresponds to the time when the cache was generated or refreshed, not the date when the plugin was uploaded.
                            ReaderCacheChapterSortType.TIME -> MR.strings.xyoye_reader_cache_sort_time
                            // The name corresponds to the chapter name of the current source.
                            ReaderCacheChapterSortType.NAME -> MR.strings.xyoye_reader_cache_chapter_sort_name
                        },
                    ),
                    sortDescending = descending.takeIf { type == item },
                    onClick = { onSelect(item) },
                )
            }
        }
    }
}

/**
 * Create sorting rules for cached chapters. The name uses the local language comparison method of the library and the general chapter list.
 *
 * @param type Sorting method for the current manga.
 * @param descending Whether to sort in descending order.
 * @return A comparator that still disambiguates with a stable identity when the time or name is the same.
 */
internal fun cachedChapterComparator(
    type: ReaderCacheChapterSortType,
    descending: Boolean,
): Comparator<CachedSourceChapterItem> {
    val comparator = when (type) {
        // Comparison based on the cache time of the current source, without mixing in times from other sources.
        ReaderCacheChapterSortType.TIME -> compareBy { chapter: CachedSourceChapterItem ->
            chapter.summary.updatedAtMillis
        }
        // Compare by the name of the current source, maintaining consistency with the order of the mixed Chinese and English layout upstream.
        ReaderCacheChapterSortType.NAME -> Comparator { first, second ->
            first.displayName.compareToWithCollator(second.displayName)
        }
    }.thenBy(CachedSourceChapterItem::chapterId)
    return if (descending) comparator.reversed() else comparator
}

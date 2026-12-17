package com.xyoye.mihon.cache.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Stores one shared metadata-header offset across source tabs, independent of chapter-page switching.
 */
@Stable
internal class ReaderCachedMangaHeaderScrollState(initialOffset: Float = 0f) {
    // A negative value indicates that the information area is collapsed upward, while zero indicates that it is fully expanded.
    var offset by mutableFloatStateOf(initialOffset.coerceAtMost(0f))
        private set

    // The maximum number of pixels that can be collapsed, determined by the actual height of the data area after reserving space for the title bar.
    private var maxCollapse = 0f

    /**
     * Update the collapsible range of the information area and converge any offsets that may exceed the boundaries after layout changes.
     *
     * @param pixels The collapsible height, in pixels.
     */
    fun updateMaxCollapse(pixels: Float) {
        maxCollapse = pixels.coerceAtLeast(0f)
        offset = if (maxCollapse == 0f) {
            // Use the determined expanded position when the information area does not need to be collapsed.
            0f
        } else {
            // Retain the still-valid collapsed position when the height of the description changes.
            offset.coerceIn(-maxCollapse, 0f)
        }
    }

    /**
     * The consumption can still be used for the vertical displacement to expand or collapse the information area, and the remaining displacement is handed over to the chapter list.
     *
     * @param delta Gesture displacement, negative for upward movement, in pixels.
     * @return The actual displacement consumed.
     */
    fun consume(delta: Float): Float {
        if (maxCollapse == 0f) {
            // When measurement is not complete or there is no collapsible information, all gestures are handed over to the list.
            return 0f
        }
        val previous = offset
        offset = (previous + delta).coerceIn(-maxCollapse, 0f)
        return offset - previous
    }
}

/**
 * Retain the shared information area and source navigation outside the chapter pagination, and coordinate the vertical scrolling of the information area and the chapter list.
 *
 * @param state Scrolling status of the information area shared by all sources.
 * @param topPadding The height reserved for the title bar after the information area is collapsed.
 * @param header Cover, title, action bar, and summary.
 * @param navigation Number of chapters and Source tab.
 * @param content Only contains the paginated content of the chapter lists from each source.
 * @param modifier Modifier used to apply page safe margins.
 */
@Composable
internal fun ReaderCachedMangaCollapsingHeader(
    state: ReaderCachedMangaHeaderScrollState,
    topPadding: Dp,
    header: @Composable () -> Unit,
    navigation: @Composable () -> Unit,
    content: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val topPaddingPx = with(LocalDensity.current) { topPadding.toPx() }
    val scrollableState = rememberScrollableState(state::consume)
    val connection = remember(state) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // Swipe up to collapse the shared information area first; when swiping down, the chapter list returns to the top first, then the information area expands.
                return Offset(0f, state.consume(available.y.coerceAtMost(0f)))
            }
        }
    }
    Layout(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .nestedScroll(connection)
            .scrollable(scrollableState, Orientation.Vertical),
        contents = listOf(
            {
                Column(
                    modifier = Modifier.onSizeChanged { size ->
                        state.updateMaxCollapse(size.height - topPaddingPx)
                    },
                ) { header() }
            },
            { Column { navigation() } },
            { Box(modifier = Modifier.fillMaxSize()) { content() } },
        ),
    ) { (headerMeasurables, navigationMeasurables, contentMeasurables), constraints ->
        val looseConstraints = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val headerPlaceable = headerMeasurables.single().measure(looseConstraints)
        val navigationPlaceable = navigationMeasurables.single().measure(looseConstraints)
        val navigationY = (headerPlaceable.height + state.offset).roundToInt()
        val contentY = navigationY + navigationPlaceable.height
        val contentHeight = (constraints.maxHeight - contentY).coerceAtLeast(0)
        val contentPlaceable = contentMeasurables.single().measure(
            Constraints.fixed(constraints.maxWidth, contentHeight),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            headerPlaceable.place(0, state.offset.roundToInt())
            navigationPlaceable.place(0, navigationY)
            contentPlaceable.place(0, contentY)
        }
    }
}

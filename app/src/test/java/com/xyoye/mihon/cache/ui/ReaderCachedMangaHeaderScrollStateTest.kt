package com.xyoye.mihon.cache.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies shared header scroll boundaries and forwards remaining gestures to the chapter list.
 */
class ReaderCachedMangaHeaderScrollStateTest {
    /** Does not continue to scroll the list of consumption chapters upwards after the validation information area has been completely closed. */
    @Test
    fun leavesRemainingScrollForChaptersWhenCollapsed() {
        val state = ReaderCachedMangaHeaderScrollState()
        state.updateMaxCollapse(160f)

        assertEquals(-160f, state.consume(-250f))
        assertEquals(-160f, state.offset)
        assertEquals(0f, state.consume(-30f))
    }

    /** Verifies that downward expansion consumes only the remaining range without overscroll gaps. */
    @Test
    fun expandsWithoutOverscrolling() {
        val state = ReaderCachedMangaHeaderScrollState()
        state.updateMaxCollapse(160f)
        state.consume(-160f)

        assertEquals(50f, state.consume(50f))
        assertEquals(-110f, state.offset)
        assertEquals(110f, state.consume(400f))
        assertEquals(0f, state.offset)
    }

    /** Verifies that the header offset is clamped to the new valid range after description collapse or state restoration. */
    @Test
    fun clampsRestoredOffsetWhenHeaderHeightChanges() {
        val state = ReaderCachedMangaHeaderScrollState(-150f)
        state.updateMaxCollapse(120f)
        assertEquals(-120f, state.offset)

        state.updateMaxCollapse(60f)
        assertEquals(-60f, state.offset)

        state.updateMaxCollapse(-10f)
        assertEquals(0f, state.offset)
    }
}

package com.xyoye.mihon.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies synchronization filter combinations, empty chapter lists, and library state derivation.
 */
class LibrarySyncStateTest {
    /**
     * None of the empty and expired chapters match to create a false full sync.
     */
    @Test
    fun countsOnlyCurrentChapterMatches() {
        LibrarySyncState.from(emptySet(), setOf(1L)) shouldBe LibrarySyncState.NOT_SYNCED
        LibrarySyncState.from(setOf(1L, 2L), setOf(3L)) shouldBe LibrarySyncState.NOT_SYNCED
        LibrarySyncState.from(setOf(1L, 2L), setOf(1L, 3L)) shouldBe LibrarySyncState.PARTIALLY_SYNCED
        LibrarySyncState.from(setOf(1L, 2L), setOf(1L, 2L, 3L)) shouldBe LibrarySyncState.FULLY_SYNCED
    }

    /**
     * Adding a new chapter will reduce all syncs to partial sync, and restores all syncs after removing unsynchronized chapters.
     */
    @Test
    fun updatesCoverageWhenChapterListChanges() {
        val matched = setOf(1L, 2L)
        LibrarySyncState.from(setOf(1L, 2L), matched) shouldBe LibrarySyncState.FULLY_SYNCED
        LibrarySyncState.from(setOf(1L, 2L, 3L), matched) shouldBe LibrarySyncState.PARTIALLY_SYNCED
        LibrarySyncState.from(setOf(1L), matched) shouldBe LibrarySyncState.FULLY_SYNCED
    }

    /**
     * All three-state combinations of three states are exhaustive, multiple conditions should be taken together and the exclusions independently take effect.
     */
    @Test
    fun includesAnySelectedTypeAndHonorsExclusions() {
        val states = LibrarySyncState.entries
        for (notSynced in TriState.entries) {
            for (partial in TriState.entries) {
                for (full in TriState.entries) {
                    val conditions = listOf(notSynced, partial, full)
                    val filters = LibrarySyncFilters(notSynced, partial, full)
                    filters.isActive shouldBe conditions.any { it != TriState.DISABLED }
                    states.forEachIndexed { index, state ->
                        val expected = conditions[index] != TriState.ENABLED_NOT &&
                            (TriState.ENABLED_IS !in conditions || conditions[index] == TriState.ENABLED_IS)
                        filters.matches(state) shouldBe expected
                    }
                }
            }
        }
    }
}

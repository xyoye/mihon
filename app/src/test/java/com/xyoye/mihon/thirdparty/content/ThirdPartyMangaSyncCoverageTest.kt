package com.xyoye.mihon.thirdparty.content

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies chapter-coverage boundaries and deduplication rules shared by the library and manga details screens.
 */
class ThirdPartyMangaSyncCoverageTest {
    /**
     * Manga without current chapters are not complete, and stale chapter matches are excluded from the numerator.
     */
    @Test
    fun excludesRemovedChaptersAndHandlesEmptyLists() {
        val empty = ThirdPartyMangaSyncCoverage.from(emptySet(), setOf(99L))
        empty.progress shouldBe 0f
        empty.isComplete shouldBe false
        val partial = ThirdPartyMangaSyncCoverage.from(setOf(1L, 2L, 3L), setOf(1L, 99L))
        partial.totalChapters shouldBe 3
        partial.syncedChapters shouldBe 1
        partial.progress shouldBe (1f / 3f)
        partial.isComplete shouldBe false
    }

    /**
     * Multi-source merged duplicate chapters are counted only once and full hits are shown to be complete.
     */
    @Test
    fun countsChaptersOnceAcrossSources() {
        val matches = listOf(setOf(1L, 2L), setOf(2L, 3L)).flatten().toSet()
        val coverage = ThirdPartyMangaSyncCoverage.from(setOf(1L, 2L, 3L), matches)
        coverage.syncedChapters shouldBe 3
        coverage.progress shouldBe 1f
        coverage.isComplete shouldBe true
    }
}

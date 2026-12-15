package com.xyoye.mihon.cache

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/15
 * desc  : Verifies cache-only reading restoration by stable chapter identity and safe handling of expired chapters.
 */
class ReaderCacheRestorePolicyTest {

    /** Validates that the current chapter still exists and is not affected by a change in the order of the list. */
    @Test
    fun prefersStableCurrentChapterIdentity() {
        selectCachedChapterIdentity(
            restoredChapterId = "chapter-52",
            initialChapterId = "chapter-51",
            availableChapterIds = setOf("chapter-53", "chapter-51", "chapter-52"),
        ) shouldBe "chapter-52"
    }

    /** Returns the first entry after validating the current chapter. */
    @Test
    fun fallsBackToInitialEntryWhenCurrentChapterExpires() {
        selectCachedChapterIdentity(
            restoredChapterId = "chapter-52",
            initialChapterId = "chapter-51",
            availableChapterIds = setOf("chapter-51", "chapter-53"),
        ) shouldBe "chapter-51"
    }

    /** Do not miss the selection of other chapters when verifying that both the current chapter and the first entry are expired. */
    @Test
    fun rejectsOtherChaptersWithoutStableIdentityMatch() {
        selectCachedChapterIdentity(
            restoredChapterId = "chapter-52",
            initialChapterId = "chapter-51",
            availableChapterIds = setOf("chapter-53"),
        ).shouldBeNull()
    }
}

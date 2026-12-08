package com.xyoye.mihon.thirdparty.transfer

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/07
 * desc  : Verifies terminal-state and progress rules for third-party transfer tasks.
 */
class ThirdPartyTransferModelsTest {
    /** The validation waiting and implementation phases are still active tasks. */
    @Test
    fun activePhasesAreNotTerminal() {
        listOf(
            ThirdPartyTransferState.QUEUED,
            ThirdPartyTransferState.PREPARING,
            ThirdPartyTransferState.TRANSFERRING,
            ThirdPartyTransferState.VERIFYING,
        ).forEach { state -> task(state).isTerminal() shouldBe false }
    }

    /** Validation completes, skips, fails, retreats and cancels can leave the active queue. */
    @Test
    fun completedPhasesAreTerminal() {
        listOf(
            ThirdPartyTransferState.COMPLETED,
            ThirdPartyTransferState.SKIPPED,
            ThirdPartyTransferState.FAILED,
            ThirdPartyTransferState.FALLBACK_TO_PLUGIN,
            ThirdPartyTransferState.CANCELLED,
        ).forEach { state -> task(state).isTerminal() shouldBe true }
    }

    /** Validating the end state that does not require further processing is no longer displayed and the failed task retains the retest entry. */
    @Test
    fun transferListHidesCompletedTasks() {
        task(ThirdPartyTransferState.COMPLETED).shouldDisplay() shouldBe false
        task(ThirdPartyTransferState.SKIPPED).shouldDisplay() shouldBe false
        task(ThirdPartyTransferState.FAILED).shouldDisplay() shouldBe true
    }

    /** Creates the minimum test task for the specified state. */
    private fun task(state: ThirdPartyTransferState): ThirdPartyTransferTask {
        return ThirdPartyTransferTask(
            direction = ThirdPartyTransferDirection.DOWNLOAD,
            mangaId = 1L,
            mangaTitle = "漫画",
            chapterId = 2L,
            chapterName = "章节",
            state = state,
        )
    }
}

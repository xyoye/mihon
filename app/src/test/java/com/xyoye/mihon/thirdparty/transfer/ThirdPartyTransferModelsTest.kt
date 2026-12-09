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
    fun hidesNonActionableTerminalTasksFromTransferList() {
        task(ThirdPartyTransferState.COMPLETED).shouldDisplay() shouldBe false
        task(ThirdPartyTransferState.SKIPPED).shouldDisplay() shouldBe false
        task(ThirdPartyTransferState.FALLBACK_TO_PLUGIN).shouldDisplay() shouldBe false
        task(ThirdPartyTransferState.CANCELLED).shouldDisplay() shouldBe false
        task(ThirdPartyTransferState.FAILED).shouldDisplay() shouldBe true
    }

    /** Verifies that legacy tasks and automatically routed tasks allow fallback to the plugin source by default. */
    @Test
    fun downloadTaskAllowsPluginFallbackByDefault() {
        task(ThirdPartyTransferState.QUEUED).fallbackToPluginOnFailure shouldBe true
    }

    /** Verifies that an explicit third-party download task persists its no-fallback policy. */
    @Test
    fun explicitThirdPartyDownloadDisablesPluginFallback() {
        task(
            state = ThirdPartyTransferState.QUEUED,
            fallbackToPluginOnFailure = false,
        ).fallbackToPluginOnFailure shouldBe false
    }

    /** Maintains uncertainty about progress when queuing and temporarily unquantifiable totals are verified. */
    @Test
    fun returnsIndeterminateProgressWhenUploadTotalIsUnknown() {
        uploadTask(ThirdPartyTransferState.QUEUED).uploadProgressFraction() shouldBe null
        uploadTask(ThirdPartyTransferState.PREPARING).uploadProgressFraction() shouldBe null
    }

    /** Verifies that preparation and transfer progress map into their respective portions of total progress. */
    @Test
    fun mapsUploadStagesToOverallProgress() {
        uploadTask(
            state = ThirdPartyTransferState.PREPARING,
            current = 5,
            total = 10,
        ).uploadProgressFraction() shouldBe 0.2f
        uploadTask(
            state = ThirdPartyTransferState.TRANSFERRING,
            current = 5,
            total = 10,
        ).uploadProgressFraction() shouldBe 0.675f
        uploadTask(ThirdPartyTransferState.VERIFYING).uploadProgressFraction() shouldBe 0.95f
        uploadTask(ThirdPartyTransferState.COMPLETED).uploadProgressFraction() shouldBe 1f
    }

    /** Creates the minimum test task for the specified state. */
    private fun task(
        state: ThirdPartyTransferState,
        fallbackToPluginOnFailure: Boolean = true,
    ): ThirdPartyTransferTask {
        return ThirdPartyTransferTask(
            direction = ThirdPartyTransferDirection.DOWNLOAD,
            mangaId = 1L,
            mangaTitle = "漫画",
            chapterId = 2L,
            chapterName = "章节",
            fallbackToPluginOnFailure = fallbackToPluginOnFailure,
            state = state,
        )
    }

    /** Creates a test task to specify the upload phase and measure progress. */
    private fun uploadTask(
        state: ThirdPartyTransferState,
        current: Long = 0,
        total: Long = 0,
    ): ThirdPartyTransferTask {
        return ThirdPartyTransferTask(
            direction = ThirdPartyTransferDirection.UPLOAD,
            mangaId = 1L,
            mangaTitle = "漫画",
            chapterId = 2L,
            chapterName = "章节",
            state = state,
            progressCurrent = current,
            progressTotal = total,
        )
    }
}

package com.xyoye.mihon.thirdparty.transfer

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Defines the direction of a third-party transfer task.
 */
@Serializable
enum class ThirdPartyTransferDirection {
    // Publish content from native sources to third-party instances.
    UPLOAD,

    // Download content from a third-party instance into the local download directory.
    DOWNLOAD,
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Persistable execution states for third-party transfer tasks.
 */
@Serializable
enum class ThirdPartyTransferState {
    QUEUED,
    PREPARING,
    TRANSFERRING,
    VERIFYING,
    COMPLETED,
    SKIPPED,
    FAILED,
    FALLBACK_TO_PLUGIN,
    CANCELLED,
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Units used to measure third-party transfer progress.
 */
@Serializable
enum class ThirdPartyTransferProgressUnit {
    NONE,
    PAGES,
    BYTES,
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/09
 * @desc Source route selected for a chapter download request.
 */
enum class ThirdPartyDownloadRoute {
    // Follow global priority across third-party sources, then fall back to the plugin source.
    AUTO,

    // Use only third-party sources and retain failures for diagnosis or retry.
    THIRD_PARTY_ONLY,

    // Bypass the third-party transfer queue and download directly from the plugin source.
    PLUGIN_ONLY,
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Persistable single-chapter third-party transfer task.
 */
@Serializable
data class ThirdPartyTransferTask(
    // Stable task ID used for notifications, cancellation, and list identity.
    val id: String = UUID.randomUUID().toString(),
    // Shared group ID for multi-target synchronization and coordinated local-download deletion.
    val groupId: String = id,
    val direction: ThirdPartyTransferDirection,
    val mangaId: Long,
    val mangaTitle: String,
    val chapterId: Long,
    val chapterName: String,
    // Fixed target instance for uploads; current attempted instance for downloads.
    val thirdPartySourceId: String? = null,
    val thirdPartySourceName: String? = null,
    // Whether an equivalent chapter on the third-party source may be overwritten.
    val overwriteExisting: Boolean = false,
    val deleteLocalAfterSuccess: Boolean = false,
    // Whether to publish the temporary CBZ as a final local download after remote synchronization succeeds.
    val migrateToLocalAfterSuccess: Boolean = false,
    // Whether a failed third-party download may automatically fall back to the plugin source.
    val fallbackToPluginOnFailure: Boolean = true,
    val state: ThirdPartyTransferState = ThirdPartyTransferState.QUEUED,
    val progressCurrent: Long = 0,
    val progressTotal: Long = 0,
    val progressUnit: ThirdPartyTransferProgressUnit = ThirdPartyTransferProgressUnit.NONE,
    val failureReason: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val completedAtMillis: Long? = null,
) {
    /**
     * Determines whether the task has left the active queue.
     *
     * @return True after completion, failure, fallback, or cancellation.
     */
    fun isTerminal(): Boolean {
        return state in setOf(
            ThirdPartyTransferState.COMPLETED,
            ThirdPartyTransferState.SKIPPED,
            ThirdPartyTransferState.FAILED,
            ThirdPartyTransferState.FALLBACK_TO_PLUGIN,
            ThirdPartyTransferState.CANCELLED,
        )
    }

    /**
     * Determines whether the task remains visible in the transfer list.
     *
     * @return True while active or failed and actionable; false after terminal handling requires no further action.
     */
    fun shouldDisplay(): Boolean {
        return state !in setOf(
            ThirdPartyTransferState.COMPLETED,
            ThirdPartyTransferState.SKIPPED,
            ThirdPartyTransferState.FALLBACK_TO_PLUGIN,
            ThirdPartyTransferState.CANCELLED,
        )
    }

    /**
     * Maps the current task phase and measured progress to overall chapter upload progress.
     *
     * @return Progress from 0 to 1 when measurable, or null when no total is available.
     */
    fun uploadProgressFraction(): Float? {
        return when (state) {
            // Queued work has not started, so avoid presenting a misleading determinate 0%.
            ThirdPartyTransferState.QUEUED -> null
            // Content preparation may be page-based and occupies the first 40% of overall progress.
            ThirdPartyTransferState.PREPARING -> measuredFraction()?.times(PREPARING_PROGRESS_WEIGHT)
            // Byte transfer maps from 40% through 95%.
            ThirdPartyTransferState.TRANSFERRING -> measuredFraction()?.let { progress ->
                PREPARING_PROGRESS_WEIGHT + progress * TRANSFERRING_PROGRESS_WEIGHT
            }
            // Remote verification is indivisible, so reserve the final 5% until completion.
            ThirdPartyTransferState.VERIFYING -> VERIFYING_PROGRESS
            // Terminal tasks contribute completion so a failed or completed target cannot block group progress aggregation.
            ThirdPartyTransferState.COMPLETED,
            ThirdPartyTransferState.SKIPPED,
            ThirdPartyTransferState.FAILED,
            ThirdPartyTransferState.FALLBACK_TO_PLUGIN,
            ThirdPartyTransferState.CANCELLED,
            -> 1f
        }
    }

    /** Returns normalized progress within the current measurement unit. */
    private fun measuredFraction(): Float? {
        if (progressTotal <= 0L) return null
        return (progressCurrent.toDouble() / progressTotal.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        private const val PREPARING_PROGRESS_WEIGHT = 0.4f
        private const val TRANSFERRING_PROGRESS_WEIGHT = 0.55f
        private const val VERIFYING_PROGRESS = 0.95f
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc The stage and progress reported to the queue by the transfer executor.
 */
data class ThirdPartyTransferProgress(
    val state: ThirdPartyTransferState,
    val current: Long = 0,
    val total: Long = 0,
    val unit: ThirdPartyTransferProgressUnit = ThirdPartyTransferProgressUnit.NONE,
)

package com.xyoye.mihon.thirdparty.transfer

import android.content.Context
import android.util.AtomicFile
import androidx.core.util.writeBytes
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Persists the third-party transfer queue atomically for recovery after process restart.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyTransferStore(
    context: Context,
    private val json: Json,
) {
    // The queue contains no credentials, only local manga and instance IDs.
    private val queueFile = AtomicFile(File(context.filesDir, QUEUE_FILE_NAME))

    /**
     * Reads the persisted queue and restores tasks interrupted in active phases to the queued state.
     *
     * @return Runnable tasks, or an empty list when the persisted file is invalid.
     */
    fun load(): List<ThirdPartyTransferTask> {
        return try {
            if (!queueFile.baseFile.exists()) return emptyList()
            val snapshot = queueFile.openRead().bufferedReader().use { json.decodeFromString<Snapshot>(it.readText()) }
            if (snapshot.schemaVersion != CURRENT_SCHEMA_VERSION) return emptyList()
            snapshot.tasks.map { task ->
                if (task.state in ACTIVE_STATES) {
                    task.copy(
                        state = ThirdPartyTransferState.QUEUED,
                        progressCurrent = 0,
                        progressTotal = 0,
                        progressUnit = ThirdPartyTransferProgressUnit.NONE,
                        failureReason = null,
                    )
                } else {
                    task
                }
            }
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        } catch (_: IOException) {
            // The system may remove the queue file between process runs; start empty and allow later tasks to recreate it.
            emptyList()
        }
    }

    /**
     * Atomically saves the complete task snapshot.
     *
     * @param tasks Current task list.
     */
    fun save(tasks: List<ThirdPartyTransferTask>) {
        queueFile.writeBytes(json.encodeToString(Snapshot(tasks = tasks)).encodeToByteArray())
    }

    /** Deletes the persisted queue. */
    fun clear() {
        queueFile.delete()
    }

    /**
     * @author xyoye1997@outlook.com
     * @time 2026/12/07
     * @desc Persisted third-party transfer queue envelope.
     */
    @Serializable
    private data class Snapshot(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val tasks: List<ThirdPartyTransferTask> = emptyList(),
    )

    companion object {
        private const val QUEUE_FILE_NAME = "xyoye_third_party_transfer_queue.json"
        private const val CURRENT_SCHEMA_VERSION = 1

        private val ACTIVE_STATES = setOf(
            ThirdPartyTransferState.PREPARING,
            ThirdPartyTransferState.TRANSFERRING,
            ThirdPartyTransferState.VERIFYING,
        )
    }
}

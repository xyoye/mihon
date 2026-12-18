package com.xyoye.mihon.thirdparty.transfer

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.map

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Projects only active third-party downloads into the upstream download queue, excluding uploads and terminal tasks.
 */
@Inject
class ThirdPartyDownloadQueueProjection(
    // Maintains the existing queue control semantic service.
    private val manager: ThirdPartyTransferManager,
) {
    // Only active downloads will be displayed.
    val tasks = manager.tasks.map { tasks ->
        tasks.filter { it.direction == ThirdPartyTransferDirection.DOWNLOAD && !it.isTerminal() }
    }

    /** Restore third-party queues. */
    fun resume() = manager.resume()

    /** Suspend third-party queues. */
    fun pause() = manager.pause()

    /** Clear third-party queues and retain all original unsemantics. */
    suspend fun clear() = manager.cancelAll()
}

package com.xyoye.mihon.thirdparty.transfer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import mihon.app.di.appGraph

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/07
 * desc  : Receives pause, resume, and cancel-all actions from third-party transfer notifications.
 */
class ThirdPartyTransferActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.appGraph.thirdPartyTransferManager
        when (intent.action) {
            ACTION_PAUSE -> manager.pause()
            ACTION_RESUME -> manager.resume()
            ACTION_CANCEL_ALL -> {
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        manager.cancelAll()
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_PAUSE = "com.xyoye.mihon.thirdparty.transfer.PAUSE"
        const val ACTION_RESUME = "com.xyoye.mihon.thirdparty.transfer.RESUME"
        const val ACTION_CANCEL_ALL = "com.xyoye.mihon.thirdparty.transfer.CANCEL_ALL"
    }
}

package com.xyoye.mihon.thirdparty.transfer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.notificationBuilder
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import mihon.app.di.AppGraph
import mihon.core.metro.metroGraph
import tachiyomi.i18n.R
import kotlin.time.Duration.Companion.milliseconds

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/07
 * desc  : Hosts the third-party transfer queue in a foreground worker so tasks continue after leaving the screen.
 */
class ThirdPartyTransferWorker(
    context: Context,
    workerParameters: WorkerParameters,
) : CoroutineWorker(context, workerParameters) {
    private val graph: AppGraph = context.metroGraph()

    @Inject lateinit var transferManager: ThirdPartyTransferManager

    init {
        graph.inject(this)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = createForegroundInfo()

    /** Build front-office notifications to update progress based on the current task. */
    private fun createForegroundInfo(task: ThirdPartyTransferTask? = null): ForegroundInfo {
        val progress = task?.takeIf { it.progressTotal > 0L }?.let {
            (it.progressCurrent * 100 / it.progressTotal).coerceIn(0, 100).toInt()
        }
        val notification = applicationContext.notificationBuilder(Notifications.CHANNEL_THIRD_PARTY_TRANSFER) {
            setContentTitle(applicationContext.getString(R.string.xyoye_third_party_transfer))
            setContentText(
                when {
                    task == null -> applicationContext.getString(R.string.xyoye_third_party_transfer_running)
                    progress != null -> "${task.chapterName} · $progress%"
                    else -> task.chapterName
                },
            )
            if (task != null) setProgress(100, progress ?: 0, progress == null)
            setSmallIcon(android.R.drawable.stat_sys_upload)
            setOngoing(true)
            addAction(
                NotificationCompat.Action(
                    android.R.drawable.ic_media_pause,
                    applicationContext.getString(R.string.action_pause),
                    actionPendingIntent(ThirdPartyTransferActionReceiver.ACTION_PAUSE, 1),
                ),
            )
            addAction(
                NotificationCompat.Action(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    applicationContext.getString(R.string.action_cancel_all),
                    actionPendingIntent(ThirdPartyTransferActionReceiver.ACTION_CANCEL_ALL, 2),
                ),
            )
        }.build()
        return ForegroundInfo(
            Notifications.ID_THIRD_PARTY_TRANSFER,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
    }

    @OptIn(FlowPreview::class)
    override suspend fun doWork(): Result = coroutineScope {
        setForeground(createForegroundInfo())
        // Limits the frequency of updates to avoid HF bytes of large file transfers continuously disrupting the system notification service.
        val notificationJob = launch {
            transferManager.tasks
                .map { tasks -> tasks.firstOrNull { !it.isTerminal() } }
                .sample(500.milliseconds)
                .collect { task -> setForeground(createForegroundInfo(task)) }
        }
        try {
            transferManager.runUntilIdle()
            Result.success()
        } finally {
            notificationJob.cancelAndJoin()
        }
    }

    /** Creates a variable notification operation */
    private fun actionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(applicationContext, ThirdPartyTransferActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "XyoyeThirdPartyTransfer"

        /** Starts the unique transmission of Worker. */
        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<ThirdPartyTransferWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

        /** Suspend Transfer Worker. */
        fun stop(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}

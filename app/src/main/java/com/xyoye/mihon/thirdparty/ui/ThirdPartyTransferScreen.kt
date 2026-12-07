package com.xyoye.mihon.thirdparty.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferDirection
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferManager
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferState
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferTask
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/07
 * desc  : Shows and controls independent third-party upload and download queues.
 */
data object ThirdPartyTransferScreen : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val viewModel = metroViewModel<ThirdPartyTransferViewModel>()
        val tasks by viewModel.tasks.collectAsStateWithLifecycle()
        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.xyoye_third_party_transfer),
                    navigateUp = navigator::pop,
                )
            },
        ) { contentPadding ->
            if (tasks.isEmpty()) {
                EmptyScreen(
                    stringRes = MR.strings.xyoye_no_third_party_transfers,
                    modifier = Modifier.padding(contentPadding),
                )
                return@Scaffold
            }
            LazyColumn(contentPadding = contentPadding) {
                items(tasks, key = ThirdPartyTransferTask::id) { task ->
                    ThirdPartyTransferItem(
                        task = task,
                        onCancel = { viewModel.cancel(task.id) },
                        onRetry = { viewModel.retry(task.id) },
                    )
                }
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    ) {
                        TextButton(onClick = viewModel::resume) {
                            Text(stringResource(MR.strings.action_resume))
                        }
                        TextButton(onClick = viewModel::pause) {
                            Text(stringResource(MR.strings.action_pause))
                        }
                        TextButton(onClick = viewModel::clearFinished) {
                            Text(stringResource(MR.strings.xyoye_clear_finished_transfers))
                        }
                    }
                }
            }
        }
    }
}

/** Displays manga, chapters, status and progress of individual transfers. */
@Composable
private fun ThirdPartyTransferItem(
    task: ThirdPartyTransferTask,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(task.chapterName) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val direction = if (task.direction == ThirdPartyTransferDirection.UPLOAD) {
                    stringResource(MR.strings.xyoye_transfer_upload)
                } else {
                    stringResource(MR.strings.xyoye_transfer_download)
                }
                Text("$direction · ${task.thirdPartySourceName ?: stringResource(MR.strings.xyoye_waiting_source)}")
                Text(transferStateText(task.state))
                if (task.progressTotal > 0L) {
                    LinearProgressIndicator(
                        progress = { task.progressCurrent.toFloat() / task.progressTotal.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        trailingContent = {
            if (task.state in RETRYABLE_STATES) {
                TextButton(onClick = onRetry) { Text(stringResource(MR.strings.action_retry)) }
            } else if (!task.isTerminal()) {
                TextButton(onClick = onCancel) { Text(stringResource(MR.strings.action_cancel)) }
            }
        },
    )
}

/** Converts the internal state to a user file. */
@Composable
private fun transferStateText(state: ThirdPartyTransferState): String {
    val resource = when (state) {
        ThirdPartyTransferState.QUEUED -> MR.strings.xyoye_transfer_queued
        ThirdPartyTransferState.PREPARING -> MR.strings.xyoye_transfer_preparing
        ThirdPartyTransferState.TRANSFERRING -> MR.strings.xyoye_transfer_running_state
        ThirdPartyTransferState.VERIFYING -> MR.strings.xyoye_transfer_verifying
        ThirdPartyTransferState.COMPLETED -> MR.strings.xyoye_transfer_completed
        ThirdPartyTransferState.SKIPPED -> MR.strings.xyoye_transfer_skipped
        ThirdPartyTransferState.FAILED -> MR.strings.xyoye_transfer_failed
        ThirdPartyTransferState.FALLBACK_TO_PLUGIN -> MR.strings.xyoye_transfer_fallback
        ThirdPartyTransferState.CANCELLED -> MR.strings.xyoye_transfer_cancelled
    }
    return stringResource(resource)
}

private val RETRYABLE_STATES = setOf(
    ThirdPartyTransferState.FAILED,
    ThirdPartyTransferState.FALLBACK_TO_PLUGIN,
    ThirdPartyTransferState.CANCELLED,
)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/07
 * desc  : Provides persistent queue state and actions for the third-party transfer screen.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class ThirdPartyTransferViewModel(
    private val manager: ThirdPartyTransferManager,
) : ViewModel() {
    val tasks = manager.tasks

    /** Restore Queue. */
    fun resume() = manager.resume()

    /** Pause Queue. */
    fun pause() = manager.pause()

    /** Cancels the assignment. */
    fun cancel(taskId: String) {
        viewModelScope.launch { manager.cancel(taskId) }
    }

    /** Try again to specify a task. */
    fun retry(taskId: String) {
        viewModelScope.launch { manager.retry(taskId) }
    }

    /** Cleans up completed tasks. */
    fun clearFinished() {
        viewModelScope.launch { manager.clearFinished() }
    }
}

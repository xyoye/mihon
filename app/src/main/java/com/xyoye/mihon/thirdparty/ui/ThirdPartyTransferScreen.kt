package com.xyoye.mihon.thirdparty.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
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
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.MoreVert
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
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
        val displayedTasks = remember(tasks) { tasks.filter(ThirdPartyTransferTask::shouldDisplay) }
        val sections = remember(displayedTasks) {
            displayedTasks.groupBy { task -> TransferSection(task.direction, task.thirdPartySourceName) }
        }
        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.xyoye_third_party_transfer),
                    navigateUp = navigator::pop,
                    actions = {
                        if (displayedTasks.isNotEmpty()) {
                            AppBarActions(
                                listOf(
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.action_resume),
                                        onClick = viewModel::resume,
                                    ),
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.action_pause),
                                        onClick = viewModel::pause,
                                    ),
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.action_cancel_all),
                                        onClick = viewModel::cancelAll,
                                    ),
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.xyoye_clear_finished_transfers),
                                        onClick = viewModel::clearFinished,
                                    ),
                                ),
                            )
                        }
                    },
                )
            },
        ) { contentPadding ->
            if (displayedTasks.isEmpty()) {
                EmptyScreen(
                    stringRes = MR.strings.xyoye_no_third_party_transfers,
                    modifier = Modifier.padding(contentPadding),
                )
                return@Scaffold
            }
            LazyColumn(contentPadding = contentPadding) {
                sections.forEach { (section, sectionTasks) ->
                    item(key = "section-${section.direction}-${section.sourceName}") {
                        val direction = transferDirectionText(section.direction)
                        val sourceName = section.sourceName ?: stringResource(MR.strings.xyoye_waiting_source)
                        ListGroupHeader(text = "$direction · $sourceName (${sectionTasks.size})")
                    }
                    items(sectionTasks, key = ThirdPartyTransferTask::id) { task ->
                        ThirdPartyTransferItem(
                            task = task,
                            onCancel = { viewModel.cancel(task.id) },
                            onRetry = { viewModel.retry(task.id) },
                        )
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
    val rawFraction = if (task.progressTotal > 0L) {
        task.progressCurrent.toFloat() / task.progressTotal.toFloat()
    } else {
        0f
    }
    val fraction = if (task.direction == ThirdPartyTransferDirection.UPLOAD) {
        task.uploadProgressFraction() ?: rawFraction
    } else {
        rawFraction
    }
    val hasDeterminateProgress = task.progressTotal > 0L && task.state != ThirdPartyTransferState.VERIFYING
    val animatedProgress by animateFloatAsState(fraction, label = "third-party-transfer-progress")
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        start = MaterialTheme.padding.medium,
                        top = MaterialTheme.padding.small,
                        bottom = MaterialTheme.padding.small,
                    ),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                    Text(
                        text = task.mangaTitle,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (hasDeterminateProgress) {
                        Text(
                            text = "${(fraction * 100).toInt().coerceIn(0, 100)}%",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Text(
                    text = task.chapterName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = transferStateText(task.state),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (hasDeterminateProgress) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MaterialTheme.padding.extraSmall),
                    )
                } else {
                    // Use uncertain progress when there is no reliable total in the queue, preparation or validation phase to avoid displaying misleading 0%.
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MaterialTheme.padding.extraSmall),
                    )
                }
            }
            ThirdPartyTransferItemMenu(
                canCancel = !task.isTerminal() || task.state == ThirdPartyTransferState.FAILED,
                canRetry = task.state in RETRYABLE_STATES,
                onCancel = onCancel,
                onRetry = onRetry,
            )
        }
    }
}

/**
 * Displays cancelled or retested operations available for transmissions.
 *
 * @param canCancel Whether to show cancellation.
 * @param canRetry Whether to show retesting.
 * @param onCancel Cancel taskback.
 * @param onRetry Retry Task Back.
 */
@Composable
private fun ThirdPartyTransferItemMenu(
    canCancel: Boolean,
    canRetry: Boolean,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    if (!canCancel && !canRetry) return
    var expanded by remember { mutableStateOf(false) }
    val closeMenu = { expanded = false }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = MaterialSymbols.Rounded.MoreVert,
                contentDescription = stringResource(MR.strings.action_menu),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = closeMenu) {
            if (canRetry) {
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_retry)) },
                    onClick = {
                        closeMenu()
                        onRetry()
                    },
                )
            }
            if (canCancel) {
                DropdownMenuItem(
                    text = { Text(stringResource(MR.strings.action_cancel)) },
                    onClick = {
                        closeMenu()
                        onCancel()
                    },
                )
            }
        }
    }
}

/** Returns to localized text cases in the transmission direction. */
@Composable
private fun transferDirectionText(direction: ThirdPartyTransferDirection): String {
    return if (direction == ThirdPartyTransferDirection.UPLOAD) {
        stringResource(MR.strings.xyoye_transfer_upload)
    } else {
        stringResource(MR.strings.xyoye_transfer_download)
    }
}

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/08
 * desc  : Stable key for grouping third-party transfer rows by direction and source.
 */
private data class TransferSection(
    // Transfer Data Direction.
    val direction: ThirdPartyTransferDirection,
    // Third Party instance Name, may be empty before downloading a match.
    val sourceName: String?,
)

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

    /** Cancel all open tasks. */
    fun cancelAll() {
        viewModelScope.launch { manager.cancelAll() }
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

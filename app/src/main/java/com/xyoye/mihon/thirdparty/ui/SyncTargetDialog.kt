package com.xyoye.mihon.thirdparty.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Check
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Displays chapter synchronisation target confirmation window.
 *
 * @param instances A third-party instance can be used.
 * @param chapterIds The currently selected chapter ID.
 * @param downloadedChapterIds Local chapter ID downloaded.
 * @param matchedChapterIdsBySourceId Chapter IDs that match the instances.
 * @param onDismissRequest Close pop-up callback.
 * @param onConfirm Synchronization-option confirmation callback.
 */
@Composable
fun SyncTargetDialog(
    instances: List<ThirdPartySourceConfig>,
    chapterIds: Set<Long>,
    downloadedChapterIds: Set<Long>,
    matchedChapterIdsBySourceId: Map<String, Set<Long>>,
    onDismissRequest: () -> Unit,
    onConfirm: (SyncTargetSelection) -> Unit,
) {
    var overwriteExisting by remember { mutableStateOf(false) }
    var selectedIds by remember(instances, chapterIds, matchedChapterIdsBySourceId) {
        mutableStateOf(defaultSyncTargetIds(instances, chapterIds, matchedChapterIdsBySourceId))
    }
    val canDeleteLocal = downloadedChapterIds.isNotEmpty()
    val canMigrateToLocal = chapterIds.any { it !in downloadedChapterIds }
    var deleteLocal by remember { mutableStateOf(false) }
    var migrateToLocal by remember { mutableStateOf(false) }
    val pendingCount = selectedIds.sumOf { sourceId ->
        pendingChapterCount(chapterIds, matchedChapterIdsBySourceId[sourceId].orEmpty(), overwriteExisting)
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.xyoye_sync_to_third_party)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                Text(
                    text = stringResource(MR.strings.xyoye_select_sync_targets),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
                instances.forEach { instance ->
                    val matchedChapterIds = matchedChapterIdsBySourceId[instance.id].orEmpty()
                    val instancePendingCount = pendingChapterCount(
                        chapterIds,
                        matchedChapterIds,
                        overwriteExisting,
                    )
                    val instanceExistingCount = chapterIds.count { it in matchedChapterIds }
                    val instanceEnabled = instancePendingCount > 0
                    SyncTargetRow(
                        name = instance.name,
                        pendingCount = instancePendingCount,
                        existingCount = instanceExistingCount.takeUnless { overwriteExisting },
                        checked = instance.id in selectedIds,
                        enabled = instanceEnabled,
                        onCheckedChange = { checked ->
                            selectedIds = if (checked) {
                                selectedIds + instance.id
                            } else {
                                selectedIds - instance.id
                            }
                        },
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = MaterialTheme.padding.extraSmall))
                Text(
                    text = stringResource(MR.strings.xyoye_sync_options),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                ) {
                    SyncOptionChip(
                        label = stringResource(MR.strings.xyoye_overwrite_remote_chapters),
                        selected = overwriteExisting,
                        enabled = true,
                        onClick = {
                            val checked = !overwriteExisting
                            overwriteExisting = checked
                            if (checked && selectedIds.isEmpty()) {
                                // Restores a default target that can be submitted after the overlay is turned on.
                                instances.firstOrNull()?.let { selectedIds = setOf(it.id) }
                            } else if (!checked) {
                                // Removes an object without synchronizing the chapter after closing the overwrite.
                                selectedIds = selectedIds.filterTo(HashSet()) { sourceId ->
                                    pendingChapterCount(
                                        chapterIds,
                                        matchedChapterIdsBySourceId[sourceId].orEmpty(),
                                        false,
                                    ) > 0
                                }
                            }
                        },
                    )
                }
                Text(
                    text = stringResource(MR.strings.xyoye_local_handling_after_sync),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                ) {
                    SyncOptionChip(
                        label = stringResource(MR.strings.xyoye_local_handling_none),
                        selected = !deleteLocal && !migrateToLocal,
                        enabled = selectedIds.isNotEmpty() && pendingCount > 0,
                        onClick = {
                            deleteLocal = false
                            migrateToLocal = false
                        },
                    )
                    SyncOptionChip(
                        label = stringResource(MR.strings.xyoye_local_handling_delete),
                        selected = deleteLocal,
                        enabled = canDeleteLocal && selectedIds.isNotEmpty() && pendingCount > 0,
                        onClick = {
                            deleteLocal = true
                            migrateToLocal = false
                        },
                    )
                    SyncOptionChip(
                        label = stringResource(MR.strings.xyoye_local_handling_keep),
                        selected = migrateToLocal,
                        enabled = canMigrateToLocal && selectedIds.isNotEmpty() && pendingCount > 0,
                        onClick = {
                            deleteLocal = false
                            migrateToLocal = true
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedIds.isNotEmpty() && pendingCount > 0,
                onClick = {
                    onConfirm(
                        SyncTargetSelection(
                            sourceIds = selectedIds,
                            overwriteExisting = overwriteExisting,
                            deleteLocalAfterSuccess = deleteLocal,
                            migrateToLocalAfterSuccess = migrateToLocal,
                        ),
                    )
                },
            ) {
                Text(stringResource(MR.strings.xyoye_action_sync))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
    )
}

/**
 * Displays an optional synchronisation target using the M3 line list size.
 *
 * @param name Third Party Source Name.
 * @param pendingCount Number of chapters to be synchronized.
 * @param existingCount The number of chapters has been synchronized and does not appear when covering remote chapters.
 * @param checked Whether or not to select.
 * @param enabled Whether selection is allowed.
 * @param onCheckedChange Selected Status Change Resumes.
 */
@Composable
private fun SyncTargetRow(
    name: String,
    pendingCount: Int,
    existingCount: Int?,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val contentColor = MaterialTheme.colorScheme.onSurface.copy(
        alpha = if (enabled) 1f else DISABLED_ALPHA,
    )
    Row(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                color = contentColor,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = existingCount?.let {
                    stringResource(
                        MR.strings.xyoye_sync_target_chapter_status,
                        pendingCount,
                        it,
                    )
                } ?: stringResource(
                    MR.strings.xyoye_sync_target_pending_chapter_status,
                    pendingCount,
                ),
                color = contentColor,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * Displays a multi-option sync options tab.
 *
 * @param label Options.
 * @param selected Whether or not to select.
 * @param enabled Whether changes are allowed.
 * @param onClick Click back.
 */
@Composable
private fun SyncOptionChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = {
            if (selected) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Check,
                    contentDescription = null,
                )
            }
        },
    )
}

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/08
 * desc  : Target source and content processing options after synchronizing window confirmation
 */
data class SyncTargetSelection(
    // The third-party instance identifier selected by the user.
    val sourceIds: Set<String>,
    // Whether to overwrite remote chapters.
    val overwriteExisting: Boolean,
    // Whether to delete the original local download after synchronisation has been successful.
    val deleteLocalAfterSuccess: Boolean,
    // Whether to migrate to a local download directory of CBZs that do not download chapters.
    val migrateToLocalAfterSuccess: Boolean,
)

/**
 * Calculates the number of chapters that a target instance actually needs to transmit.
 *
 * @param chapterIds The currently selected chapter ID.
 * @param matchedChapterIds This instance matches the chapter ID.
 * @param overwriteExisting Whether to overwrite a matching chapter.
 * @return Number of synchronization tasks that must be created.
 */
internal fun pendingChapterCount(
    chapterIds: Set<Long>,
    matchedChapterIds: Set<Long>,
    overwriteExisting: Boolean,
): Int {
    return if (overwriteExisting) chapterIds.size else (chapterIds - matchedChapterIds).size
}

/**
 * The default target for the window is generated according to the number to be synchronized in the first instance.
 *
 * @param instances Enabled third-party instances.
 * @param chapterIds The currently selected chapter ID.
 * @param matchedChapterIdsBySourceId Chapter IDs that match the instances.
 * @return The first instance is yet to be returned to its ID while synchronizing the chapter, otherwise the empty set is returned.
 */
internal fun defaultSyncTargetIds(
    instances: List<ThirdPartySourceConfig>,
    chapterIds: Set<Long>,
    matchedChapterIdsBySourceId: Map<String, Set<Long>>,
): Set<String> {
    val first = instances.firstOrNull() ?: return emptySet()
    val pendingCount = pendingChapterCount(chapterIds, matchedChapterIdsBySourceId[first.id].orEmpty(), false)
    return if (pendingCount > 0) setOf(first.id) else emptySet()
}

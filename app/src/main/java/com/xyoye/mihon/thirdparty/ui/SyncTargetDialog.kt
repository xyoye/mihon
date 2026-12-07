package com.xyoye.mihon.thirdparty.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Displays chapter synchronisation target confirmation window.
 *
 * @param instances A third-party instance can be used.
 * @param instances Enabled third-party instances.
 * @param selected Whether or not to select.
 * @param onDismissRequest Close pop-up callback.
 * @param onConfirm Synchronization-option confirmation callback.
 */
@Composable
fun SyncTargetDialog(
    instances: List<ThirdPartySourceConfig>,
    initialTargetIds: Set<String>,
    initialDeleteLocal: Boolean,
    onDismissRequest: () -> Unit,
    onConfirm: (Set<String>, Boolean) -> Unit,
) {
    var selectedIds by remember(instances, initialTargetIds) {
        mutableStateOf(initialTargetIds.intersect(instances.mapTo(HashSet()) { it.id }))
    }
    var deleteLocal by remember(initialDeleteLocal) { mutableStateOf(initialDeleteLocal) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.xyoye_sync_to_third_party)) },
        text = {
            Column {
                Text(stringResource(MR.strings.xyoye_select_sync_targets))
                instances.forEach { instance ->
                    LabeledCheckbox(
                        label = instance.name,
                        checked = instance.id in selectedIds,
                        onCheckedChange = { checked ->
                            selectedIds = if (checked) selectedIds + instance.id else selectedIds - instance.id
                        },
                    )
                }
                LabeledCheckbox(
                    label = stringResource(MR.strings.xyoye_delete_local_after_sync),
                    checked = deleteLocal,
                    onCheckedChange = { deleteLocal = it },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedIds.isNotEmpty(),
                onClick = { onConfirm(selectedIds, deleteLocal) },
            ) {
                Text(stringResource(MR.strings.action_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
    )
}

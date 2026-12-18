package com.xyoye.mihon.thirdparty.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xyoye.mihon.thirdparty.transfer.ThirdPartyTransferTask
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Cloud
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Draws third-party tasks inside the upstream download queue while preserving its row height and information hierarchy.
 *
 * @param thirdPartyDownloads Download Tasks for Current Activity.
 */
@Composable
fun ThirdPartyDownloadQueueSection(thirdPartyDownloads: List<ThirdPartyTransferTask>) {
    if (thirdPartyDownloads.isNotEmpty()) {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
            items(thirdPartyDownloads, key = ThirdPartyTransferTask::id) { task ->
                ListItem(
                    leadingContent = {
                        Icon(MaterialSymbols.Rounded.Cloud, contentDescription = null)
                    },
                    headlineContent = { Text(task.chapterName) },
                    supportingContent = {
                        Text(
                            "${stringResource(
                                MR.strings.xyoye_third_party_label,
                            )} · ${task.thirdPartySourceName ?: stringResource(
                                MR.strings.xyoye_waiting_source,
                            )}",
                        )
                    },
                    trailingContent = {
                        if (task.progressTotal > 0L) {
                            LinearProgressIndicator(
                                progress = {
                                    task.progressCurrent.toFloat() / task.progressTotal.toFloat()
                                },
                                modifier = Modifier.fillMaxWidth(0.22f),
                            )
                        }
                    },
                )
            }
        }
    }
}

package com.xyoye.mihon.thirdparty.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xyoye.mihon.thirdparty.model.ChapterSourceDiagnostic
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Shows the complete source chain for one chapter and provides a temporary debug open action.
 */
@Composable
fun ChapterSourceDiagnosticDialog(
    diagnostics: List<ChapterSourceDiagnostic>?,
    onDismissRequest: () -> Unit,
    onOpenOnce: (ChapterSourceDiagnostic) -> Unit,
    onSync: (ChapterSourceDiagnostic) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.xyoye_chapter_source_diagnostic)) },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(MR.strings.action_close))
            }
        },
        text = {
            if (diagnostics == null) {
                Text(stringResource(MR.strings.loading))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(diagnostics, key = { "${it.sourceKind}:${it.sourceId.orEmpty()}" }) { item ->
                        DiagnosticItem(
                            item = item,
                            onOpenOnce = { onOpenOnce(item) },
                            onSync = { onSync(item) },
                        )
                    }
                }
            }
        },
    )
}

/** Draws individual source diagnostics. */
@Composable
private fun DiagnosticItem(item: ChapterSourceDiagnostic, onOpenOnce: () -> Unit, onSync: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = item.sourceName, style = MaterialTheme.typography.titleSmall)
            Text(
                text = diagnosticSummary(item),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.available && item.sourceKind != ContentSourceKind.CACHE) {
            TextButton(onClick = onOpenOnce) {
                Text(stringResource(MR.strings.xyoye_open_once))
            }
        } else if (!item.available && item.sourceKind == ContentSourceKind.THIRD_PARTY &&
            item.failureReason?.name == "NOT_FOUND"
        ) {
            TextButton(onClick = onSync) {
                Text(stringResource(MR.strings.xyoye_sync_to_source))
            }
        }
    }
}

/** Generate diagnostic summaries that do not contain sensitive connection information. */
@Composable
private fun diagnosticSummary(item: ChapterSourceDiagnostic): String {
    if (!item.available) {
        val reason = item.failureReason?.name ?: item.detail.orEmpty()
        return stringResource(MR.strings.xyoye_source_unavailable_detail, reason)
    }
    val format = item.format?.name
    val size = item.size?.let(::formatBytes)
    return listOfNotNull(
        stringResource(MR.strings.xyoye_source_available),
        format,
        size,
        item.detail,
    ).joinToString(" · ")
}

/** Formats bytes into short text suitable for diagnostic presentation. */
private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L * 1024L -> "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}

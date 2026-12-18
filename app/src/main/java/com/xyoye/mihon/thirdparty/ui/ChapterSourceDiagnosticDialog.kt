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
import com.xyoye.mihon.thirdparty.model.SourceFailureReason
import com.xyoye.mihon.thirdparty.model.ThirdPartyContentFormat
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
                        )
                    }
                }
            }
        },
    )
}

/** Draws individual source diagnostics. */
@Composable
private fun DiagnosticItem(item: ChapterSourceDiagnostic, onOpenOnce: () -> Unit) {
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
                Text(stringResource(MR.strings.xyoye_open))
            }
        }
    }
}

/** Generate diagnostic summaries that do not contain sensitive connection information. */
@Composable
private fun diagnosticSummary(item: ChapterSourceDiagnostic): String {
    if (!item.available) {
        val reason = item.failureReason?.let { failureReasonText(it) }
            ?: item.detail?.let { diagnosticDetailText(it) }.orEmpty()
        return stringResource(MR.strings.xyoye_source_unavailable_detail, reason)
    }
    item.matchedResourceName?.let { resourceName ->
        val size = item.size?.let(::formatBytes)
        return size?.let { "$resourceName ($it)" } ?: resourceName
    }
    val format = item.format?.let { contentFormatText(it) }
    val size = item.size?.let(::formatBytes)
    return listOfNotNull(
        stringResource(MR.strings.xyoye_source_available),
        format,
        size,
        item.detail,
    ).joinToString(" · ")
}

/** Converts the source failure list to a localized case that the user can understand. */
@Composable
private fun failureReasonText(reason: SourceFailureReason): String {
    return stringResource(
        when (reason) {
            SourceFailureReason.NOT_FOUND -> MR.strings.xyoye_source_failure_not_found
            SourceFailureReason.AUTHENTICATION_FAILED -> MR.strings.xyoye_source_failure_authentication
            SourceFailureReason.TIMEOUT -> MR.strings.xyoye_source_failure_timeout
            SourceFailureReason.RANGE_UNSUPPORTED -> MR.strings.xyoye_source_failure_range_unsupported
            SourceFailureReason.CORRUPTED_CONTENT -> MR.strings.xyoye_source_failure_corrupted
            SourceFailureReason.PROTOCOL_UNSUPPORTED -> MR.strings.xyoye_source_failure_protocol
            SourceFailureReason.NETWORK_ERROR -> MR.strings.xyoye_source_failure_network
            SourceFailureReason.SERVER_ERROR -> MR.strings.xyoye_source_failure_server
        },
    )
}

/** Converts remote content formats to localized scripts. */
@Composable
private fun contentFormatText(format: ThirdPartyContentFormat): String {
    return stringResource(
        when (format) {
            ThirdPartyContentFormat.CBZ -> MR.strings.xyoye_source_format_cbz
            ThirdPartyContentFormat.IMAGE_DIRECTORY -> MR.strings.xyoye_source_format_image_directory
        },
    )
}

/** Convert internal diagnostic details to localized cases with unknown values to retain original diagnostic information. */
@Composable
private fun diagnosticDetailText(detail: String): String {
    return when (detail) {
        "disabled" -> stringResource(MR.strings.xyoye_source_detail_disabled)
        else -> detail
    }
}

/** Formats bytes into short text suitable for diagnostic presentation. */
private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L * 1024L -> "%.1f G".format(bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> "%.1f M".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.1f K".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}

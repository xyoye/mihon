package com.xyoye.mihon.cache.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.xyoye.mihon.cache.ReaderCacheSourceIdentity
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Display the source checkbox list for the current manga, with the currently browsed source selected by default.
 *
 * @param sources Readable cached sources for the current manga.
 * @param initialSource The identity of the currently browsed source.
 * @param onDismiss Cancel deletion and close the pop-up window.
 * @param onConfirm Submit the stable identity of the selected source.
 */
@Composable
internal fun ReaderCacheDeleteSourcesDialog(
    sources: List<CachedSourceTab>,
    initialSource: ReaderCacheSourceIdentity?,
    onDismiss: () -> Unit,
    onConfirm: (Set<ReaderCacheSourceIdentity>) -> Unit,
) {
    var selected by remember { mutableStateOf(setOfNotNull(initialSource)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.xyoye_reader_cache_delete_sources)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(MR.strings.xyoye_reader_cache_delete_sources_message))
                sources.forEach { source ->
                    val identity = ReaderCacheSourceIdentity(source.variantKind, source.sourceKey)
                    LabeledCheckbox(
                        label = cacheSourceDisplayName(
                            source.variantKind,
                            source.sourceKey,
                            source.sourceLabel,
                            disambiguate = shouldDisambiguateSource(sources, source.sourceLabel),
                        ),
                        checked = identity in selected,
                        onCheckedChange = { checked ->
                            selected = if (checked) {
                                // Select the identity instead of the display name to allow sources with the same name to be selected independently.
                                selected + identity
                            } else {
                                // Empty selection is allowed after cancellation, but submitting an empty deletion is not allowed.
                                selected - identity
                            }
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = selected.isNotEmpty(), onClick = { onConfirm(selected) }) {
                Text(stringResource(MR.strings.xyoye_reader_cache_confirm_delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

/**
 * Briefly display the deletion feedback for this page; leaving the page will cancel the prompt to avoid mistakenly thinking that a new deletion has occurred upon returning.
 *
 * @param message Includes a localized prompt for the amount of space freed up this time.
 */
internal suspend fun SnackbarHostState.showCacheDeletion(message: String) {
    currentSnackbarData?.dismiss()
    withTimeoutOrNull(1500L) { showSnackbar(message, duration = SnackbarDuration.Indefinite) }
}

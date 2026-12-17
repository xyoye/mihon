package com.xyoye.mihon.thirdparty.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AppBar
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Error
import mihon.icons.materialsymbols.roundedfilled.CheckCircle
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.BaseSliderItem
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Draws a new page or edits a WebDAV instance.
 *
 * @param isEditing Are existing sources being edited?
 * @param name Source Name.
 * @param onNameChange Source-name change callback.
 * @param baseUrl WebDAV Root Address.
 * @param onBaseUrlChange Root-URL change callback.
 * @param username Username.
 * @param onUsernameChange Reports username changes.
 * @param password Password input status.
 * @param timeout Timeout second input.
 * @param onTimeoutChange Reports changes to the timeout in seconds.
 * @param enabled Whether to enable the source.
 * @param onEnabledChange Enabled-state change callback.
 * @param downloadEnabled Is it allowed as a download source?
 * @param onDownloadEnabledChange Download source status changeback.
 * @param readerPrefetchPages Remote reading of pre-pages; 0 indicates the application of default values.
 * @param onReaderPrefetchPagesChange Remote reader prefetch-count change callback.
 * @param showPasswordOnEdit Whether to display the original password when editing.
 * @param showPasswordOnEditEnabled Whether to allow the original password to be displayed when opening the edit.
 * @param onShowPasswordOnEditChange Password-display preference change callback.
 * @param connectionTestMessage Link to Test Results Text.
 * @param connectionTestSucceeded Success in connection testing.
 * @param connectionTestRunning Are you testing connections?
 * @param onNavigateUp Returns the source list back.
 * @param onSave Saves the current configuration.
 * @param onTest Test connection callback.
 */
@Composable
internal fun SourceEditorScreen(
    isEditing: Boolean,
    name: String,
    onNameChange: (String) -> Unit,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: TextFieldState,
    timeout: String,
    onTimeoutChange: (String) -> Unit,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    downloadEnabled: Boolean,
    onDownloadEnabledChange: (Boolean) -> Unit,
    readerPrefetchPages: Int,
    onReaderPrefetchPagesChange: (Int) -> Unit,
    showPasswordOnEdit: Boolean,
    showPasswordOnEditEnabled: Boolean,
    onShowPasswordOnEditChange: (Boolean) -> Unit,
    connectionTestMessage: String?,
    connectionTestSucceeded: Boolean?,
    connectionTestRunning: Boolean,
    onNavigateUp: () -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
) {
    val errors = remember(name, baseUrl, username, timeout) { validateSourceEditor(name, baseUrl, username, timeout) }
    var validationRequested by remember { mutableStateOf(false) }
    val nameFocus = remember { FocusRequester() }
    val urlFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val timeoutFocus = remember { FocusRequester() }
    val fieldModifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium)

    /**
     * Save or test only after verification has been passed, otherwise the field error is displayed and the first problem is located.
     *
     * @param action Validate the operation performed after validation.
     */
    fun submit(action: () -> Unit) {
        validationRequested = true
        when {
            // Placing errors in page reading order to avoid buttons not responding or simply giving generalized hints.
            errors.name != null -> nameFocus.requestFocus()
            errors.baseUrl != null -> urlFocus.requestFocus()
            errors.username != null -> usernameFocus.requestFocus()
            errors.timeout != null -> timeoutFocus.requestFocus()
            else -> action()
        }
    }

    Scaffold(
        topBar = {
            AppBar(
                title = stringResource(
                    if (isEditing) MR.strings.xyoye_edit_webdav_source else MR.strings.xyoye_add_webdav_source,
                ),
                navigateUp = onNavigateUp,
                actions = {
                    TextButton(onClick = { submit(onSave) }, enabled = !connectionTestRunning) {
                        Text(stringResource(MR.strings.action_save))
                    }
                },
            )
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier.padding(contentPadding).imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            SourceEditorSwitchRow(
                title = stringResource(MR.strings.xyoye_enable_source),
                checked = enabled,
                onCheckedChange = onEnabledChange,
            )
            EditorSectionTitle(stringResource(MR.strings.xyoye_connection_settings))
            SourceEditorTextField(
                value = name,
                onValueChange = onNameChange,
                label = stringResource(MR.strings.xyoye_source_name),
                error = errors.name,
                validate = validationRequested,
                focusRequester = nameFocus,
                modifier = fieldModifier,
            )
            SourceEditorTextField(
                value = baseUrl,
                onValueChange = onBaseUrlChange,
                label = stringResource(MR.strings.xyoye_webdav_url),
                error = errors.baseUrl,
                validate = validationRequested,
                focusRequester = urlFocus,
                modifier = fieldModifier,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            )

            EditorSectionTitle(stringResource(MR.strings.xyoye_authentication))
            SourceEditorTextField(
                value = username,
                onValueChange = onUsernameChange,
                label = stringResource(MR.strings.xyoye_username),
                error = errors.username,
                validate = validationRequested,
                focusRequester = usernameFocus,
                modifier = fieldModifier,
            )
            var hidePassword by remember { mutableStateOf(true) }
            OutlinedSecureTextField(
                state = password,
                modifier = fieldModifier.semantics { contentType = ContentType.Password },
                label = { Text(stringResource(MR.strings.xyoye_password)) },
                supportingText = if (isEditing && password.text.isEmpty() && !showPasswordOnEdit) {
                    // An edit page that does not load the original password requires an explanation of the empty behaviour.
                    { Text(stringResource(MR.strings.xyoye_password_unchanged_hint)) }
                } else {
                    null
                },
                trailingIcon = {
                    IconButton(onClick = { hidePassword = !hidePassword }) {
                        Icon(
                            imageVector = if (hidePassword) {
                                MaterialSymbols.RoundedFilled.Visibility
                            } else {
                                MaterialSymbols.RoundedFilled.VisibilityOff
                            },
                            contentDescription = stringResource(
                                if (hidePassword) MR.strings.xyoye_show_password else MR.strings.xyoye_hide_password,
                            ),
                        )
                    }
                },
                textObfuscationMode = if (hidePassword) TextObfuscationMode.Hidden else TextObfuscationMode.Visible,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            )
            SourceEditorSwitchRow(
                title = stringResource(MR.strings.xyoye_show_password_on_edit),
                summary = stringResource(
                    if (showPasswordOnEditEnabled) {
                        MR.strings.xyoye_show_password_on_edit_summary
                    } else {
                        MR.strings.xyoye_show_password_on_edit_requires_password
                    },
                ),
                checked = showPasswordOnEdit,
                enabled = showPasswordOnEditEnabled,
                onCheckedChange = onShowPasswordOnEditChange,
            )
            OutlinedButton(
                onClick = { submit(onTest) },
                modifier = fieldModifier.heightIn(min = 48.dp),
                enabled = !connectionTestRunning,
            ) {
                if (connectionTestRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.size(MaterialTheme.padding.small))
                }
                Text(
                    stringResource(
                        if (connectionTestRunning) {
                            MR.strings.xyoye_source_testing
                        } else {
                            MR.strings.xyoye_test_connection
                        },
                    ),
                )
            }
            connectionTestMessage?.let { message ->
                val succeeded = connectionTestSucceeded == true
                Row(
                    modifier = fieldModifier.semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val color = if (succeeded) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
                    Icon(
                        imageVector = if (succeeded) {
                            MaterialSymbols.RoundedFilled.CheckCircle
                        } else {
                            MaterialSymbols.Rounded.Error
                        },
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(message, color = color, style = MaterialTheme.typography.bodyMedium)
                }
            }

            EditorSectionTitle(stringResource(MR.strings.xyoye_source_behavior))
            SourceEditorSwitchRow(
                title = stringResource(MR.strings.xyoye_allow_as_download_source),
                checked = downloadEnabled,
                enabled = enabled,
                onCheckedChange = onDownloadEnabledChange,
            )
            BaseSliderItem(
                value = readerPrefetchPages,
                valueRange = 0..ThirdPartySourceConfig.MAX_READER_PREFETCH_PAGES,
                title = stringResource(MR.strings.xyoye_reader_prefetch_pages),
                titleStyle = MaterialTheme.typography.bodyLarge,
                valueString = if (readerPrefetchPages == ThirdPartySourceConfig.DEFAULT_READER_PREFETCH_PAGES_SETTING) {
                    stringResource(
                        MR.strings.xyoye_source_prefetch_default,
                        ThirdPartySourceConfig.DEFAULT_READER_PREFETCH_PAGES,
                    )
                } else {
                    stringResource(MR.strings.xyoye_source_prefetch_count, readerPrefetchPages)
                },
                onChange = onReaderPrefetchPagesChange,
                modifier = Modifier.padding(
                    horizontal = MaterialTheme.padding.medium,
                    vertical = MaterialTheme.padding.small,
                ),
            )
            EditorSectionTitle(stringResource(MR.strings.pref_category_advanced))
            SourceEditorTextField(
                value = timeout,
                onValueChange = onTimeoutChange,
                label = stringResource(MR.strings.xyoye_timeout_seconds),
                error = errors.timeout,
                validate = validationRequested,
                focusRequester = timeoutFocus,
                modifier = fieldModifier,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            )
            Spacer(modifier = Modifier.height(MaterialTheme.padding.large))
        }
    }
}

/**
 * Draws a uniform frame for border input, displays errors after first inputing or leaving the field, and completes the hints when submitted.
 *
 * @param value Current input.
 * @param onValueChange Enter a changeback.
 * @param label Field Name.
 * @param error Errors in the current field.
 * @param validate Whether an attempt has been made to submit the entire form.
 * @param focusRequester Focus request for location of field after submission failed.
 * @param modifier Size and Margin of the Outer Layer.
 * @param keyboardOptions Keyboard Type and Actions.
 */
@Composable
private fun SourceEditorTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: StringResource?,
    validate: Boolean,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
) {
    var touched by remember { mutableStateOf(false) }
    var wasFocused by remember { mutableStateOf(false) }
    val visibleError = error.takeIf { validate || touched }
    OutlinedTextField(
        value = value,
        onValueChange = {
            touched = true
            onValueChange(it)
        },
        modifier = modifier.focusRequester(focusRequester).onFocusChanged {
            if (wasFocused && !it.isFocused) touched = true
            wasFocused = it.isFocused
        },
        label = { Text(label) },
        isError = visibleError != null,
        supportingText = visibleError?.let { message -> { Text(stringResource(message)) } },
        singleLine = true,
        keyboardOptions = keyboardOptions,
    )
}

/**
 * Draws a compact switch line that shares a margin with the form, and the whole line is clickable.
 *
 * @param title Switch Title.
 * @param summary Optional description.
 * @param checked Switch Status.
 * @param enabled Are you allowed to operate?
 * @param onCheckedChange Reports checked-state changes.
 */
@Composable
private fun SourceEditorSwitchRow(
    title: String,
    summary: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val alpha = if (enabled) 1f else DISABLED_ALPHA
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = if (summary == null) 52.dp else 64.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                style = MaterialTheme.typography.bodyLarge,
            )
            summary?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * Draws a lightweight group header consistent with upstream settings screens.
 *
 * @param title Group Name.
 */
@Composable
private fun EditorSectionTitle(title: String) {
    Text(
        text = title,
        modifier = Modifier
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(top = MaterialTheme.padding.medium),
        color = MaterialTheme.colorScheme.secondary,
        style = MaterialTheme.typography.bodyMedium,
    )
}

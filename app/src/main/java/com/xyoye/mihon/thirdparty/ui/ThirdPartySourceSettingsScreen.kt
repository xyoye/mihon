package com.xyoye.mihon.thirdparty.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.LocalBackPress
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import java.util.UUID
import tachiyomi.core.common.i18n.stringResource as contextStringResource

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Instances of managing third-party content sources, sequence of instances and global source order.
 */
object ThirdPartySourceSettingsScreen : Screen() {

    /** Draws a third-party content source settings page. */
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val backPress = LocalBackPress.current ?: {}
        val graph = context.appGraph
        val preferences = graph.thirdPartySourcePreferences
        val credentials = graph.thirdPartyCredentialStore
        val webDavClient = graph.webDavClient
        val scope = rememberCoroutineScope()
        val initialSettings = remember { preferences.settings.get() }

        var instances by remember { mutableStateOf(initialSettings.instances) }
        var sourceOrder by remember { mutableStateOf(initialSettings.sourceOrder) }
        var editorVisible by remember { mutableStateOf(false) }
        var editingId by remember { mutableStateOf<String?>(null) }
        var deleteTarget by remember { mutableStateOf<ThirdPartySourceConfig?>(null) }
        var name by remember { mutableStateOf("") }
        var baseUrl by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var timeout by remember { mutableStateOf(ThirdPartySourceConfig.DEFAULT_TIMEOUT_SECONDS.toString()) }
        var enabled by remember { mutableStateOf(true) }
        var downloadEnabled by remember { mutableStateOf(true) }

        /** Persists the current instance list and source order. */
        fun persist(
            newInstances: List<ThirdPartySourceConfig> = instances,
            newOrder: List<ContentSourceKind> = sourceOrder,
        ) {
            instances = newInstances
            sourceOrder = newOrder
            preferences.settings.set(preferences.settings.get().copy(instances = newInstances, sourceOrder = newOrder))
        }

        /** Opens the add or edit form. */
        fun showEditor(config: ThirdPartySourceConfig?) {
            editingId = config?.id
            name = config?.name.orEmpty()
            baseUrl = config?.baseUrl.orEmpty()
            username = config?.username.orEmpty()
            password = ""
            timeout = (config?.timeoutSeconds ?: ThirdPartySourceConfig.DEFAULT_TIMEOUT_SECONDS).toString()
            enabled = config?.enabled ?: true
            downloadEnabled = config?.downloadEnabled ?: true
            editorVisible = true
        }

        /** Validates and saves the edit form. */
        fun saveEditor(): ThirdPartySourceConfig? {
            val timeoutSeconds = timeout.toIntOrNull()?.coerceIn(
                ThirdPartySourceConfig.MIN_TIMEOUT_SECONDS,
                ThirdPartySourceConfig.MAX_TIMEOUT_SECONDS,
            ) ?: return null
            if (name.isBlank() || baseUrl.isBlank() || username.isBlank()) return null
            val config = ThirdPartySourceConfig(
                id = editingId ?: UUID.randomUUID().toString(),
                name = name.trim(),
                type = ThirdPartySourceType.WEB_DAV,
                baseUrl = baseUrl.trim(),
                username = username.trim(),
                enabled = enabled,
                downloadEnabled = downloadEnabled,
                timeoutSeconds = timeoutSeconds,
            )
            val existingIndex = instances.indexOfFirst { it.id == config.id }
            val updated = if (existingIndex >= 0) {
                instances.toMutableList().apply { set(existingIndex, config) }
            } else {
                instances + config
            }
            persist(newInstances = updated)
            if (password.isNotEmpty()) credentials.putPassword(config.id, password)
            editorVisible = false
            return config
        }

        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.xyoye_third_party_sources),
                    navigateUp = backPress::invoke,
                )
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        text = stringResource(MR.strings.xyoye_global_source_order),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                sourceOrder.forEachIndexed { index, kind ->
                    item(key = "order_$kind") {
                        OrderRow(
                            title = sourceKindName(kind),
                            canMoveUp = index > 0,
                            canMoveDown = index < sourceOrder.lastIndex,
                            onMoveUp = {
                                persist(
                                    newOrder = sourceOrder.toMutableList().apply {
                                        add(index - 1, removeAt(index))
                                    },
                                )
                            },
                            onMoveDown = {
                                persist(
                                    newOrder = sourceOrder.toMutableList().apply {
                                        add(index + 1, removeAt(index))
                                    },
                                )
                            },
                        )
                    }
                }
                item { HorizontalDivider() }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(MR.strings.xyoye_source_instances),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { showEditor(null) }) {
                            Text(stringResource(MR.strings.action_add))
                        }
                    }
                }
                instances.forEachIndexed { index, config ->
                    item(key = config.id) {
                        SourceInstanceRow(
                            config = config,
                            canMoveUp = index > 0,
                            canMoveDown = index < instances.lastIndex,
                            onEnabledChange = { value ->
                                persist(
                                    newInstances = instances.map {
                                        if (it.id ==
                                            config.id
                                        ) {
                                            it.copy(enabled = value)
                                        } else {
                                            it
                                        }
                                    },
                                )
                            },
                            onEdit = { showEditor(config) },
                            onDelete = { deleteTarget = config },
                            onMoveUp = {
                                persist(
                                    newInstances = instances.toMutableList().apply {
                                        add(index - 1, removeAt(index))
                                    },
                                )
                            },
                            onMoveDown = {
                                persist(
                                    newInstances = instances.toMutableList().apply {
                                        add(index + 1, removeAt(index))
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }

        if (editorVisible) {
            SourceEditorDialog(
                name = name,
                onNameChange = { name = it },
                baseUrl = baseUrl,
                onBaseUrlChange = { baseUrl = it },
                username = username,
                onUsernameChange = { username = it },
                password = password,
                onPasswordChange = { password = it },
                timeout = timeout,
                onTimeoutChange = { timeout = it },
                enabled = enabled,
                onEnabledChange = { enabled = it },
                downloadEnabled = downloadEnabled,
                onDownloadEnabledChange = { downloadEnabled = it },
                onDismiss = { editorVisible = false },
                onSave = {
                    val saved = saveEditor()
                    Toast.makeText(
                        context,
                        context.contextStringResource(
                            if (saved !=
                                null
                            ) {
                                MR.strings.xyoye_saved
                            } else {
                                MR.strings.xyoye_invalid_config
                            },
                        ),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onTest = {
                    val config = saveEditor() ?: return@SourceEditorDialog
                    scope.launch {
                        val result = runCatching { webDavClient.testConnection(config) }
                        val text = if (result.isSuccess) {
                            context.contextStringResource(MR.strings.xyoye_connection_success)
                        } else {
                            context.contextStringResource(
                                MR.strings.xyoye_connection_failed_detail,
                                generateSequence(result.exceptionOrNull()) {
                                    it.cause
                                }.lastOrNull()?.javaClass?.simpleName.orEmpty(),
                            )
                        }
                        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                    }
                },
            )
        }

        deleteTarget?.let { config ->
            AlertDialog(
                onDismissRequest = { deleteTarget = null },
                title = { Text(stringResource(MR.strings.xyoye_delete_source_title)) },
                text = { Text(stringResource(MR.strings.xyoye_delete_source_message, config.name)) },
                dismissButton = {
                    TextButton(onClick = { deleteTarget = null }) { Text(stringResource(MR.strings.action_cancel)) }
                },
                confirmButton = {
                    TextButton(onClick = {
                        persist(newInstances = instances.filterNot { it.id == config.id })
                        credentials.removePassword(config.id)
                        deleteTarget = null
                    }) { Text(stringResource(MR.strings.action_delete)) }
                },
            )
        }
    }
}

    /** Draws a third-party content source settings page. */
@Composable
private fun OrderRow(
    title: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        TextButton(onClick = onMoveUp, enabled = canMoveUp) { Text("↑") }
        TextButton(onClick = onMoveDown, enabled = canMoveDown) { Text("↓") }
    }
}

    /** Draws a third-party content source settings page. */
@Composable
private fun SourceInstanceRow(
    config: ThirdPartySourceConfig,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(config.name, style = MaterialTheme.typography.titleSmall)
                Text(config.baseUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            Switch(config.enabled, onEnabledChange)
        }
        Row {
            TextButton(onClick = onMoveUp, enabled = canMoveUp) { Text("↑") }
            TextButton(onClick = onMoveDown, enabled = canMoveDown) { Text("↓") }
            TextButton(onClick = onEdit) { Text(stringResource(MR.strings.action_edit)) }
            TextButton(onClick = onDelete) { Text(stringResource(MR.strings.action_delete)) }
        }
    }
}

    /** Draws a third-party content source settings page. */
@Composable
private fun SourceEditorDialog(
    name: String,
    onNameChange: (String) -> Unit,
    baseUrl: String,
    onBaseUrlChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    timeout: String,
    onTimeoutChange: (String) -> Unit,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    downloadEnabled: Boolean,
    onDownloadEnabledChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.xyoye_webdav_source)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, onNameChange, Modifier.fillMaxWidth(), label = {
                    Text(stringResource(MR.strings.xyoye_source_name))
                })
                OutlinedTextField(baseUrl, onBaseUrlChange, Modifier.fillMaxWidth(), label = {
                    Text(stringResource(MR.strings.xyoye_webdav_url))
                })
                OutlinedTextField(username, onUsernameChange, Modifier.fillMaxWidth(), label = {
                    Text(stringResource(MR.strings.xyoye_username))
                })
                OutlinedTextField(
                    password,
                    onPasswordChange,
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(MR.strings.xyoye_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                )
                OutlinedTextField(timeout, onTimeoutChange, Modifier.fillMaxWidth(), label = {
                    Text(stringResource(MR.strings.xyoye_timeout_seconds))
                })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(MR.strings.xyoye_enabled), Modifier.weight(1f))
                    Switch(enabled, onEnabledChange)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(MR.strings.xyoye_allow_as_download_source), Modifier.weight(1f))
                    Switch(downloadEnabled, onDownloadEnabledChange, enabled = enabled)
                }
                Button(onClick = onTest) { Text(stringResource(MR.strings.xyoye_test_connection)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) } },
        confirmButton = { TextButton(onClick = onSave) { Text(stringResource(MR.strings.action_save)) } },
    )
}

    /** Draws a third-party content source settings page. */
@Composable
private fun sourceKindName(kind: ContentSourceKind): String {
    return stringResource(
        when (kind) {
            ContentSourceKind.LOCAL -> MR.strings.xyoye_source_local
            ContentSourceKind.THIRD_PARTY -> MR.strings.xyoye_source_third_party
            ContentSourceKind.CACHE -> MR.strings.xyoye_source_cache
            ContentSourceKind.PLUGIN -> MR.strings.xyoye_source_plugin
        },
    )
}

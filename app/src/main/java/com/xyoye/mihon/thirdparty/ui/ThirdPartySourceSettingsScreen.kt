package com.xyoye.mihon.thirdparty.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.LocalBackPress
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource as contextStringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import java.util.UUID

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Instances of managing third-party content sources, sequence of instances and global source order.
 */
object ThirdPartySourceSettingsScreen : Screen() {

    /**
 * Draws a list of third-party instances.
     */
    @Composable
    override fun Content() {
        val context = LocalContext.current
        val backPress = LocalBackPress.current ?: {}
        val graph = context.appGraph
        val preferences = graph.thirdPartySourcePreferences
        val credentials = graph.thirdPartyCredentialStore
        val webDavClient = graph.webDavClient
        val scope = rememberCoroutineScope()
        val existing = remember { preferences.settings.get().instances.firstOrNull() }

        var name by remember { mutableStateOf(existing?.name.orEmpty()) }
        var baseUrl by remember { mutableStateOf(existing?.baseUrl.orEmpty()) }
        var username by remember { mutableStateOf(existing?.username.orEmpty()) }
        var password by remember { mutableStateOf("") }
        var timeout by remember { mutableStateOf((existing?.timeoutSeconds ?: 10).toString()) }
        var enabled by remember { mutableStateOf(existing?.enabled ?: true) }

    /** Draws a third-party content source settings page. */
        fun save(): ThirdPartySourceConfig? {
            val timeoutSeconds = timeout.toIntOrNull()?.coerceIn(3, 120) ?: return null
            if (name.isBlank() || baseUrl.isBlank() || username.isBlank()) return null
            val config = ThirdPartySourceConfig(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = name.trim(),
                type = ThirdPartySourceType.WEB_DAV,
                baseUrl = baseUrl.trim(),
                username = username.trim(),
                enabled = enabled,
                timeoutSeconds = timeoutSeconds,
            )
            val settings = preferences.settings.get()
            preferences.settings.set(settings.copy(instances = settings.instances.filterNot { it.id == config.id } + config))
            if (password.isNotEmpty()) credentials.putPassword(config.id, password)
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
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(MR.strings.xyoye_source_name)) })
                }
                item {
                    OutlinedTextField(baseUrl, { baseUrl = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(MR.strings.xyoye_webdav_url)) })
                }
                item {
                    OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(MR.strings.xyoye_username)) })
                }
                item {
                    OutlinedTextField(
                        password,
                        { password = it },
                        Modifier.fillMaxWidth(),
                        label = { Text(stringResource(MR.strings.xyoye_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
                item {
                    OutlinedTextField(timeout, { timeout = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(MR.strings.xyoye_timeout_seconds)) })
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(MR.strings.xyoye_enabled), Modifier.weight(1f))
                        Switch(enabled, { enabled = it })
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = {
                            val saved = save()
                            Toast.makeText(context, context.contextStringResource(if (saved != null) MR.strings.xyoye_saved else MR.strings.xyoye_invalid_config), Toast.LENGTH_SHORT).show()
                        }) { Text(stringResource(MR.strings.action_save)) }
                        Button(onClick = {
                            val config = save() ?: return@Button
                            scope.launch {
                                val result = runCatching { webDavClient.testConnection(config) }
                                Toast.makeText(
                                    context,
                                    if (result.isSuccess) {
                                        context.contextStringResource(MR.strings.xyoye_connection_success)
                                    } else {
                                        context.contextStringResource(
                                            MR.strings.xyoye_connection_failed_detail,
                                            generateSequence(result.exceptionOrNull()) { it.cause }
                                                .lastOrNull()
                                                ?.javaClass
                                                ?.simpleName
                                                .orEmpty(),
                                        )
                                    },
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }) { Text(stringResource(MR.strings.xyoye_test_connection)) }
                    }
                }
            }
        }
    }
}

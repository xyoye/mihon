package com.xyoye.mihon.thirdparty.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.more.settings.widget.PreferenceGroupHeader
import eu.kanade.presentation.util.LocalBackPress
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Add
import mihon.icons.materialsymbols.rounded.DragHandle
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.roundedfilled.Visibility
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.plus
import tachiyomi.presentation.core.util.shouldExpandFAB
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
        var editingExistingSource by remember { mutableStateOf(false) }
        var deleteTarget by remember { mutableStateOf<ThirdPartySourceConfig?>(null) }
        var name by remember { mutableStateOf("") }
        var baseUrl by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        val password = rememberTextFieldState()
        var timeout by remember { mutableStateOf(ThirdPartySourceConfig.DEFAULT_TIMEOUT_SECONDS.toString()) }
        var enabled by remember { mutableStateOf(true) }
        var downloadEnabled by remember { mutableStateOf(true) }
        var readerPrefetchPages by remember {
            mutableStateOf(ThirdPartySourceConfig.DEFAULT_READER_PREFETCH_PAGES_SETTING)
        }
        var showPasswordOnEdit by remember { mutableStateOf(false) }
        var showPasswordOnEditInitiallyEnabled by remember { mutableStateOf(false) }
        var initialName by remember { mutableStateOf("") }
        var initialBaseUrl by remember { mutableStateOf("") }
        var initialUsername by remember { mutableStateOf("") }
        var initialPassword by remember { mutableStateOf("") }
        var initialTimeout by remember { mutableStateOf("") }
        var initialEnabled by remember { mutableStateOf(true) }
        var initialDownloadEnabled by remember { mutableStateOf(true) }
        var initialReaderPrefetchPages by remember {
            mutableStateOf(ThirdPartySourceConfig.DEFAULT_READER_PREFETCH_PAGES_SETTING)
        }
        var initialShowPasswordOnEdit by remember { mutableStateOf(false) }
        var discardChangesVisible by remember { mutableStateOf(false) }
        var connectionTestJob by remember { mutableStateOf<Job?>(null) }
        var saveMessageJob by remember { mutableStateOf<Job?>(null) }
        var connectionTestMessage by remember { mutableStateOf<String?>(null) }
        var connectionTestSucceeded by remember { mutableStateOf<Boolean?>(null) }
        var connectionTestRunning by remember { mutableStateOf(false) }
        val snackbarHostState = remember { SnackbarHostState() }
        val lazyListState = rememberLazyListState()

        LaunchedEffect(password, showPasswordOnEditInitiallyEnabled) {
            snapshotFlow { password.text }
                .drop(1)
                .collect { value ->
                    connectionTestMessage = null
                    if (!showPasswordOnEditInitiallyEnabled && value.isEmpty()) {
                        // The original password was not authorized at the time of entry and the authorization was withdrawn synchronised after the new password was cleared.
                        showPasswordOnEdit = false
                    }
                }
        }

        /**
         * Persists the current instance list and source order.
         *
         * @param newInstances List of new third-party source instances.
         * @param newOrder New global source order.
         */
        fun persist(
            newInstances: List<ThirdPartySourceConfig> = instances,
            newOrder: List<ContentSourceKind> = sourceOrder,
        ) {
            instances = newInstances
            sourceOrder = newOrder
            preferences.settings.set(preferences.settings.get().copy(instances = newInstances, sourceOrder = newOrder))
        }

        /**
         * Opens a new page or edits it.
         *
         * @param config Configuration to edit; create a new configuration for null.
         */
        fun showEditor(config: ThirdPartySourceConfig?) {
            connectionTestJob?.cancel()
            saveMessageJob?.cancel()
            snackbarHostState.currentSnackbarData?.dismiss()
            editingId = config?.id ?: UUID.randomUUID().toString()
            editingExistingSource = config != null
            name = config?.name.orEmpty()
            baseUrl = config?.baseUrl.orEmpty()
            username = config?.username.orEmpty()
            password.clearText()
            showPasswordOnEditInitiallyEnabled = config?.showPasswordOnEdit == true
            if (showPasswordOnEditInitiallyEnabled) {
                // The authorized source can restore the password from encryption storage for the user to view in this edit.
                config?.id
                    ?.let(credentials::getPassword)
                    ?.let(password::setTextAndPlaceCursorAtEnd)
            }
            timeout = (config?.timeoutSeconds ?: ThirdPartySourceConfig.DEFAULT_TIMEOUT_SECONDS).toString()
            enabled = config?.enabled ?: true
            downloadEnabled = config?.downloadEnabled ?: true
            readerPrefetchPages = config?.readerPrefetchPages
                ?: ThirdPartySourceConfig.DEFAULT_READER_PREFETCH_PAGES_SETTING
            showPasswordOnEdit = showPasswordOnEditInitiallyEnabled
            initialName = name
            initialBaseUrl = baseUrl
            initialUsername = username
            initialPassword = password.text.toString()
            initialTimeout = timeout
            initialEnabled = enabled
            initialDownloadEnabled = downloadEnabled
            initialReaderPrefetchPages = readerPrefetchPages
            initialShowPasswordOnEdit = showPasswordOnEdit
            discardChangesVisible = false
            connectionTestMessage = null
            connectionTestSucceeded = null
            connectionTestRunning = false
            editorVisible = true
        }

        /**
         * Converts editorial page input to configuration for storage and connection testing for reuse.
         *
         * @return The validated configuration, or null when the input is invalid.
         */
        fun buildEditorConfig(): ThirdPartySourceConfig? {
            val timeoutSeconds = timeout.toIntOrNull()?.coerceIn(
                ThirdPartySourceConfig.MIN_TIMEOUT_SECONDS,
                ThirdPartySourceConfig.MAX_TIMEOUT_SECONDS,
            ) ?: return null
            if (name.isBlank() || baseUrl.isBlank() || username.isBlank()) return null
            return ThirdPartySourceConfig(
                id = editingId ?: UUID.randomUUID().toString(),
                name = name.trim(),
                type = ThirdPartySourceType.WEB_DAV,
                baseUrl = baseUrl.trim(),
                username = username.trim(),
                enabled = enabled,
                downloadEnabled = downloadEnabled,
                readerPrefetchPages = readerPrefetchPages,
                showPasswordOnEdit = showPasswordOnEdit,
                timeoutSeconds = timeoutSeconds,
            )
        }

        /**
         * Verify and save third-party sources on the edit page.
         *
         * @return Whether to save successfully.
         */
        fun saveEditor(): Boolean {
            val config = buildEditorConfig() ?: return false
            connectionTestJob?.cancel()
            val existingIndex = instances.indexOfFirst { it.id == config.id }
            val updated = if (existingIndex >= 0) {
                // Keeps the current source in the list when you edit it.
                instances.toMutableList().apply { set(existingIndex, config) }
            } else {
                // New sources are added to the current priority list.
                instances + config
            }
            persist(newInstances = updated)
            val passwordValue = password.text.toString()
            if (passwordValue.isNotEmpty()) credentials.putPassword(config.id, passwordValue)
            discardChangesVisible = false
            editorVisible = false
            return true
        }

        val editorChanged = name != initialName ||
            baseUrl != initialBaseUrl ||
            username != initialUsername ||
            password.text.toString() != initialPassword ||
            timeout != initialTimeout ||
            enabled != initialEnabled ||
            downloadEnabled != initialDownloadEnabled ||
            readerPrefetchPages != initialReaderPrefetchPages ||
            showPasswordOnEdit != initialShowPasswordOnEdit

        /** Direct return or request for waiver of confirmation based on whether the form has changed. */
        fun requestEditorExit() {
            if (editorChanged) {
                // Make sure the user confirms that no changes are saved to avoid an accidental loss from returning the operation.
                discardChangesVisible = true
            } else {
                // Returns the source list directly when the form is not changed.
                connectionTestJob?.cancel()
                editorVisible = false
            }
        }

        BackHandler(enabled = editorVisible) { requestEditorExit() }

        if (editorVisible) {
            val editorConfig = buildEditorConfig()
            val showPasswordOnEditEnabled = showPasswordOnEditInitiallyEnabled || password.text.isNotEmpty()
            SourceEditorScreen(
                isEditing = editingExistingSource,
                name = name,
                onNameChange = {
                    name = it
                    connectionTestMessage = null
                },
                baseUrl = baseUrl,
                onBaseUrlChange = {
                    baseUrl = it
                    connectionTestMessage = null
                },
                username = username,
                onUsernameChange = {
                    username = it
                    connectionTestMessage = null
                },
                password = password,
                timeout = timeout,
                onTimeoutChange = {
                    timeout = it
                    connectionTestMessage = null
                },
                enabled = enabled,
                onEnabledChange = { enabled = it },
                downloadEnabled = downloadEnabled,
                onDownloadEnabledChange = { downloadEnabled = it },
                readerPrefetchPages = readerPrefetchPages,
                onReaderPrefetchPagesChange = { readerPrefetchPages = it },
                showPasswordOnEdit = showPasswordOnEdit,
                showPasswordOnEditEnabled = showPasswordOnEditEnabled,
                onShowPasswordOnEditChange = { showPasswordOnEdit = it },
                connectionTestMessage = connectionTestMessage,
                connectionTestSucceeded = connectionTestSucceeded,
                connectionTestRunning = connectionTestRunning,
                saveEnabled = editorConfig != null,
                onNavigateUp = ::requestEditorExit,
                onSave = {
                    val message = if (saveEditor()) {
                        context.contextStringResource(MR.strings.xyoye_saved)
                    } else {
                        context.contextStringResource(MR.strings.xyoye_invalid_config)
                    }
                    saveMessageJob?.cancel()
                    saveMessageJob = scope.launch { snackbarHostState.showSnackbar(message) }
                },
                onTest = {
                    val config = buildEditorConfig()
                    if (config == null) {
                        // Keep invalid input on the edit page with a persistent, actionable error.
                        connectionTestSucceeded = false
                        connectionTestMessage = context.contextStringResource(MR.strings.xyoye_invalid_config)
                    } else {
                        connectionTestRunning = true
                        connectionTestMessage = null
                        connectionTestJob = scope.launch {
                            val passwordValue = password.text.toString()
                            val result = if (passwordValue.isNotEmpty()) {
                                // Use the newly entered password only for this request; do not persist it before validation succeeds.
                                runCatching { webDavClient.testConnection(config, passwordValue) }
                            } else {
                                // Continues to verify the existing configuration using saved supports when no new password is entered.
                                runCatching { webDavClient.testConnection(config) }
                            }
                            currentCoroutineContext().ensureActive()
                            connectionTestSucceeded = result.isSuccess
                            connectionTestMessage = if (result.isSuccess) {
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
                            }
                            connectionTestRunning = false
                        }
                    }
                },
            )
            if (discardChangesVisible) {
                AlertDialog(
                    onDismissRequest = { discardChangesVisible = false },
                    title = { Text(stringResource(MR.strings.xyoye_discard_changes_title)) },
                    text = { Text(stringResource(MR.strings.xyoye_discard_changes_message)) },
                    dismissButton = {
                        TextButton(onClick = { discardChangesVisible = false }) {
                            Text(stringResource(MR.strings.xyoye_continue_editing))
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                connectionTestJob?.cancel()
                                discardChangesVisible = false
                                editorVisible = false
                            },
                        ) {
                            Text(stringResource(MR.strings.xyoye_discard_changes))
                        }
                    },
                )
            }
            return
        }

        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(MR.strings.xyoye_third_party_sources),
                    navigateUp = backPress::invoke,
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                SmallExtendedFloatingActionButton(
                    text = { Text(stringResource(MR.strings.xyoye_add_source)) },
                    icon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Add,
                            contentDescription = null,
                        )
                    },
                    onClick = { showEditor(null) },
                    expanded = lazyListState.shouldExpandFAB(),
                )
            },
        ) { padding ->
            val contentPadding = padding + PaddingValues(
                start = MaterialTheme.padding.medium,
                top = MaterialTheme.padding.small,
                end = MaterialTheme.padding.medium,
                bottom = 88.dp,
            )
            val reorderableState = rememberReorderableLazyListState(lazyListState, contentPadding) { from, to ->
                val fromKey = from.key.toString()
                val toKey = to.key.toString()
                when {
                    fromKey.startsWith(ORDER_KEY_PREFIX) && toKey.startsWith(ORDER_KEY_PREFIX) -> {
                        // Only global sources are allowed to reorder within their own groups.
                        val fromKind = sourceOrder.firstOrNull { orderKey(it) == fromKey }
                        val toKind = sourceOrder.firstOrNull { orderKey(it) == toKey }
                        if (fromKind != null && toKind != null) {
                            val fromIndex = sourceOrder.indexOf(fromKind)
                            val toIndex = sourceOrder.indexOf(toKind)
                            persist(
                                newOrder = sourceOrder.toMutableList().apply {
                                    add(toIndex, removeAt(fromIndex))
                                },
                            )
                        }
                    }
                    fromKey.startsWith(INSTANCE_KEY_PREFIX) && toKey.startsWith(INSTANCE_KEY_PREFIX) -> {
                        // The third-party instance order determines the priority of matching and retreating simultaneously.
                        val fromIndex = instances.indexOfFirst { instanceKey(it) == fromKey }
                        val toIndex = instances.indexOfFirst { instanceKey(it) == toKey }
                        if (fromIndex >= 0 && toIndex >= 0) {
                            persist(
                                newInstances = instances.toMutableList().apply {
                                    add(toIndex, removeAt(fromIndex))
                                },
                            )
                        }
                    }
                    else -> Unit
                }
            }
            LazyColumn(
                state = lazyListState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                item(key = "source-order-header") {
                    SettingsSectionHeader(
                        title = stringResource(MR.strings.xyoye_global_source_order),
                        summary = stringResource(MR.strings.xyoye_global_source_order_summary),
                    )
                }
                sourceOrder.forEachIndexed { index, kind ->
                    item(key = orderKey(kind)) {
                        ReorderableItem(reorderableState, orderKey(kind)) {
                            OrderRow(
                                position = index + 1,
                                title = sourceKindName(kind),
                                reorderScope = this,
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
                item(key = "source-instance-header") {
                    SettingsSectionHeader(
                        title = stringResource(MR.strings.xyoye_source_instances),
                        summary = stringResource(MR.strings.xyoye_source_instances_summary),
                        modifier = Modifier.padding(top = MaterialTheme.padding.medium),
                    )
                }
                if (instances.isEmpty()) {
                    item(key = "source-instance-empty") {
                        SourceInstanceEmptyState(onAdd = { showEditor(null) })
                    }
                } else {
                    instances.forEach { config ->
                        item(key = instanceKey(config)) {
                            ReorderableItem(
                                state = reorderableState,
                                key = instanceKey(config),
                                enabled = instances.size > 1,
                            ) {
                                SourceInstanceRow(
                                    config = config,
                                    reorderScope = this,
                                    dragEnabled = instances.size > 1,
                                    onEnabledChange = { value ->
                                        persist(
                                            newInstances = instances.map {
                                                if (it.id == config.id) {
                                                    it.copy(enabled = value)
                                                } else {
                                                    it
                                                }
                                            },
                                        )
                                    },
                                    onEdit = { showEditor(config) },
                                    onTest = {
                                        scope.launch {
                                            val result = runCatching { webDavClient.testConnection(config) }
                                            val message = if (result.isSuccess) {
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
                                            }
                                            snackbarHostState.showSnackbar(message)
                                        }
                                    },
                                    onDelete = { deleteTarget = config },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            }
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

// The stable key prefix used for global source sorting items.
private const val ORDER_KEY_PREFIX = "source-order:"

// A stable key prefix for third-party instance sorting items.
private const val INSTANCE_KEY_PREFIX = "source-instance:"

/**
 * Draws the group title and purpose description of the settings.
 *
 * @param title Group title.
 * @param summary Group Use Description.
 * @param modifier Layout modifier.
 */
@Composable
private fun SettingsSectionHeader(
    title: String,
    summary: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        PreferenceGroupHeader(title = title)
        Text(
            text = summary,
            modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * Draws a global source order that can be dragged.
 *
 * @param position Current order position.
 * @param title Source Name.
 * @param reorderScope Sort Item Field.
 * @param modifier Layout modifier.
 */
@Composable
private fun OrderRow(
    position: Int,
    title: String,
    reorderScope: ReorderableCollectionItemScope,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        ListItem(
            headlineContent = { Text(title) },
            leadingContent = {
                Text(
                    text = position.toString(),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
            },
            trailingContent = {
                Icon(
                    imageVector = MaterialSymbols.Rounded.DragHandle,
                    contentDescription = stringResource(MR.strings.xyoye_drag_to_reorder),
                    modifier = with(reorderScope) { Modifier.draggableHandle() },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        )
    }
}

/**
 * Draws a list of third-party instances.
 *
 * @param config Third Party Source Configuration.
 * @param reorderScope Sort Item Field.
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEnabledChange Enabled-state change callback.
 * @param onEdit Opens the instance editor.
 * @param onTest Test connection callback.
 * @param onDelete Delete callback.
 * @param modifier Layout modifier.
 */
@Composable
private fun SourceInstanceRow(
    config: ThirdPartySourceConfig,
    reorderScope: ReorderableCollectionItemScope,
    dragEnabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        ListItem(
            modifier = Modifier.clickable(onClick = onEdit),
            headlineContent = {
                Text(
                    text = config.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Text(
                    text = config.baseUrl,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingContent = if (dragEnabled) {
                {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.DragHandle,
                        contentDescription = stringResource(MR.strings.xyoye_drag_to_reorder),
                        modifier = with(reorderScope) { Modifier.draggableHandle() },
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                null
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = config.enabled,
                        onCheckedChange = onEnabledChange,
                    )
                    SourceInstanceMenu(
                        onEdit = onEdit,
                        onTest = onTest,
                        onDelete = onDelete,
                    )
                }
            },
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        )
    }
}

/**
 * A low-frequency operating menu that shows third-party instances.
 *
 * @param onEdit Opens the instance editor.
 * @param onTest Test connection callback.
 * @param onDelete Delete callback.
 */
@Composable
private fun SourceInstanceMenu(
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val closeMenu = { expanded = false }
    Column {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = MaterialSymbols.Rounded.MoreVert,
                contentDescription = stringResource(MR.strings.action_menu),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = closeMenu) {
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_edit)) },
                onClick = {
                    closeMenu()
                    onEdit()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.xyoye_test_connection)) },
                onClick = {
                    closeMenu()
                    onTest()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_delete)) },
                onClick = {
                    closeMenu()
                    onDelete()
                },
            )
        }
    }
}

/**
 * Shows guidance when a third-party source has not been added.
 *
 * @param onAdd Add source callback.
 */
@Composable
private fun SourceInstanceEmptyState(onAdd: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(MaterialTheme.padding.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(
            text = stringResource(MR.strings.xyoye_no_source_instances),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = onAdd) {
            Icon(imageVector = MaterialSymbols.Rounded.Add, contentDescription = null)
            Spacer(modifier = Modifier.size(MaterialTheme.padding.extraSmall))
            Text(stringResource(MR.strings.xyoye_add_source))
        }
    }
}

/**
         * Opens a new page or edits it.
 *
 * @param onEdit Opens the instance editor.
 * @param title Source Name.
 * @param onEnabledChange Enabled-state change callback.
 * @param onDelete Delete callback.
 * @param onEnabledChange Enabled-state change callback.
 * @param title Source Name.
 * @param onEnabledChange Enabled-state change callback.
 * @param onEdit Opens the instance editor.
 * @param title Group title.
 * @param onEnabledChange Enabled-state change callback.
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEnabledChange Enabled-state change callback.
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEnabledChange Enabled-state change callback.
 * @param reorderScope Sort Item Field.
 * @param onEnabledChange Enabled-state change callback.
 * @param onEdit Opens the instance editor.
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEnabledChange Enabled-state change callback.
 * @param onTest Test connection callback.
 * @param onTest Test connection callback.
 * @param onTest Test connection callback.
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEdit Opens the instance editor.
 * @param onTest Test connection callback.
 * @param onTest Test connection callback.
 */
@Composable
private fun SourceEditorScreen(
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
    saveEnabled: Boolean,
    onNavigateUp: () -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
) {
    Scaffold(
        topBar = {
            AppBar(
                title = stringResource(
                    if (isEditing) {
                        MR.strings.xyoye_edit_webdav_source
                    } else {
                        MR.strings.xyoye_add_webdav_source
                    },
                ),
                navigateUp = onNavigateUp,
                actions = {
                    TextButton(
                        onClick = onSave,
                        enabled = saveEnabled && !connectionTestRunning,
                    ) {
                        Text(stringResource(MR.strings.action_save))
                    }
                },
            )
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .padding(contentPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            EditorSectionTitle(stringResource(MR.strings.xyoye_connection_settings))
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(MR.strings.xyoye_source_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = baseUrl,
                onValueChange = onBaseUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(MR.strings.xyoye_webdav_url)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
            )
            OutlinedTextField(
                value = timeout,
                onValueChange = onTimeoutChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(MR.strings.xyoye_timeout_seconds)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
            )

            EditorSectionTitle(stringResource(MR.strings.xyoye_authentication))
            OutlinedTextField(
                value = username,
                onValueChange = onUsernameChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(MR.strings.xyoye_username)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            var hidePassword by remember { mutableStateOf(true) }
            OutlinedSecureTextField(
                state = password,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentType = ContentType.Password },
                label = { Text(stringResource(MR.strings.xyoye_password)) },
                supportingText = if (isEditing && password.text.isEmpty()) {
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
                                if (hidePassword) {
                                    MR.strings.xyoye_show_password
                                } else {
                                    MR.strings.xyoye_hide_password
                                },
                            ),
                        )
                    }
                },
                textObfuscationMode = if (hidePassword) {
                    TextObfuscationMode.Hidden
                } else {
                    TextObfuscationMode.Visible
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
            )

            EditorSectionTitle(stringResource(MR.strings.xyoye_source_behavior))
            SourceBehaviorSettingsGroup(
                enabled = enabled,
                onEnabledChange = onEnabledChange,
                downloadEnabled = downloadEnabled,
                onDownloadEnabledChange = onDownloadEnabledChange,
                readerPrefetchPages = readerPrefetchPages,
                onReaderPrefetchPagesChange = onReaderPrefetchPagesChange,
                showPasswordOnEdit = showPasswordOnEdit,
                showPasswordOnEditEnabled = showPasswordOnEditEnabled,
                onShowPasswordOnEditChange = onShowPasswordOnEditChange,
            )

            OutlinedButton(
                onClick = onTest,
                modifier = Modifier.fillMaxWidth(),
                enabled = saveEnabled && !connectionTestRunning,
            ) {
                if (connectionTestRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.size(MaterialTheme.padding.small))
                }
                Text(stringResource(MR.strings.xyoye_test_connection))
            }
            connectionTestMessage?.let { message ->
                Text(
                    text = message,
                    color = if (connectionTestSucceeded == true) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(modifier = Modifier.height(MaterialTheme.padding.large))
        }
    }
}

/**
 * Presents source behavior switches in a compact list to reduce redundant spacing between standalone rows.
 *
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEnabledChange Enabled-state change callback.
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEnabledChange Enabled-state change callback.
 * @param reorderScope Sort Item Field.
 * @param onEnabledChange Enabled-state change callback.
 * @param onEdit Opens the instance editor.
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEnabledChange Enabled-state change callback.
 */
@Composable
private fun SourceBehaviorSettingsGroup(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    downloadEnabled: Boolean,
    onDownloadEnabledChange: (Boolean) -> Unit,
    readerPrefetchPages: Int,
    onReaderPrefetchPagesChange: (Int) -> Unit,
    showPasswordOnEdit: Boolean,
    showPasswordOnEditEnabled: Boolean,
    onShowPasswordOnEditChange: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SourceBehaviorSwitchRow(
            title = stringResource(MR.strings.xyoye_enabled),
            checked = enabled,
            onCheckedChange = onEnabledChange,
        )
        SourceBehaviorSwitchRow(
            title = stringResource(MR.strings.xyoye_allow_as_download_source),
            checked = downloadEnabled,
            enabled = enabled,
            onCheckedChange = onDownloadEnabledChange,
        )
        SliderItem(
            value = readerPrefetchPages,
            valueRange = 0..ThirdPartySourceConfig.MAX_READER_PREFETCH_PAGES,
            label = stringResource(MR.strings.xyoye_reader_prefetch_pages),
            valueString = if (
                readerPrefetchPages == ThirdPartySourceConfig.DEFAULT_READER_PREFETCH_PAGES_SETTING
            ) {
                stringResource(MR.strings.label_default)
            } else {
                readerPrefetchPages.toString()
            },
            onChange = onReaderPrefetchPagesChange,
            pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        SourceBehaviorSwitchRow(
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
    }
}

/**
 * Draws a global source order that can be dragged.
 *
 * @param title Group title.
 * @param summary Group Use Description.
 * @param kind Source type.
 * @param dragEnabled Whether to allow drag-ordering.
 * @param onEnabledChange Enabled-state change callback.
 */
@Composable
private fun SourceBehaviorSwitchRow(
    title: String,
    summary: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val titleColor = MaterialTheme.colorScheme.onSurface.copy(
        alpha = if (enabled) 1f else DISABLED_ALPHA,
    )
    val summaryColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(
        alpha = if (enabled) 1f else DISABLED_ALPHA,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (summary == null) 52.dp else 64.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor,
                style = MaterialTheme.typography.bodyLarge,
            )
            summary?.let {
                Text(
                    text = it,
                    color = summaryColor,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

/**
 * Draws the group title and purpose description of the settings.
 *
 * @param title Group title.
 */
@Composable
private fun EditorSectionTitle(title: String) {
    Text(
        text = title,
        modifier = Modifier.padding(top = MaterialTheme.padding.medium),
        color = MaterialTheme.colorScheme.secondary,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/**
 * Returns the localized name of the source type.
 *
 * @param kind Source type.
 * @return Localize the source name.
 */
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

/**
 * Returns the stable key used to sort global content sources.
 *
 * @param kind Source type.
 * @return Sort Item Keys.
 */
private fun orderKey(kind: ContentSourceKind): String = "$ORDER_KEY_PREFIX$kind"

/**
 * Returns the stable key used to sort third-party source instances.
 *
 * @param config Third Party Source Configuration.
 * @return Sort Item Keys.
 */
private fun instanceKey(config: ThirdPartySourceConfig): String = "$INSTANCE_KEY_PREFIX${config.id}"

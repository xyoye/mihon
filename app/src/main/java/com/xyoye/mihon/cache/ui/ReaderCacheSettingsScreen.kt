package com.xyoye.mihon.cache.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.xyoye.mihon.cache.ReaderCacheClearScope
import com.xyoye.mihon.cache.ReaderCachePreferences
import com.xyoye.mihon.cache.ReaderCacheStats
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.widget.BasePreferenceWidget
import eu.kanade.presentation.more.settings.widget.PrefsHorizontalPadding
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.secondaryItemAlpha
import java.text.NumberFormat

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Provides capacity, retention time, usage, and cleanup settings for the unified reader cache.
 */
object ReaderCacheSettingsScreen : SearchableSettings {
    /** Returns the title resource for the reader cache settings page. */
    @Composable
    @ReadOnlyComposable
    override fun getTitleRes() = MR.strings.xyoye_reader_cache

    /**
     * Build the reader cache settings item and host the policy and cleanup pop-up window status.
     *
     * @return Reader cache settings.
     */
    @Composable
    override fun getPreferences(): List<Preference> {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val preferences = remember { context.appGraph.readerCachePreferences }
        val repository = remember { context.appGraph.readerCacheRepository }
        val libraryPreferences = remember { context.appGraph.libraryPreferences }
        val maxSizeBytes by preferences.maxSizeBytes.collectAsState()
        val retentionDays by preferences.retentionDays.collectAsState()

        var refreshToken by remember { mutableIntStateOf(0) }
        val stats by produceState<ReaderCacheStats?>(null, refreshToken, maxSizeBytes, retentionDays) {
            value = withContext(Dispatchers.IO) { repository.stats() }
        }
        var showSizeDialog by remember { mutableStateOf(false) }
        var showRetentionDialog by remember { mutableStateOf(false) }
        var clearScope by remember { mutableStateOf<ReaderCacheClearScope?>(null) }

        if (showSizeDialog) {
            ReaderCacheSizeDialog(
                currentBytes = maxSizeBytes,
                onDismiss = { showSizeDialog = false },
                onConfirm = { value ->
                    preferences.maxSizeBytes.set(value)
                    scope.launch(Dispatchers.IO) {
                        repository.trim()
                        withContext(Dispatchers.Main) { refreshToken++ }
                    }
                    showSizeDialog = false
                },
            )
        }
        if (showRetentionDialog) {
            ReaderCacheRetentionDialog(
                currentDays = retentionDays,
                onDismiss = { showRetentionDialog = false },
                onConfirm = { value ->
                    preferences.retentionDays.set(value)
                    scope.launch(Dispatchers.IO) {
                        repository.trim()
                        withContext(Dispatchers.Main) { refreshToken++ }
                    }
                    showRetentionDialog = false
                },
            )
        }
        clearScope?.let { selectedScope ->
            ReaderCacheClearDialog(
                scope = selectedScope,
                stats = stats,
                onDismiss = { clearScope = null },
                onConfirm = {
                    clearScope = null
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { repository.clear(selectedScope) }
                        context.toast(
                            context.stringResource(
                                MR.strings.xyoye_reader_cache_clear_result,
                                result.entryCount,
                                formatBinarySize(result.bytes),
                            ),
                        )
                        refreshToken++
                    }
                },
            )
        }

        return listOf(
            overviewGroup(stats, maxSizeBytes),
            policyGroup(
                maxSizeBytes = maxSizeBytes,
                retentionDays = retentionDays,
                onSizeClick = { showSizeDialog = true },
                onRetentionClick = { showRetentionDialog = true },
            ),
            cleanupGroup(onClear = { clearScope = it }),
            advancedGroup(libraryPreferences),
            Preference.PreferenceItem.InfoPreference(
                stringResource(MR.strings.xyoye_reader_cache_system_notice),
            ),
        )
    }

    /** Create a capacity and retention policy group. */
    @Composable
    private fun overviewGroup(stats: ReaderCacheStats?, maxSizeBytes: Long): Preference.PreferenceGroup {
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.xyoye_reader_cache_overview),
            preferenceItems = listOf(
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(MR.strings.xyoye_reader_cache_overview),
                ) {
                    ReaderCacheOverview(stats, maxSizeBytes)
                },
            ),
        )
    }

    /** Create a capacity and retention policy group. */
    @Composable
    private fun policyGroup(
        maxSizeBytes: Long,
        retentionDays: Int,
        onSizeClick: () -> Unit,
        onRetentionClick: () -> Unit,
    ): Preference.PreferenceGroup {
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.xyoye_reader_cache_policy),
            preferenceItems = listOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.xyoye_reader_cache_size),
                    subtitle = formatBinarySize(maxSizeBytes),
                    onClick = onSizeClick,
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.xyoye_reader_cache_retention),
                    subtitle = retentionText(retentionDays),
                    onClick = onRetentionClick,
                ),
            ),
        )
    }

    /** Create cleanup groups categorized by expiration status and source. */
    @Composable
    private fun cleanupGroup(onClear: (ReaderCacheClearScope) -> Unit): Preference.PreferenceGroup {
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.xyoye_reader_cache_cleanup),
            preferenceItems = listOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.xyoye_reader_cache_clear_expired),
                    onClick = { onClear(ReaderCacheClearScope.EXPIRED) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.xyoye_reader_cache_clear_plugin),
                    onClick = { onClear(ReaderCacheClearScope.PLUGIN) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.xyoye_reader_cache_clear_third_party),
                    onClick = { onClear(ReaderCacheClearScope.THIRD_PARTY) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.xyoye_reader_cache_clear_all),
                    onClick = { onClear(ReaderCacheClearScope.ALL) },
                ),
            ),
        )
    }

    /** Create an advanced group that includes the option to initiate cleanup upstream. */
    @Composable
    private fun advancedGroup(libraryPreferences: LibraryPreferences): Preference.PreferenceGroup {
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.xyoye_reader_cache_advanced),
            preferenceItems = listOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = libraryPreferences.autoClearChapterCache,
                    title = stringResource(MR.strings.pref_auto_clear_chapter_cache),
                    subtitle = stringResource(MR.strings.xyoye_reader_cache_clear_on_launch_summary),
                ),
            ),
        )
    }
}

/**
 * Displays the total usage progress and the three types of cache usage.
 *
 * @param stats Current cache statistics.
 * @param maxSizeBytes User-configured capacity limit.
 */
@Composable
private fun ReaderCacheOverview(stats: ReaderCacheStats?, maxSizeBytes: Long) {
    val current = stats?.totalBytes ?: 0L
    BasePreferenceWidget(
        subcomponent = {
            Column(
                modifier = Modifier.padding(horizontal = PrefsHorizontalPadding),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                if (stats == null) {
                    Text(
                        text = stringResource(MR.strings.xyoye_reader_cache_calculating),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    return@Column
                }
                Text(
                    text = stringResource(
                        MR.strings.xyoye_reader_cache_used_of_limit,
                        formatBinarySize(current),
                        formatBinarySize(maxSizeBytes),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(
                    progress = {
                        if (maxSizeBytes > 0L) {
                            (current.toFloat() / maxSizeBytes).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(
                        MR.strings.xyoye_reader_cache_plugin_usage,
                        formatBinarySize(stats.pluginBytes),
                    ),
                    modifier = Modifier.secondaryItemAlpha(),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(
                        MR.strings.xyoye_reader_cache_third_party_usage,
                        formatBinarySize(stats.thirdPartyBytes),
                    ),
                    modifier = Modifier.secondaryItemAlpha(),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = stringResource(
                        MR.strings.xyoye_reader_cache_metadata_usage,
                        formatBinarySize(stats.metadataBytes),
                    ),
                    modifier = Modifier.secondaryItemAlpha(),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    )
}

/**
 * Adjust the disk cache capacity directly on the settings page.
 *
 * @param currentBytes Current capacity in bytes.
 * @param onDismiss Close pop-up callback.
 * @param onConfirm Execute the cleanup callback.
 */
@Composable
private fun ReaderCacheSizeDialog(
    currentBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    val presets = remember {
        listOf(256L, 512L, 1024L, 2048L, 5120L).map { it * MIB }
    }
    var selectedBytes by remember { mutableStateOf(currentBytes.takeIf { it in presets }) }
    var unit by remember {
        mutableStateOf(if (currentBytes % GIB == 0L) CacheSizeUnit.GIB else CacheSizeUnit.MIB)
    }
    var customText by remember {
        mutableStateOf((currentBytes / unit.bytes).coerceAtLeast(1L).toString())
    }
    val customBytes = customText.toLongOrNull()?.takeIf { value ->
        value <= ReaderCachePreferences.MAX_CACHE_SIZE_BYTES / unit.bytes
    }?.let { value -> value * unit.bytes }
    val result = selectedBytes ?: customBytes
    val valid = result != null && result in
        ReaderCachePreferences.MIN_CACHE_SIZE_BYTES..ReaderCachePreferences.MAX_CACHE_SIZE_BYTES

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.xyoye_reader_cache_size)) },
        text = {
            LazyColumn {
                presets.forEach { value ->
                    item {
                        ChoiceRow(
                            label = formatBinarySize(value),
                            selected = selectedBytes == value,
                            onClick = { selectedBytes = value },
                        )
                    }
                }
                item {
                    ChoiceRow(
                        label = stringResource(MR.strings.xyoye_reader_cache_custom),
                        selected = selectedBytes == null,
                        onClick = { selectedBytes = null },
                    )
                }
                if (selectedBytes == null) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                            OutlinedTextField(
                                value = customText,
                                onValueChange = { customText = it.filter(Char::isDigit) },
                                label = { Text(stringResource(MR.strings.xyoye_reader_cache_custom_size)) },
                                isError = customText.isNotEmpty() && !valid,
                                supportingText = {
                                    if (customText.isNotEmpty() && !valid) {
                                        Text(stringResource(MR.strings.xyoye_reader_cache_value_invalid))
                                    }
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                CacheSizeUnit.entries.forEachIndexed { index, item ->
                                    SegmentedButton(
                                        selected = unit == item,
                                        onClick = {
                                            unit = item
                                            selectedBytes = null
                                        },
                                        shape = SegmentedButtonDefaults.itemShape(index, CacheSizeUnit.entries.size),
                                    ) {
                                        Text(item.label)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { result?.let(onConfirm) }) {
                Text(stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

/**
 * Adjust the page cache retention time directly on the settings page.
 *
 * @param currentDays Current retention period in days; zero indicates no expiration.
 * @param onDismiss Close pop-up callback.
 * @param onConfirm Execute the cleanup callback.
 */
@Composable
private fun ReaderCacheRetentionDialog(
    currentDays: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val presets = remember { listOf(1, 3, 7, 30, 90, 180, 365, ReaderCachePreferences.NEVER_EXPIRE_DAYS) }
    var selectedDays by remember { mutableStateOf(currentDays.takeIf { it in presets }) }
    var customText by remember { mutableStateOf(currentDays.coerceAtLeast(1).toString()) }
    val customDays = customText.toIntOrNull()
    val result = selectedDays ?: customDays
    val valid = result == ReaderCachePreferences.NEVER_EXPIRE_DAYS ||
        (
            result != null && result in
                ReaderCachePreferences.MIN_CUSTOM_RETENTION_DAYS..ReaderCachePreferences.MAX_CUSTOM_RETENTION_DAYS
            )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.xyoye_reader_cache_retention)) },
        text = {
            LazyColumn {
                presets.forEach { days ->
                    item {
                        ChoiceRow(
                            label = retentionText(days),
                            selected = selectedDays == days,
                            onClick = { selectedDays = days },
                        )
                    }
                }
                item {
                    ChoiceRow(
                        label = stringResource(MR.strings.xyoye_reader_cache_custom),
                        selected = selectedDays == null,
                        onClick = { selectedDays = null },
                    )
                }
                if (selectedDays == null) {
                    item {
                        OutlinedTextField(
                            value = customText,
                            onValueChange = { customText = it.filter(Char::isDigit) },
                            label = { Text(stringResource(MR.strings.xyoye_reader_cache_custom_retention)) },
                            isError = customText.isNotEmpty() && !valid,
                            supportingText = {
                                if (customText.isNotEmpty() && !valid) {
                                    Text(stringResource(MR.strings.xyoye_reader_cache_value_invalid))
                                }
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { result?.let(onConfirm) }) {
                Text(stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

/**
 * Confirm category cleanup and display the currently estimated capacity involved.
 *
 * @param scope Scope of cleanup.
 * @param stats Current cache statistics.
 * @param onDismiss Close pop-up callback.
 * @param onConfirm Execute the cleanup callback.
 */
@Composable
private fun ReaderCacheClearDialog(
    scope: ReaderCacheClearScope,
    stats: ReaderCacheStats?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val bytes = when (scope) {
        ReaderCacheClearScope.PLUGIN -> stats?.let { it.pluginBytes + it.pluginMetadataBytes }
        ReaderCacheClearScope.THIRD_PARTY -> stats?.let { it.thirdPartyBytes + it.thirdPartyMetadataBytes }
        ReaderCacheClearScope.EXPIRED, ReaderCacheClearScope.ALL -> stats?.totalBytes
    } ?: 0L
    val scopeName = when (scope) {
        ReaderCacheClearScope.EXPIRED -> stringResource(MR.strings.xyoye_reader_cache_expired_scope)
        ReaderCacheClearScope.PLUGIN -> stringResource(MR.strings.xyoye_reader_cache_plugin_scope)
        ReaderCacheClearScope.THIRD_PARTY -> stringResource(MR.strings.xyoye_reader_cache_third_party_scope)
        ReaderCacheClearScope.ALL -> stringResource(MR.strings.xyoye_reader_cache_all_scope)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.xyoye_reader_cache_cleanup)) },
        text = {
            Text(
                if (scope == ReaderCacheClearScope.EXPIRED) {
                    stringResource(MR.strings.xyoye_reader_cache_clear_expired_confirm)
                } else {
                    stringResource(
                        MR.strings.xyoye_reader_cache_clear_confirm,
                        scopeName,
                        formatBinarySize(bytes),
                    )
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(MR.strings.action_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

/**
 * Displays the shared row style used by single-choice dialogs.
 *
 * @param scope Scope of cleanup.
 * @param scope Scope of cleanup.
 * @param onConfirm Execute the cleanup callback.
 */
@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text = label, modifier = Modifier.padding(start = 16.dp))
    }
}

/** Generate a user-friendly sliding expiration description based on the number of days set. */
@Composable
private fun retentionText(days: Int): String {
    return if (days == ReaderCachePreferences.NEVER_EXPIRE_DAYS) {
        stringResource(MR.strings.xyoye_reader_cache_never_expire)
    } else {
        stringResource(MR.strings.xyoye_reader_cache_retention_days, days)
    }
}

/** Format the reader cache size based on binary capacity units. */
private fun formatBinarySize(bytes: Long): String {
    val value = bytes.coerceAtLeast(0L)
    val (amount, unit) = when {
        value < KIB -> value.toDouble() to "B"
        value < MIB -> value.toDouble() / KIB to "KiB"
        value < GIB -> value.toDouble() / MIB to "MiB"
        else -> value.toDouble() / GIB to "GiB"
    }
    val formatter = NumberFormat.getNumberInstance().apply {
        maximumFractionDigits = 2
        minimumFractionDigits = 0
    }
    return "${formatter.format(amount)} $unit"
}

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Provides capacity, retention time, usage, and cleanup settings for the unified reader cache.
 */
private enum class CacheSizeUnit(val bytes: Long, val label: String) {
    // Mebibytes.
    MIB(MIB_BYTES, "MiB"),

    // Gibibytes.
    GIB(GIB_BYTES, "GiB"),
}

private const val MIB = 1024L * 1024
private const val GIB = 1024L * 1024 * 1024
private const val KIB = 1024L
private const val MIB_BYTES = MIB
private const val GIB_BYTES = GIB

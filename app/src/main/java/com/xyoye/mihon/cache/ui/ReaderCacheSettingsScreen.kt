package com.xyoye.mihon.cache.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.BaseSliderItem
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.secondaryItemAlpha
import java.text.NumberFormat
import kotlin.math.abs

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
        var pendingMaxSizeBytes by remember { mutableStateOf<Long?>(null) }
        var usageBeforeReduction by remember { mutableLongStateOf(0L) }
        var sizeSliderResetToken by remember { mutableIntStateOf(0) }
        var sizeCheckJob by remember { mutableStateOf<Job?>(null) }
        val applySize: (Long) -> Unit = { value ->
            // Capacity preferences trigger automatic cache eviction, so writes are only allowed when no cleanup is required or the user has confirmed.
            preferences.maxSizeBytes.set(value)
            scope.launch(Dispatchers.IO) {
                repository.trim()
                withContext(Dispatchers.Main) { refreshToken++ }
            }
        }
        pendingMaxSizeBytes?.let { target ->
            ReaderCacheCapacityReductionDialog(
                currentBytes = usageBeforeReduction,
                maxSizeBytes = target,
                onDismiss = {
                    pendingMaxSizeBytes = null
                    sizeSliderResetToken++
                },
                onConfirm = {
                    pendingMaxSizeBytes = null
                    applySize(target)
                },
            )
        }
        var clearScope by remember { mutableStateOf<ReaderCacheClearScope?>(null) }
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
            overviewGroup(
                stats = stats,
                maxSizeBytes = maxSizeBytes,
            ),
            policyGroup(
                maxSizeBytes = maxSizeBytes,
                retentionDays = retentionDays,
                sizeSliderResetToken = sizeSliderResetToken,
                onSizeChange = { value ->
                    // During continuous operations, only the last selection is processed to prevent slower, older queries from overriding new capacity decisions.
                    sizeCheckJob?.cancel()
                    if (value >= preferences.maxSizeBytes.get()) {
                        // Increasing the capacity will not trigger deletions caused by a reduction in capacity, and it can be saved immediately.
                        applySize(value)
                    } else {
                        // Use the latest usage assessment after release; do not rely on the overview snapshot from when the page was opened.
                        sizeCheckJob = scope.launch {
                            val currentStats = withContext(Dispatchers.IO) { repository.stats() }
                            if (currentStats.totalBytes > value) {
                                // Retain the original capacity first and do not trigger capacity eviction before confirmation.
                                usageBeforeReduction = currentStats.totalBytes
                                pendingMaxSizeBytes = value
                            } else {
                                // Save directly when the existing cache can fully fit within the new limit.
                                applySize(value)
                            }
                        }
                    }
                },
                onRetentionChange = { value ->
                    preferences.retentionDays.set(value)
                    scope.launch(Dispatchers.IO) {
                        repository.trim()
                        withContext(Dispatchers.Main) { refreshToken++ }
                    }
                },
            ),
            cleanupGroup(onClear = { clearScope = it }),
            advancedGroup(libraryPreferences),
            Preference.PreferenceItem.InfoPreference(
                stringResource(MR.strings.xyoye_reader_cache_system_notice),
            ),
        )
    }

    /**
     * Create a cache usage overview group.
     *
     * @param stats Current cache statistics.
     * @param maxSizeBytes User-configured capacity limit.
     * @return Cache overview group.
     */
    @Composable
    private fun overviewGroup(
        stats: ReaderCacheStats?,
        maxSizeBytes: Long,
    ): Preference.PreferenceGroup {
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
        sizeSliderResetToken: Int,
        onSizeChange: (Long) -> Unit,
        onRetentionChange: (Int) -> Unit,
    ): Preference.PreferenceGroup {
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.xyoye_reader_cache_policy),
            preferenceItems = listOf(
                Preference.PreferenceItem.CustomPreference(title = "") {
                    ReaderCacheSizeSlider(
                        currentBytes = maxSizeBytes,
                        resetToken = sizeSliderResetToken,
                        onValueChange = onSizeChange,
                    )
                },
                Preference.PreferenceItem.CustomPreference(title = "") {
                    ReaderCacheRetentionSlider(
                        currentDays = retentionDays,
                        onValueChange = onRetentionChange,
                    )
                },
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
                        MR.strings.xyoye_reader_cache_page_usage,
                        formatBinarySize(stats.pageBytes),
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
 * @param resetToken When capacity reduction is canceled, restore to the saved level marker.
 * @param onValueChange Capacity change callback.
 */
@Composable
private fun ReaderCacheSizeSlider(
    currentBytes: Long,
    resetToken: Int,
    onValueChange: (Long) -> Unit,
) {
    val currentIndex = CACHE_SIZE_OPTIONS_BYTES.indices.minByOrNull { index ->
        abs(CACHE_SIZE_OPTIONS_BYTES[index] - currentBytes)
    } ?: 0
    var index by remember(currentIndex, resetToken) { mutableIntStateOf(currentIndex) }
    BaseSliderItem(
        value = index,
        valueRange = 0..CACHE_SIZE_OPTIONS_BYTES.lastIndex,
        title = stringResource(MR.strings.xyoye_reader_cache_size),
        valueString = formatBinarySize(CACHE_SIZE_OPTIONS_BYTES[index]),
        onChange = { index = it },
        onValueChangeFinished = {
            // Only the value is previewed during the dragging process. The policy is not submitted until the mouse button is released to avoid premature cache clearing at low-capacity levels.
            if (index != currentIndex) onValueChange(CACHE_SIZE_OPTIONS_BYTES[index])
        },
        titleStyle = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/**
 * Adjust the page cache retention time directly on the settings page.
 *
 * @param currentDays Current retention period in days; zero indicates no expiration.
 * @param onValueChange Retention time change callback.
 */
@Composable
private fun ReaderCacheRetentionSlider(
    currentDays: Int,
    onValueChange: (Int) -> Unit,
) {
    val currentIndex = CACHE_RETENTION_OPTIONS_DAYS.indices.minByOrNull { index ->
        abs(CACHE_RETENTION_OPTIONS_DAYS[index] - currentDays)
    } ?: 0
    var index by remember(currentIndex) { mutableIntStateOf(currentIndex) }
    BaseSliderItem(
        value = index,
        valueRange = 0..CACHE_RETENTION_OPTIONS_DAYS.lastIndex,
        title = stringResource(MR.strings.xyoye_reader_cache_retention),
        valueString = retentionText(CACHE_RETENTION_OPTIONS_DAYS[index]),
        onChange = { index = it },
        onValueChangeFinished = {
            // Only apply the retention time confirmed at the end of the gesture.
            if (index != currentIndex) onValueChange(CACHE_RETENTION_OPTIONS_DAYS[index])
        },
        titleStyle = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/**
 * When reducing the capacity will cause existing content to be discarded, confirmation is requested before writing the preference.
 *
 * @param currentBytes Current active cache usage, including pages and metadata.
 * @param maxSizeBytes The new capacity limit selected by the user.
 * @param onDismiss Callback to cancel the change and restore the original capacity.
 * @param onConfirm Callback to save and perform eviction based on the new capacity.
 */
@Composable
private fun ReaderCacheCapacityReductionDialog(
    currentBytes: Long,
    maxSizeBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.xyoye_reader_cache_reduce_size_title)) },
        text = {
            Text(
                stringResource(
                    MR.strings.xyoye_reader_cache_reduce_size_confirm,
                    formatBinarySize(currentBytes),
                    formatBinarySize(maxSizeBytes),
                    formatBinarySize((currentBytes - maxSizeBytes).coerceAtLeast(0L)),
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(MR.strings.xyoye_reader_cache_reduce_size_action))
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
        ReaderCacheClearScope.EXPIRED, ReaderCacheClearScope.ALL -> stats?.totalBytes
    } ?: 0L
    val scopeName = when (scope) {
        ReaderCacheClearScope.EXPIRED -> stringResource(MR.strings.xyoye_reader_cache_expired_scope)
        ReaderCacheClearScope.ALL -> stringResource(MR.strings.xyoye_reader_cache_all_scope)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (scope == ReaderCacheClearScope.EXPIRED) {
                        MR.strings.xyoye_reader_cache_clear_expired
                    } else {
                        MR.strings.xyoye_reader_cache_clear_all
                    },
                ),
            )
        },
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
            TextButton(onClick = onConfirm) { Text(stringResource(MR.strings.xyoye_reader_cache_clear_action)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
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

private const val MIB = 1024L * 1024
private const val GIB = 1024L * 1024 * 1024
private const val KIB = 1024L

private val CACHE_SIZE_OPTIONS_BYTES = listOf(
    500L * MIB,
    1L * GIB,
    3L * GIB,
    5L * GIB,
    10L * GIB,
    25L * GIB,
    50L * GIB,
)

private val CACHE_RETENTION_OPTIONS_DAYS = listOf(0, 1, 3, 7, 30, 180, 360)

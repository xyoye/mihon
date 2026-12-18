package com.xyoye.mihon.thirdparty.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults.rememberTooltipPositionProvider
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import com.xyoye.mihon.thirdparty.content.ThirdPartySourceRefreshState
import eu.kanade.presentation.components.DropdownMenu
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Cloud
import mihon.icons.materialsymbols.rounded.Error
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.IconButtonTokens
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.secondaryItemAlpha

/**
 * Displays a chapter's third-party source state and opens its third-party actions.
 * The visual style follows `CloudSyncIcon` from mihon_img_upscale; chapter rows use only the default and complete variants.
 *
 * @param matched Whether the chapter exists in any enabled third-party source.
 * @param syncing Whether the chapter is being synchronized to third-party sources.
 * @param syncProgress Aggregate synchronization progress, or null while queued or temporarily indeterminate.
 * @param enabled Whether user interaction is enabled.
 * @param onOpenClick Opens the chapter from a third-party source.
 * @param onSyncClick Opens synchronization to third-party sources.
 * @param onDiagnoseClick Opens chapter-source diagnostics.
 * @param modifier Layout modifier.
 */
@Composable
fun ThirdPartyChapterCloudIcon(
    matched: Boolean,
    syncing: Boolean,
    syncProgress: Float?,
    enabled: Boolean,
    onOpenClick: () -> Unit,
    onSyncClick: () -> Unit,
    onDiagnoseClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isMenuExpanded by remember { mutableStateOf(false) }
    val description = stringResource(
        if (syncing) {
            MR.strings.xyoye_third_party_chapter_syncing
        } else {
            MR.strings.xyoye_third_party_chapter_actions
        },
    )
    val openText = stringResource(MR.strings.xyoye_open_from_third_party_sources)
    val syncText = stringResource(MR.strings.xyoye_sync_to_third_party)
    val diagnoseText = stringResource(MR.strings.xyoye_chapter_source_diagnostic)
    Box(
        modifier = modifier
            .size(IconButtonTokens.StateLayerSize)
            .clickable(
                enabled = enabled && !syncing,
                role = Role.Button,
                interactionSource = null,
                indication = ripple(
                    bounded = false,
                    radius = IconButtonTokens.StateLayerSize / 2,
                ),
                onClick = { isMenuExpanded = true },
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        ThirdPartyCloudStatusIcon(
            state = when {
                syncing -> ThirdPartySourceRefreshState.REFRESHING
                matched -> ThirdPartySourceRefreshState.COMPLETE
                else -> ThirdPartySourceRefreshState.NOT_REFRESHED
            },
            progress = syncProgress.takeIf { syncing },
            modifier = if (matched || syncing) Modifier else Modifier.secondaryItemAlpha(),
        )
        DropdownMenu(expanded = isMenuExpanded, onDismissRequest = { isMenuExpanded = false }) {
            DropdownMenuItem(
                text = { Text(openText) },
                onClick = {
                    isMenuExpanded = false
                    onOpenClick()
                },
            )
            DropdownMenuItem(
                text = { Text(syncText) },
                onClick = {
                    isMenuExpanded = false
                    onSyncClick()
                },
            )
            DropdownMenuItem(
                text = { Text(diagnoseText) },
                onClick = {
                    isMenuExpanded = false
                    onDiagnoseClick()
                },
            )
        }
    }
}

/**
 * Displays the title-bar third-party refresh action with refresh, cancel, and retry semantics derived from state.
 *
 * @param state Current refresh state.
 * @param coverage Synchronization coverage of current manga chapters.
 * @param onClick Refresh or cancellation action.
 * @param modifier Layout modifier.
 */
@Composable
fun ThirdPartySourceRefreshAction(
    state: ThirdPartySourceRefreshState,
    coverage: ThirdPartyMangaSyncCoverage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(
        when (state) {
            ThirdPartySourceRefreshState.NOT_REFRESHED -> MR.strings.xyoye_refresh_third_party_sources
            ThirdPartySourceRefreshState.REFRESHING -> MR.strings.xyoye_cancel_third_party_source_refresh
            ThirdPartySourceRefreshState.FAILED -> MR.strings.xyoye_retry_third_party_source_refresh
            ThirdPartySourceRefreshState.COMPLETE -> MR.strings.xyoye_refresh_third_party_sources_again
        },
    )
    TooltipBox(
        positionProvider = rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = {
            PlainTooltip {
                Text(description)
            }
        },
        state = rememberTooltipState(),
        focusable = false,
        modifier = modifier,
    ) {
        IconButton(onClick = onClick) {
            ThirdPartyMangaCloudIcon(
                coverage = coverage,
                refresh = state,
                modifier = Modifier.semantics {
                    contentDescription = description
                },
            )
        }
    }
}

/**
 * Draws the shared manga-level cloud icon, showing chapter coverage when idle and refresh feedback while active or failed.
 *
 * @param coverage Current manga chapter synchronization coverage.
 * @param refresh Current directory-refresh state; the default is used when the library has no refresh action.
 * @param modifier Layout modifier.
 * @param compact Whether to use compact library-badge dimensions; details and chapter actions keep their standard size.
 */
@Composable
internal fun ThirdPartyMangaCloudIcon(
    coverage: ThirdPartyMangaSyncCoverage,
    refresh: ThirdPartySourceRefreshState = ThirdPartySourceRefreshState.NOT_REFRESHED,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val visual = ThirdPartyMangaCloudState.from(coverage, refresh)
    ThirdPartyCloudStatusIcon(
        state = visual.icon,
        progress = visual.progress,
        scale = if (compact) 0.6f else 1f,
        modifier = if (visual.icon == ThirdPartySourceRefreshState.NOT_REFRESHED) {
            // Unmatched chapter rows use the low-emphasis style.
            modifier.secondaryItemAlpha()
        } else {
            // Progress, completion, and refresh feedback retain their emphasized colors.
            modifier
        },
    )
}

/**
 * Draws a third-party cloud icon with an optional loading, failure, or completion badge.
 *
 * @param state Current icon state.
 * @param progress Progress value, or null for indeterminate animation.
 * @param modifier Layout modifier.
 * @param scale Shared icon and badge scale; compact library badges retain spacing around the circular background.
 */
@Composable
private fun ThirdPartyCloudStatusIcon(
    state: ThirdPartySourceRefreshState,
    progress: Float? = null,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
) {
    val colors = MaterialTheme.colorScheme
    val animatedProgress by animateFloatAsState(
        targetValue = progress?.coerceIn(0f, 1f) ?: 0f,
        label = "thirdPartySyncProgress",
    )
    Box(modifier.size(width = 25.dp * scale, height = 24.dp * scale)) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Cloud,
            contentDescription = null,
            modifier = Modifier.align(Alignment.TopStart).size(22.dp * scale),
            tint = colors.onSurfaceVariant,
        )
        if (state != ThirdPartySourceRefreshState.NOT_REFRESHED) {
            val badgeBackground = when (state) {
                ThirdPartySourceRefreshState.REFRESHING -> colors.primary
                ThirdPartySourceRefreshState.FAILED -> colors.error
                ThirdPartySourceRefreshState.COMPLETE -> colors.tertiary
                ThirdPartySourceRefreshState.NOT_REFRESHED -> colors.surface
            }
            val badgeTint = when (state) {
                ThirdPartySourceRefreshState.REFRESHING -> colors.onPrimary
                ThirdPartySourceRefreshState.FAILED -> colors.onError
                ThirdPartySourceRefreshState.COMPLETE -> colors.onTertiary
                ThirdPartySourceRefreshState.NOT_REFRESHED -> colors.onSurface
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(14.dp * scale)
                    .background(badgeBackground, CircleShape)
                    .border(1.dp * scale, colors.surface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                when (state) {
                    ThirdPartySourceRefreshState.REFRESHING -> {
                        // Queued work has no measurable progress, so keep the loading badge indeterminate.
                        if (progress == null) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(9.dp * scale),
                                color = badgeTint,
                                strokeWidth = 1.5.dp * scale,
                            )
                        } else {
                            CircularProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.size(9.dp * scale),
                                color = badgeTint,
                                trackColor = badgeTint.copy(alpha = 0f),
                                strokeWidth = 1.5.dp * scale,
                            )
                        }
                    }
                    ThirdPartySourceRefreshState.FAILED -> Icon(
                        imageVector = MaterialSymbols.Rounded.Error,
                        contentDescription = null,
                        modifier = Modifier.size(11.dp * scale),
                        tint = badgeTint,
                    )
                    ThirdPartySourceRefreshState.COMPLETE -> Icon(
                        imageVector = MaterialSymbols.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(11.dp * scale),
                        tint = badgeTint,
                    )
                    ThirdPartySourceRefreshState.NOT_REFRESHED -> Unit
                }
            }
        }
    }
}

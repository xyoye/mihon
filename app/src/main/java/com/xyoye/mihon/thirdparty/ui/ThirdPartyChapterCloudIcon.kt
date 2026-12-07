package com.xyoye.mihon.thirdparty.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.ArrowUpward
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Cloud
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.IconButtonTokens
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Displays a chapter's third-party source state and opens its third-party actions.
 * The visual style follows `CloudSyncIcon` from mihon_img_upscale; chapter rows use only the default and complete variants.
 *
 * @param matched Whether the chapter exists in any enabled third-party source.
 * @param enabled Whether user interaction is enabled.
 * @param onClick Refresh or cancellation action.
 * @param modifier Layout modifier.
 */
@Composable
fun ThirdPartyChapterCloudIcon(
    matched: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val description = stringResource(
        if (matched) {
            MR.strings.xyoye_third_party_chapter_available
        } else {
            MR.strings.xyoye_open_from_third_party_sources
        },
    )
    Box(
        modifier = modifier
            .size(IconButtonTokens.StateLayerSize)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                indication = ripple(),
                interactionSource = null,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 25.dp, height = 24.dp)) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Cloud,
                contentDescription = null,
                modifier = Modifier.align(Alignment.TopStart).size(22.dp),
                tint = colors.onSurfaceVariant,
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(14.dp)
                    .background(
                        color = if (matched) colors.tertiary else colors.secondary,
                        shape = CircleShape,
                    )
                    .border(1.dp, colors.surface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (matched) MaterialSymbols.Rounded.Check else MaterialSymbols.Rounded.ArrowUpward,
                    contentDescription = null,
                    modifier = Modifier.size(11.dp),
                    tint = if (matched) colors.onTertiary else colors.onSecondary,
                )
            }
        }
    }
}

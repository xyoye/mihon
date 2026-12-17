package com.xyoye.mihon.cache.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotatorConfig
import eu.kanade.presentation.manga.components.DotSeparatorText
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.manga.components.MarkdownRender
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.source.model.SManga
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.AttachMoney
import mihon.icons.materialsymbols.rounded.Block
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.rounded.Info
import mihon.icons.materialsymbols.rounded.Person
import mihon.icons.materialsymbols.rounded.Schedule
import mihon.icons.materialsymbols.rounded.Storage
import mihon.icons.materialsymbols.roundedfilled.Pause
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.SECONDARY_ALPHA
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.clickableNoIndication
import tachiyomi.presentation.core.util.secondaryItemAlpha
import tachiyomi.presentation.core.util.selectedBackground
import kotlin.math.roundToInt

/**
 * Independently render the cover and title of the cached manga. For size and background effects, refer to the upstream MangaInfoHeader.kt.
 *
 * @param coverData Cached cover data supported by the image loader.
 * @param title Cached manga title.
 * @param author The author recorded in the manga snapshot. If missing, "Unknown author" is displayed.
 * @param status Publication status recorded in the manga snapshot.
 * @param sourceLabel The source name recorded in the manga snapshot.
 * @param isTabletUi Whether to use a tablet layout with the cover at the top and the title at the bottom.
 * @param onTitleClick Tap the title to perform a global search using the manga title.
 * @param onTitleLongClick Long-press the title to copy the manga's name.
 * @param modifier Modifier for the cover title area.
 * @param appBarPadding Content space reserved for the title bar that overlays the background.
 */
@Composable
internal fun ReaderCachedMangaHeader(
    coverData: Any?,
    title: String,
    author: String?,
    status: Long,
    sourceLabel: String?,
    isTabletUi: Boolean,
    onTitleClick: () -> Unit,
    onTitleLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    appBarPadding: Dp = 0.dp,
) {
    Box(modifier = modifier) {
        val gradientColors = listOf(
            Color.Transparent,
            MaterialTheme.colorScheme.background,
        )
        AsyncImage(
            model = coverData,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .drawWithContent {
                    drawContent()
                    drawRect(brush = Brush.verticalGradient(gradientColors))
                }
                .blur(4.dp)
                .alpha(0.2f),
        )
        if (isTabletUi) {
            // Use the cover aspect ratio and centered information layout from the upstream tablet details.
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = appBarPadding + 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MangaCover.Book(
                    data = coverData,
                    modifier = Modifier.fillMaxWidth(0.65f),
                    contentDescription = stringResource(MR.strings.manga_cover),
                )
                Spacer(modifier = Modifier.height(16.dp))
                ReaderCachedMangaTitle(
                    title = title,
                    author = author,
                    status = status,
                    sourceLabel = sourceLabel,
                    centered = true,
                    onTitleClick = onTitleClick,
                    onTitleLongClick = onTitleLongClick,
                )
            }
        } else {
            // Use the 100dp cover and 16dp information spacing from the upstream mobile details.
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = appBarPadding + 16.dp, end = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MangaCover.Book(
                    data = coverData,
                    modifier = Modifier.sizeIn(maxWidth = 100.dp).align(Alignment.Top),
                    contentDescription = stringResource(MR.strings.manga_cover),
                )
                ReaderCachedMangaTitle(
                    title = title,
                    author = author,
                    status = status,
                    sourceLabel = sourceLabel,
                    centered = false,
                    onTitleClick = onTitleClick,
                    onTitleLongClick = onTitleLongClick,
                )
            }
        }
    }
}

/**
 * Display snapshot information according to the font size, icons, and spacing of the upstream details, and provide title search and copy functions.
 *
 * @param title Manga title.
 * @param author The author in the snapshot. "Unknown author" is displayed when the author is missing or blank.
 * @param status Publication status in the snapshot.
 * @param sourceLabel Source name in the snapshot.
 * @param centered Whether to use the centered layout of the tablet details.
 * @param onTitleClick Title search callback.
 * @param onTitleLongClick Title copy callback.
 */
@Composable
private fun ReaderCachedMangaTitle(
    title: String,
    author: String?,
    status: Long,
    sourceLabel: String?,
    centered: Boolean,
    onTitleClick: () -> Unit,
    onTitleLongClick: () -> Unit,
) {
    Column(
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(if (centered) 0.dp else 2.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.clickableNoIndication(
                onClick = onTitleClick,
                onLongClick = onTitleLongClick,
            ),
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.secondaryItemAlpha(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Person,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = author?.takeIf(String::isNotBlank) ?: stringResource(MR.strings.unknown_author),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        ReaderCachedMangaStatus(status, sourceLabel)
    }
}

/**
 * Use the upstream status icon and text to display the publication status and source of the snapshot record.
 *
 * @param status Publication status as defined by the source.
 * @param sourceLabel The name of the source when the snapshot was written. If missing, "Unknown source" is displayed.
 */
@Composable
private fun ReaderCachedMangaStatus(status: Long, sourceLabel: String?) {
    val (icon, label) = when (status) {
        // The clock icon is used for ongoing series.
        SManga.ONGOING.toLong() -> MaterialSymbols.Rounded.Schedule to MR.strings.ongoing
        // The double check icon is used for "Completed."
        SManga.COMPLETED.toLong() -> MaterialSymbols.Rounded.DoneAll to MR.strings.completed
        // The authorized icon is used for "Authorized and Paid."
        SManga.LICENSED.toLong() -> MaterialSymbols.Rounded.AttachMoney to MR.strings.licensed
        // Publication ended uses the single checkmark icon.
        SManga.PUBLISHING_FINISHED.toLong() -> MaterialSymbols.Rounded.Check to MR.strings.publishing_finished
        // "Canceled" uses the "Closed" icon.
        SManga.CANCELLED.toLong() -> MaterialSymbols.Rounded.Close to MR.strings.cancelled
        // The pause icon is used for "Hiatus."
        SManga.ON_HIATUS.toLong() -> MaterialSymbols.RoundedFilled.Pause to MR.strings.on_hiatus
        // When there is no status snapshot, "Unknown" is clearly displayed, and the database is not read for inference.
        else -> MaterialSymbols.Rounded.Block to MR.strings.unknown
    }
    Row(modifier = Modifier.secondaryItemAlpha(), verticalAlignment = Alignment.CenterVertically) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.padding(end = 4.dp).size(16.dp))
        ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
            Text(text = stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
            DotSeparatorText()
            Text(
                text = sourceLabel?.takeIf(String::isNotBlank)
                    ?: stringResource(MR.strings.xyoye_reader_cache_unknown_source),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Render an independent action bar for the cached page, allowing only the opening of details for manga that are currently still on the library.
 *
 * @param inLibrary Whether there is a current favorite record.
 * @param cacheSize The cached text size of the current manga, aggregated across all sources.
 * @param lastRead Formatted last read time or no record prompt.
 * @param onOpenManga Callback to open the details of the associated manga.
 */
@Composable
internal fun ReaderCachedMangaActionRow(
    inLibrary: Boolean,
    cacheSize: String,
    lastRead: String,
    onOpenManga: () -> Unit,
) {
    val defaultColor = MaterialTheme.colorScheme.onSurface.copy(alpha = DISABLED_ALPHA)
    val color = if (inLibrary) {
        // The details entry point that can be navigated to uses the accent color of the upstream "added to favorites" action.
        MaterialTheme.colorScheme.primary
    } else {
        // The cache can exist independently. The "not favorited" status is for informational purposes only and does not create an invalid link.
        defaultColor
    }
    Row(modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp)) {
        ReaderCachedMangaAction(
            title = stringResource(
                if (inLibrary) {
                    MR.strings.xyoye_reader_cache_manga_details
                } else {
                    MR.strings.xyoye_reader_cache_not_in_library
                },
            ),
            icon = if (inLibrary) MaterialSymbols.Rounded.Info else MaterialSymbols.Rounded.Favorite,
            color = color,
            enabled = inLibrary,
            onClick = onOpenManga,
        )
        ReaderCachedMangaAction(
            title = cacheSize,
            icon = MaterialSymbols.Rounded.Storage,
            color = defaultColor,
            iconDescription = stringResource(MR.strings.xyoye_reader_cache_sort_size),
        )
        ReaderCachedMangaAction(
            title = lastRead,
            icon = MaterialSymbols.Rounded.Schedule,
            color = defaultColor,
            iconDescription = stringResource(MR.strings.action_sort_last_read),
        )
    }
}

/**
 * Draw icons and text according to the size of the upstream action button. The display item uses a truly disabled button.
 *
 * @param title Action name or data to be displayed.
 * @param icon Normalized action icon for the item.
 * @param color Icon and text color.
 * @param iconDescription Accessibility description added for numerical display items.
 * @param enabled Whether to allow clicking; by default, only displayed.
 * @param onClick Click callback for interactive items.
 */
@Composable
private fun RowScope.ReaderCachedMangaAction(
    title: String,
    icon: ImageVector,
    color: Color,
    iconDescription: String? = null,
    enabled: Boolean = false,
    onClick: () -> Unit = {},
) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = icon,
                contentDescription = iconDescription,
                tint = color,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = title, color = color, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
    }
}

/**
 * Independently reproduces the three-line collapsible area, gradient, and expand arrow of the upstream summary. "No summary" is displayed when the body text is missing.
 *
 * @param description The actual manga description in the snapshot.
 * @param expanded Whether the summary has been expanded.
 * @param onToggle Toggle the expanded state. The state is saved by the page for cross-source toggling and navigation back.
 */
@Composable
internal fun ReaderCachedMangaDescription(description: String?, expanded: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val loadImages = remember { context.appGraph.uiPreferences.imagesInDescription.get() }
    val annotator = remember { markdownAnnotator(config = markdownAnnotatorConfig(eolAsNewLine = true)) }
    val progress by animateFloatAsState(targetValue = if (expanded) 1f else 0f, label = "cache-description")
    Layout(
        modifier = Modifier
            .padding(top = 8.dp, start = 16.dp, end = 16.dp)
            .clickableNoIndication(onClick = onToggle)
            .clipToBounds(),
        contents = listOf(
            {
                // Consistent with the upstream, the collapsed state reserves a height of three lines, and the expand entry is retained even if there is no summary.
                Text(text = "\n\n", style = MaterialTheme.typography.bodyMedium)
            },
            {
                SelectionContainer {
                    MarkdownRender(
                        content = description?.takeIf(String::isNotBlank)
                            ?: stringResource(MR.strings.description_placeholder),
                        modifier = Modifier.secondaryItemAlpha(),
                        annotator = annotator,
                        loadImages = loadImages,
                    )
                }
            },
            {
                val colors = listOf(Color.Transparent, MaterialTheme.colorScheme.background)
                Box(
                    modifier = Modifier.background(Brush.verticalGradient(colors)),
                    contentAlignment = Alignment.Center,
                ) {
                    val caret = AnimatedImageVector.animatedVectorResource(R.drawable.animated_caret_flip)
                    Icon(
                        painter = rememberAnimatedVectorPainter(caret, !expanded),
                        contentDescription = stringResource(
                            if (expanded) MR.strings.manga_info_collapse else MR.strings.manga_info_expand,
                        ),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.background(Brush.radialGradient(colors.asReversed())),
                    )
                }
            },
        ),
    ) { (collapsed, description, scrim), constraints ->
        val collapsedHeight = collapsed.single().measure(constraints).height
        val descriptionPlaceable = description.single().measure(constraints)
        val scrimHeight = 24.dp.roundToPx()
        val scrimPlaceable = scrim.single().measure(Constraints.fixed(constraints.maxWidth, scrimHeight))
        // After expanding the short summary, it collapses based on the actual height of the text plus the height of the arrow, consistent with the behavior of the short summary in the upstream.
        val heightDelta = descriptionPlaceable.height + scrimHeight - collapsedHeight
        val currentHeight = collapsedHeight + (heightDelta * progress).roundToInt()
        layout(constraints.maxWidth, currentHeight) {
            descriptionPlaceable.place(0, 0)
            scrimPlaceable.place(0, currentHeight - scrimHeight)
        }
    }
}

/**
 * Cached chapter rows are rendered separately. The layout follows the upstream MangaChapterListItem.kt and does not involve network operations.
 *
 * @param title Chapter name of the current source.
 * @param summary Description of the number of cached pages and the amount of space they take up.
 * @param selected Whether in batch selection mode.
 * @param onClick Callback for normal reading or switching selection.
 * @param onLongClick Callback for long-pressing to select a chapter.
 * @param modifier Modifier for chapter rows.
 */
@Composable
internal fun ReaderCachedChapterItem(
    title: String,
    summary: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .selectedBackground(selected)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current.copy(alpha = SECONDARY_ALPHA),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

package com.xyoye.mihon.cache.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.core.graphics.drawable.toBitmap
import coil3.Image
import coil3.asDrawable
import com.xyoye.mihon.cache.ReaderCacheRepository
import com.xyoye.mihon.cache.ReaderCacheVariantKind
import com.xyoye.mihon.cache.ReaderCachedMangaSummary
import com.xyoye.mihon.cache.ReaderCachedSourceSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.stringResource
import java.io.ByteArrayOutputStream
import java.text.NumberFormat
import kotlin.time.Instant
import tachiyomi.domain.manga.model.MangaCover as MangaCoverModel

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/12
 * desc  : Combines cached manga snapshots with current library state and existing reading history for display.
 */
internal data class CachedMangaItem(
    // Cache summary.
    val summary: ReaderCachedMangaSummary,
    // The name of the manga in the cached snapshot.
    val mangaTitle: String,
    // Prioritize the use of the unified cache body; if it is missing, use the cover image URL from the snapshot.
    val coverData: Any?,
    // Whether the image needs to be added to the unified cache after it has been successfully loaded.
    val shouldPersistLoadedCover: Boolean,
    // The ID of the manga that is still on the library. The collection status is not determined based on a potentially outdated cached snapshot.
    val libraryMangaId: Long?,
    // The most recent reading time of the same logical manga in the current reading history.
    val lastReadAt: Instant?,
)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/15
 * desc  : Indicates a single cache source and its list of readable chapters.
 */
internal data class CachedSourceTab(
    // Whether the cache comes from a plugin source or a third-party source.
    val variantKind: ReaderCacheVariantKind,
    // Plugin source or third-party instance primary key.
    val sourceKey: String,
    // Snapshot of the most recently saved source name.
    val sourceLabel: String?,
    // Chapters under the current source that contain at least one page of text.
    val chapters: List<CachedSourceChapterItem>,
)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/15
 * desc  : Associates the logical chapter ID with the cache summary of a single source.
 */
internal data class CachedSourceChapterItem(
    // Stable identity of the logical chapter.
    val chapterId: String,
    // The chapter name preferred by the current source.
    val displayName: String,
    // Cache summary of the current source.
    val summary: ReaderCachedSourceSummary,
)

/**
 * Reads manga metadata from the cached snapshot and queries the database only for current library state and reading history.
 *
 * @param context Application context.
 * @param repository Unified cache repository.
 * @param mangaIdentity Optional manga ID. The details page only reads the summary of the current manga.
 * @return Cached manga that can be displayed.
 */
internal suspend fun loadCachedManga(
    context: Context,
    repository: ReaderCacheRepository,
    mangaIdentity: String? = null,
): List<CachedMangaItem> {
    val graph = context.appGraph
    val knownManga = (
        graph.getFavorites.await() +
            graph.mangaRepository.getReadMangaNotInLibrary()
        ).distinctBy { manga -> manga.id }
    val knownMangaByIdentity = buildMap {
        knownManga.forEach { manga ->
            // Manga on the library are located at the top of the list. When there are multiple database records for the same logical manga, the library record is prioritized.
            putIfAbsent(repository.mangaIdentity(manga.title), manga)
        }
    }
    val summaries = if (mangaIdentity == null) {
        // The management home page lists all readable manga.
        repository.listCachedManga()
    } else {
        // The details page does not need to scan the cache indexes of other manga.
        listOfNotNull(repository.getCachedManga(mangaIdentity))
    }
    val lastReadAt = if (mangaIdentity != null) {
        // Reading history is only displayed on the details page. For manga with the same name across different plugins, the most recent record is used, and the management list does not perform additional history queries.
        val mangaIds = knownManga.filter { manga -> repository.mangaIdentity(manga.title) == mangaIdentity }
            .map { manga -> manga.id }
        graph.historyRepository.getHistoryByMangaIds(mangaIds).values
            .flatten()
            .mapNotNull { history -> history.readAt }
            .maxOrNull()
    } else {
        // The cache management list does not use the last read time.
        null
    }
    return summaries.map { summary ->
        val databaseManga = knownMangaByIdentity[summary.identity]
        val mangaTitle = summary.title
        val cachedCover = repository.readMangaCover(mangaTitle)
        CachedMangaItem(
            summary = summary,
            mangaTitle = mangaTitle,
            coverData = cachedCover ?: summary.sourceId?.let { sourceId ->
                MangaCoverModel(
                    mangaId = summary.originMangaId ?: CACHE_COVER_MANGA_ID,
                    sourceId = sourceId,
                    isMangaFavorite = false,
                    url = summary.thumbnailUrl,
                    lastModified = null,
                )
            },
            shouldPersistLoadedCover = cachedCover == null,
            libraryMangaId = databaseManga?.takeIf { manga -> manga.favorite }?.id,
            lastReadAt = lastReadAt,
        )
    }
}

/**
 * Converts a cover obtained by the image loader to static WebP and writes it to the unified reader cache.
 *
 * @param context Application context.
 * @param repository Unified cache repository.
 * @param mangaTitle Manga title.
 * @param image Cover returned by the image loader.
 * @return Returns true when the cover is successfully written.
 */
internal suspend fun persistLoadedCover(
    context: Context,
    repository: ReaderCacheRepository,
    mangaTitle: String,
    image: Image,
): Boolean = withContext(Dispatchers.Default) {
    val encodedCover = ByteArrayOutputStream().use { output ->
        val bitmap = image.asDrawable(context.resources).toBitmap()
        @Suppress("DEPRECATION")
        if (!bitmap.compress(Bitmap.CompressFormat.WEBP, COVER_COMPRESSION_QUALITY, output)) {
            return@withContext false
        }
        output.toByteArray()
    }
    withContext(Dispatchers.IO) {
        encodedCover.inputStream().use { input -> repository.putMangaCover(mangaTitle, input) }
    }
}

/**
 * Organize cached manga chapters by source.
 *
 * @param repository Unified cache repository.
 * @param mangaIdentity Normalize manga identity.
 * @return Sources and chapters that can be displayed as tabs.
 */
internal suspend fun loadCachedSources(
    repository: ReaderCacheRepository,
    mangaIdentity: String,
): List<CachedSourceTab> {
    val summary = repository.getCachedManga(mangaIdentity) ?: return emptyList()
    val sourceChapters = summary.chapters
        .flatMap { chapter ->
            chapter.sources.map { source ->
                CachedSourceChapterItem(
                    chapterId = chapter.id,
                    displayName = source.chapterName
                        ?.takeIf(String::isNotBlank)
                        ?: chapter.names.minByOrNull(String::length).orEmpty(),
                    summary = source,
                )
            }
        }
    // Logical chapters from the same source are merged into a single tab, using the most recently written name snapshot within the source.
    return sourceChapters
        .groupBy { item -> item.summary.variantKind to item.summary.sourceKey }
        .map { (sourceIdentity, chapters) ->
            val latestSourceLabel = chapters
                .sortedByDescending { item -> item.summary.updatedAtMillis }
                .firstNotNullOfOrNull { item -> item.summary.sourceLabel }
            CachedSourceTab(
                variantKind = sourceIdentity.first,
                sourceKey = sourceIdentity.second,
                sourceLabel = latestSourceLabel,
                chapters = chapters.sortedByDescending { item -> item.summary.updatedAtMillis },
            )
        }
        .sortedWith(
            compareBy(
                CachedSourceTab::variantKind,
                { source -> source.sourceLabel.orEmpty() },
                CachedSourceTab::sourceKey,
            ),
        )
}

/**
 * Create a visible name for the cached source, and use the source type and simplified primary key as a fallback when a persistent snapshot is missing.
 *
 * @param variantKind Source type.
 * @param sourceKey Plugin source or third-party instance primary key.
 * @param sourceLabel Snapshot of the most recently saved source name.
 * @param disambiguate Whether to append the primary key to the end to distinguish sources with the same name.
 * @return Source name in the current locale.
 */
@Composable
internal fun cacheSourceDisplayName(
    variantKind: ReaderCacheVariantKind,
    sourceKey: String,
    sourceLabel: String?,
    disambiguate: Boolean = false,
): String {
    sourceLabel?.takeIf(String::isNotBlank)?.let { label ->
        return if (disambiguate) {
            // Append the primary key to the end only when the names are duplicated; regular sources continue to use concise names.
            stringResource(
                MR.strings.xyoye_reader_cache_source_fallback,
                label,
                sourceKey.takeLast(SOURCE_KEY_DISPLAY_LENGTH),
            )
        } else {
            label
        }
    }
    val sourceType = stringResource(
        when (variantKind) {
            // Displays the plugin type when the plugin source name snapshot is missing.
            ReaderCacheVariantKind.PLUGIN -> MR.strings.xyoye_source_plugin

            // Displays the third-party type when the third-party instance name snapshot is missing.
            ReaderCacheVariantKind.THIRD_PARTY -> MR.strings.xyoye_source_third_party
        },
    )
    return stringResource(
        MR.strings.xyoye_reader_cache_source_fallback,
        sourceType,
        sourceKey.takeLast(SOURCE_KEY_DISPLAY_LENGTH),
    )
}

/**
 * Determine whether the source name needs to be appended with the primary key at the end to eliminate Tab ambiguity.
 *
 * @param sources All cached sources for the current manga.
 * @param sourceLabel Snapshot of the target source name.
 * @return Returns true when there are multiple sources with the same name.
 */
internal fun shouldDisambiguateSource(
    sources: List<CachedSourceTab>,
    sourceLabel: String?,
): Boolean {
    val label = sourceLabel?.trim()?.takeIf(String::isNotEmpty) ?: return false
    return sources.count { source ->
        source.sourceLabel?.trim() == label
    } > 1
}

/**
 * Display the cache deletion confirmation pop-up window.
 *
 * @param title Pop-up window title.
 * @param message Confirmation message.
 * @param onDismiss Close callback.
 * @param onConfirm Delete callback.
 */
@Composable
internal fun CacheDeleteDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(MR.strings.action_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

/**
 * Format the size of the cache body using binary units.
 *
 * @param bytes Number of bytes.
 * @return Localized numbers and binary units.
 */
internal fun formatCacheSize(bytes: Long): String {
    val kib = 1024L
    val mib = kib * 1024
    val gib = mib * 1024
    val value = bytes.coerceAtLeast(0L)
    val (amount, unit) = when {
        value < kib -> value.toDouble() to "B"
        value < mib -> value.toDouble() / kib to "KiB"
        value < gib -> value.toDouble() / mib to "MiB"
        else -> value.toDouble() / gib to "GiB"
    }
    val formatter = NumberFormat.getNumberInstance().apply {
        maximumFractionDigits = 2
        minimumFractionDigits = 0
    }
    return "${formatter.format(amount)} $unit"
}

// Placeholder ID for use by the cover loader when the cache snapshot does not have the original database record.
private const val CACHE_COVER_MANGA_ID = -1L

// Covers are only used for grid previews. Moderate compression can prevent metadata from occupying too much cache space over the long term.
private const val COVER_COMPRESSION_QUALITY = 85

// When the source name snapshot is missing, only the end of the primary key is displayed to prevent the UUID of the third-party instance from taking up the entire tab.
private const val SOURCE_KEY_DISPLAY_LENGTH = 6

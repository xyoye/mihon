package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.model.ChapterSourceDiagnostic
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.model.SourceFailureReason
import com.xyoye.mihon.thirdparty.model.ThirdPartyContentFormat
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import com.xyoye.mihon.thirdparty.webdav.WebDavResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Locates the chapter content in the third-party source using Mihon download directory rules.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyContentResolver(
    private val preferences: ThirdPartySourcePreferences,
    private val downloadProvider: DownloadProvider,
    private val webDavClient: WebDavClient,
) {
    /**
     * Get a regularised global source order.
     *
     * @return A global source order snapshot.
     */
    fun getSourceOrder(): List<ContentSourceKind> = preferences.settings.get().normalized().sourceOrder

    /**
     * Finds the first available remote chapter in an instance order.
     *
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin source.
     * @return First remote chapter; returns null when all is missing.
     */
    suspend fun findFirst(
        manga: Manga,
        chapter: Chapter,
        source: Source,
        excludedSourceIds: Set<String> = emptySet(),
    ): RemoteChapter? {
        preferences.settings.get().instances.filter { it.enabled && it.id !in excludedSourceIds }.forEach { config ->
            try {
                find(config, manga, chapter, source)?.let { return it }
            } catch (error: CancellationException) {
                throw error
            } catch (_: WebDavException) {
                // Continue to try the next instance when the individual third-party case is not accessible and avoid disrupting the sequence of user configurations.
            }
        }
        return null
    }

    /**
     * Selects all remote chapters that are allowed to be downloaded in an instance order.
     *
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin source.
     * @return Remote chapters that can be tried in turn.
     */
    suspend fun findDownloadCandidates(
        manga: Manga,
        chapter: Chapter,
        source: Source,
    ): List<RemoteChapter> {
        return buildList {
            preferences.settings.get().instances
                .filter { it.enabled && it.downloadEnabled }
                .forEach { config ->
                    try {
                        find(config, manga, chapter, source)?.let(::add)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: WebDavException) {
                        // The download router tries the next instance and falls back to the plugin source after all candidates fail.
                    }
                }
        }
    }

    /**
     * Finds chapters in the specified third-party instance for fixed source only at this opening.
     *
     * @param sourceId Third-party instance primary key.
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin source.
     * @return A located remote chapter, or null when the instance is unavailable or the chapter is missing.
     */
    suspend fun findBySourceId(
        sourceId: String,
        manga: Manga,
        chapter: Chapter,
        source: Source,
    ): RemoteChapter? {
        val config = preferences.settings.get().instances.firstOrNull { it.id == sourceId && it.enabled } ?: return null
        return find(config, manga, chapter, source)
    }

    /**
     * Checks the chapter status in all configured third-party instances.
     *
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin source.
     * @return Diagnosis consistent with the sequence of instances.
     */
    suspend fun diagnose(manga: Manga, chapter: Chapter, source: Source): List<ChapterSourceDiagnostic> {
        return preferences.settings.get().instances.map { config ->
            if (!config.enabled) {
                ChapterSourceDiagnostic(
                    sourceKind = ContentSourceKind.THIRD_PARTY,
                    sourceId = config.id,
                    sourceName = config.name,
                    available = false,
                    detail = "disabled",
                )
            } else {
                try {
                    val remote = find(config, manga, chapter, source)
                    ChapterSourceDiagnostic(
                        sourceKind = ContentSourceKind.THIRD_PARTY,
                        sourceId = config.id,
                        sourceName = config.name,
                        available = remote != null,
                        format = remote?.format,
                        size = remote?.resource?.contentLength,
                        failureReason = SourceFailureReason.NOT_FOUND.takeIf { remote == null },
                    )
                } catch (error: WebDavException) {
                    ChapterSourceDiagnostic(
                        sourceKind = ContentSourceKind.THIRD_PARTY,
                        sourceId = config.id,
                        sourceName = config.name,
                        available = false,
                        failureReason = error.toFailureReason(),
                        detail = error.javaClass.simpleName,
                    )
                }
            }
        }
    }

    /** Position chapters by Mihon Directory Protocol in a single instance. */
    private suspend fun find(
        config: ThirdPartySourceConfig,
        manga: Manga,
        chapter: Chapter,
        source: Source,
    ): RemoteChapter? {
        val sourceDir = downloadProvider.getSourceDirName(source)
        val mangaDir = downloadProvider.getMangaDirName(manga.title)
        val candidates = downloadProvider.getValidChapterDirNames(chapter.name, chapter.scanlator, chapter.url).toSet()
        val resources = try {
            webDavClient.propFind(config, listOf(sourceDir, mangaDir), depth = 1)
        } catch (_: WebDavException.NotFound) {
            emptyList()
        }
        resources.firstOrNull { resource ->
            val validCbz = resource.displayName.endsWith(".cbz", ignoreCase = true) &&
                (resource.contentLength ?: 0L) > 0L
            resource.displayName in candidates && (resource.isDirectory || validCbz)
        }?.let { resource ->
            val format = if (resource.isDirectory) {
                ThirdPartyContentFormat.IMAGE_DIRECTORY
            } else if (resource.displayName.endsWith(".cbz", ignoreCase = true)) {
                ThirdPartyContentFormat.CBZ
            } else {
                null
            }
            if (format != null) {
                return RemoteChapter(config, listOf(sourceDir, mangaDir, resource.displayName), resource, format)
            }
        }
        return null
    }

    /** Converts WebDAV anomalies to a stable diagnostic classification. */
    private fun WebDavException.toFailureReason(): SourceFailureReason {
        return when (this) {
            is WebDavException.Authentication -> SourceFailureReason.AUTHENTICATION_FAILED
            is WebDavException.NotFound -> SourceFailureReason.NOT_FOUND
            is WebDavException.Timeout -> SourceFailureReason.TIMEOUT
            is WebDavException.Protocol -> SourceFailureReason.PROTOCOL_UNSUPPORTED
            is WebDavException.Server -> SourceFailureReason.SERVER_ERROR
            is WebDavException.Network -> SourceFailureReason.NETWORK_ERROR
        }
    }
}

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc A located remote chapter and the context required to read it.
 */
data class RemoteChapter(
    val source: ThirdPartySourceConfig,
    val pathSegments: List<String>,
    val resource: WebDavResource,
    val format: ThirdPartyContentFormat,
)

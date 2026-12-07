package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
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
     * Finds the first available remote chapter in an instance order.
     *
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin source.
     * @return First remote chapter; returns null when all is missing.
     */
    suspend fun findFirst(manga: Manga, chapter: Chapter, source: Source): RemoteChapter? {
        val sourceDir = downloadProvider.getSourceDirName(source)
        val mangaDir = downloadProvider.getMangaDirName(manga.title)
        val candidates = downloadProvider.getValidChapterDirNames(chapter.name, chapter.scanlator, chapter.url).toSet()
        preferences.settings.get().instances.filter { it.enabled }.forEach { config ->
            val resources = try {
                webDavClient.propFind(config, listOf(sourceDir, mangaDir), depth = 1)
            } catch (_: WebDavException.NotFound) {
                emptyList()
            }
            resources.firstOrNull { it.displayName in candidates }?.let { resource ->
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
        }
        return null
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

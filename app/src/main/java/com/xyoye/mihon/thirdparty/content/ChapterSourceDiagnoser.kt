package com.xyoye.mihon.thirdparty.content

import android.content.Context
import com.xyoye.mihon.thirdparty.model.ChapterSourceDiagnostic
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.model.SourceFailureReason
import com.xyoye.mihon.thirdparty.model.ThirdPartyContentFormat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import mihon.core.archive.archiveReader
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Summarizes local, third party, cache and plugin chapter sources.
 */
@Inject
@SingleIn(AppScope::class)
class ChapterSourceDiagnoser(
    private val context: Context,
    private val downloadProvider: DownloadProvider,
    private val chapterCache: ChapterCache,
    private val thirdPartyContentResolver: ThirdPartyContentResolver,
) {
    /**
     * Checks the specified chapter using the default source chain.
     *
     * @param manga Manga information.
     * @param chapter Chapter information.
     * @param source Plugin source.
     * @return Full Source Diagnosis.
     */
    suspend fun diagnose(manga: Manga, chapter: Chapter, source: Source): List<ChapterSourceDiagnostic> {
        val localFile = downloadProvider.findChapterDir(
            chapter.name,
            chapter.scanlator,
            chapter.url,
            manga.title,
            source,
        )
        val localAvailable = localFile?.let { file ->
            runCatching {
                if (file.isFile) {
                    file.archiveReader(context).use { reader -> reader.useEntries { entries -> entries.any() } }
                } else {
                    file.listFiles().orEmpty().any { child ->
                        child.isFile && ImageUtil.isImage(child.name) { child.openInputStream() }
                    }
                }
            }.getOrDefault(false)
        } == true
        val local = ChapterSourceDiagnostic(
            sourceKind = ContentSourceKind.LOCAL,
            sourceName = "Local",
            available = localAvailable,
            format = localFile?.let {
                if (it.isFile) ThirdPartyContentFormat.CBZ else ThirdPartyContentFormat.IMAGE_DIRECTORY
            },
            size = localFile?.takeIf { it.isFile }?.length(),
            matchedResourceName = localFile?.name.takeIf { localAvailable },
            failureReason = when {
                localFile == null -> SourceFailureReason.NOT_FOUND
                !localAvailable -> SourceFailureReason.CORRUPTED_CONTENT
                else -> null
            },
        )
        val remote = thirdPartyContentResolver.diagnose(manga, chapter, source)
        val cachedPages = runCatching { chapterCache.getPageListFromCache(chapter) }.getOrNull().orEmpty()
        val cacheAvailable = cachedPages.isNotEmpty() && cachedPages.all { page ->
            page.imageUrl?.let(chapterCache::isImageInCache) == true
        }
        val cache = ChapterSourceDiagnostic(
            sourceKind = ContentSourceKind.CACHE,
            sourceName = "Cache",
            available = cacheAvailable,
            failureReason = SourceFailureReason.NOT_FOUND.takeIf { !cacheAvailable },
            detail = if (cachedPages.isEmpty()) {
                null
            } else {
                "${cachedPages.count {
                    it.imageUrl?.let(chapterCache::isImageInCache) == true
                }}/${cachedPages.size}"
            },
        )
        val pluginAvailable = source is HttpSource
        val plugin = ChapterSourceDiagnostic(
            sourceKind = ContentSourceKind.PLUGIN,
            sourceName = source.toString(),
            available = pluginAvailable,
            failureReason = SourceFailureReason.PROTOCOL_UNSUPPORTED.takeIf { !pluginAvailable },
        )
        return listOf(local) + remote + cache + plugin
    }
}

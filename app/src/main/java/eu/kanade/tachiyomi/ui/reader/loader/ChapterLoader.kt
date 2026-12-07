package eu.kanade.tachiyomi.ui.reader.loader

import android.content.Context
import com.xyoye.mihon.thirdparty.content.RemotePageLoaderFactory
import com.xyoye.mihon.thirdparty.content.ThirdPartyContentResolver
import com.xyoye.mihon.thirdparty.content.ThirdPartyPageLoader
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.archive.archiveReader
import mihon.core.archive.epubReader
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.io.Format

/**
 * Loader used to retrieve the [PageLoader] for a given chapter.
 */
class ChapterLoader(
    private val context: Context,
    private val downloadManager: DownloadManager,
    private val downloadProvider: DownloadProvider,
    private val chapterCache: ChapterCache,
    private val appScope: CoroutineScope,
    private val canLoadAhead: () -> Boolean,
    private val manga: Manga,
    private val source: Source,
    private val thirdPartyContentResolver: ThirdPartyContentResolver,
    private val webDavClient: WebDavClient,
    private val sourceOverride: ContentSourceKind? = null,
    private val thirdPartySourceId: String? = null,
) {

    /**
     * Assigns the chapter's page loader and loads the its pages. Returns immediately if the chapter
     * is already loaded.
     */
    suspend fun loadChapter(chapter: ReaderChapter) {
        if (chapterIsReady(chapter)) {
            return
        }

        chapter.state = ReaderChapter.State.Loading
        withContext(Dispatchers.IO) {
            logcat { "Loading pages for ${chapter.chapter.name}" }
            try {
                var loader = getPageLoader(chapter)
                var pages = try {
                    loader.getPages()
                } catch (error: Throwable) {
                    if (loader !is ThirdPartyPageLoader || sourceOverride != null) throw error
                    // When remote content times out, is corrupt, or lacks Range support, fall back the whole chapter to native sources without mixing pages.
                    loader.recycle()
                    chapter.contentSourceLabel = context.stringResource(MR.strings.xyoye_source_plugin)
                    loader = getNativePageLoader(chapter)
                    loader.getPages()
                }
                chapter.pageLoader = loader
                pages = pages.onEach { it.chapter = chapter }

                if (pages.isEmpty()) {
                    throw Exception(context.stringResource(MR.strings.page_list_empty_error))
                }

                // If the chapter is partially read, set the starting page to the last the user read
                // otherwise use the requested page.
                if (!chapter.chapter.read) {
                    chapter.requestedPage = chapter.chapter.lastPageRead
                }

                chapter.state = ReaderChapter.State.Loaded(pages)
            } catch (e: Throwable) {
                chapter.state = ReaderChapter.State.Error(e)
                throw e
            }
        }
    }

    /**
     * Checks [chapter] to be loaded based on present pages and loader in addition to state.
     */
    private fun chapterIsReady(chapter: ReaderChapter): Boolean {
        return chapter.state is ReaderChapter.State.Loaded && chapter.pageLoader != null
    }

    /**
     * Returns the page loader to use for this [chapter].
     */
    private suspend fun getPageLoader(chapter: ReaderChapter): PageLoader {
        val dbChapter = chapter.chapter
        val isDownloaded = downloadManager.isChapterDownloadedOnDisk(
            dbChapter.name,
            dbChapter.scanlator,
            dbChapter.url,
            manga.title,
            source,
        )
        // A one-time source override affects only this Reader Activity and is not written to chapter or global settings.
        when (sourceOverride) {
            ContentSourceKind.LOCAL -> {
                check(isDownloaded) { "Requested local chapter is unavailable" }
                chapter.contentSourceLabel = context.stringResource(MR.strings.xyoye_source_local)
                return createDownloadPageLoader(chapter)
            }
            ContentSourceKind.THIRD_PARTY -> {
                val sourceId = checkNotNull(thirdPartySourceId)
                val remote = checkNotNull(thirdPartyContentResolver.findBySourceId(sourceId, manga, dbChapter, source)) {
                    "Requested third-party chapter is unavailable"
                }
                chapter.contentSourceLabel = remote.source.name
                return RemotePageLoaderFactory.create(context, remote, webDavClient)
            }
            ContentSourceKind.CACHE, ContentSourceKind.PLUGIN -> {
                if (sourceOverride == ContentSourceKind.CACHE) {
                    check(isChapterFullyCached(chapter)) { "Requested cached chapter is unavailable" }
                }
                chapter.contentSourceLabel = context.stringResource(
                    if (sourceOverride == ContentSourceKind.CACHE) MR.strings.xyoye_source_cache else MR.strings.xyoye_source_plugin,
                )
                return getNativePageLoader(chapter)
            }
            null -> Unit
        }
        thirdPartyContentResolver.getSourceOrder().forEach { kind ->
            when (kind) {
                ContentSourceKind.LOCAL -> if (isDownloaded) {
                    chapter.contentSourceLabel = context.stringResource(MR.strings.xyoye_source_local)
                    return createDownloadPageLoader(chapter)
                }
                ContentSourceKind.THIRD_PARTY -> thirdPartyContentResolver.findFirst(manga, dbChapter, source)?.let { remote ->
                    chapter.contentSourceLabel = remote.source.name
                    return RemotePageLoaderFactory.create(context, remote, webDavClient)
                }
                ContentSourceKind.CACHE -> if (isChapterFullyCached(chapter)) {
                    chapter.contentSourceLabel = context.stringResource(MR.strings.xyoye_source_cache)
                    return getNativePageLoader(chapter)
                }
                ContentSourceKind.PLUGIN -> {
                    chapter.contentSourceLabel = context.stringResource(MR.strings.xyoye_source_plugin)
                    return getNativePageLoader(chapter)
                }
            }
        }
        error("No chapter content source is available")
    }

    /** Checks whether the chapter page list and every image still exist in cache. */
    private fun isChapterFullyCached(chapter: ReaderChapter): Boolean {
        if (source !is HttpSource) return false
        val pages = runCatching { chapterCache.getPageListFromCache(chapter.chapter) }.getOrNull().orEmpty()
        return pages.isNotEmpty() && pages.all { page -> page.imageUrl?.let(chapterCache::isImageInCache) == true }
    }

    /** Creates a local download chapter loader. */
    private fun createDownloadPageLoader(chapter: ReaderChapter): PageLoader {
        return DownloadPageLoader(chapter, manga, source, downloadManager, downloadProvider)
    }

    /**
     * Returns the original page loader of the local manga or plugin source.
     *
     * @param chapter Reader Chapter.
     * @return Original Page Loader.
     */
    private fun getNativePageLoader(chapter: ReaderChapter): PageLoader {
        return when {
            source is LocalSource -> source.getFormat(chapter.chapter.toSChapter()).let { format ->
                when (format) {
                    is Format.Directory -> DirectoryPageLoader(format.file)
                    is Format.Archive -> ArchivePageLoader(format.file.archiveReader(context))
                    is Format.Epub -> EpubPageLoader(format.file.epubReader(context))
                }
            }
            source is HttpSource -> HttpPageLoader(chapter, source, chapterCache, appScope, canLoadAhead)
            source is StubSource -> error(context.stringResource(MR.strings.source_not_installed, source.toString()))
            else -> error(context.stringResource(MR.strings.loader_not_implemented_error))
        }
    }
}

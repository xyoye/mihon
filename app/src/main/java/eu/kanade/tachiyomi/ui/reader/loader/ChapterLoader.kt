package eu.kanade.tachiyomi.ui.reader.loader

import android.content.Context
import com.xyoye.mihon.cache.ReaderCacheRepository
import com.xyoye.mihon.cache.ReaderCacheVariantKind
import com.xyoye.mihon.thirdparty.content.RemotePageLoaderFactory
import com.xyoye.mihon.thirdparty.content.ThirdPartyContentResolver
import com.xyoye.mihon.thirdparty.content.ThirdPartyPageLoader
import com.xyoye.mihon.thirdparty.content.shouldPreferReaderCache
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
    private val readerCacheRepository: ReaderCacheRepository,
    private val appScope: CoroutineScope,
    private val canLoadAhead: () -> Boolean,
    private val manga: Manga,
    private val source: Source,
    private val thirdPartyContentResolver: ThirdPartyContentResolver,
    private val webDavClient: WebDavClient,
    private val sourceOverride: ContentSourceKind? = null,
    private val thirdPartySourceId: String? = null,
    private val cacheOnly: Boolean = false,
    // Source type locked by cache-only reading.
    private val cacheVariantKind: ReaderCacheVariantKind? = null,
    // Source key locked by cache-only reading.
    private val cacheSourceKey: String? = null,
    // Source name shown in the cache-only reader toolbar.
    private val cacheSourceLabel: String? = null,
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
                val excludedKinds = mutableSetOf<ContentSourceKind>()
                val excludedThirdPartyIds = mutableSetOf<String>()
                var selected = getPageLoader(chapter, excludedKinds, excludedThirdPartyIds)
                var pages: List<eu.kanade.tachiyomi.ui.reader.model.ReaderPage>
                while (true) {
                    try {
                        pages = selected.first.getPages()
                        break
                    } catch (error: Throwable) {
                        val canTryNextThirdPartySource = sourceOverride == ContentSourceKind.THIRD_PARTY &&
                            thirdPartySourceId == null
                        if (sourceOverride != null && !canTryNextThirdPartySource) throw error
                        // After the current source fails initial opening, switch the whole chapter to the next source and never mix pages from different sources in one session.
                        selected.first.recycle()
                        if (selected.second == ContentSourceKind.THIRD_PARTY) {
                            val remoteLoader = selected.first as ThirdPartyPageLoader
                            excludedThirdPartyIds += remoteLoader.thirdPartySourceId
                        } else {
                            excludedKinds += selected.second
                        }
                        selected = getPageLoader(chapter, excludedKinds, excludedThirdPartyIds)
                    }
                }
                val loader = selected.first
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
    private suspend fun getPageLoader(
        chapter: ReaderChapter,
        excludedKinds: Set<ContentSourceKind>,
        excludedThirdPartyIds: Set<String>,
    ): Triple<PageLoader, ContentSourceKind, String?> {
        val dbChapter = chapter.chapter
        if (cacheOnly) {
            // Cache-only entries place stable chapter identity in the URL field and must not access download directories or plugin sources.
            chapter.contentSourceLabel = cacheSourceLabel ?: context.stringResource(MR.strings.xyoye_source_cache)
            return Triple(createStandaloneCachePageLoader(dbChapter.url), ContentSourceKind.CACHE, null)
        }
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
                return Triple(createDownloadPageLoader(chapter), ContentSourceKind.LOCAL, null)
            }
            ContentSourceKind.THIRD_PARTY -> {
                val remote = if (thirdPartySourceId != null) {
                    thirdPartyContentResolver.findBySourceId(thirdPartySourceId, manga, dbChapter, source)
                } else {
                    thirdPartyContentResolver.findFirst(manga, dbChapter, source, excludedThirdPartyIds)
                }
                checkNotNull(remote) {
                    "Requested third-party chapter is unavailable"
                }
                chapter.contentSourceLabel = remote.source.name
                return Triple(
                    RemotePageLoaderFactory.create(
                        context,
                        remote,
                        webDavClient,
                        manga.title,
                        dbChapter,
                        readerCacheRepository,
                        preferReaderCache = false,
                    ),
                    ContentSourceKind.THIRD_PARTY,
                    remote.source.id,
                )
            }
            ContentSourceKind.CACHE, ContentSourceKind.PLUGIN -> {
                if (sourceOverride == ContentSourceKind.CACHE) {
                    check(hasReadableChapterCache(chapter)) { "Requested cached chapter is unavailable" }
                }
                chapter.contentSourceLabel = context.stringResource(
                    if (sourceOverride ==
                        ContentSourceKind.CACHE
                    ) {
                        MR.strings.xyoye_source_cache
                    } else {
                        MR.strings.xyoye_source_plugin
                    },
                )
                val loader = if (sourceOverride == ContentSourceKind.CACHE) {
                    createReaderCachePageLoader(chapter)
                } else {
                    // An explicitly selected plugin source diagnoses the actual source and must not be overridden by global cache order.
                    getNativePageLoader(chapter, preferReaderCache = false)
                }
                return Triple(loader, sourceOverride, null)
            }
            null -> Unit
        }
        val sourceOrder = thirdPartyContentResolver.getSourceOrder()
        sourceOrder.forEach { kind ->
            if (kind in excludedKinds) return@forEach
            when (kind) {
                ContentSourceKind.LOCAL -> if (isDownloaded) {
                    chapter.contentSourceLabel = context.stringResource(MR.strings.xyoye_source_local)
                    return Triple(createDownloadPageLoader(chapter), kind, null)
                }
                ContentSourceKind.THIRD_PARTY -> thirdPartyContentResolver.findFirst(
                    manga,
                    dbChapter,
                    source,
                    excludedThirdPartyIds,
                )?.let { remote ->
                    chapter.contentSourceLabel = remote.source.name
                    return Triple(
                        RemotePageLoaderFactory.create(
                            context,
                            remote,
                            webDavClient,
                            manga.title,
                            dbChapter,
                            readerCacheRepository,
                            preferReaderCache = sourceOrder.shouldPreferReaderCache(kind),
                        ),
                        kind,
                        remote.source.id,
                    )
                }
                ContentSourceKind.CACHE -> if (isChapterFullyCached(chapter)) {
                    chapter.contentSourceLabel = context.stringResource(MR.strings.xyoye_source_cache)
                    return Triple(createReaderCachePageLoader(chapter), kind, null)
                }
                ContentSourceKind.PLUGIN -> {
                    chapter.contentSourceLabel = context.stringResource(MR.strings.xyoye_source_plugin)
                    return Triple(
                        getNativePageLoader(
                            chapter,
                            preferReaderCache = sourceOrder.shouldPreferReaderCache(kind),
                        ),
                        kind,
                        null,
                    )
                }
            }
        }
        error("No chapter content source is available")
    }

    /** Checks whether the chapter manifest and every page body still exist in cache. */
    private fun isChapterFullyCached(chapter: ReaderChapter): Boolean {
        return chapterCache.isChapterFullyCached(manga.title, chapter.chapter)
    }

    /** Checks whether at least one chapter page body is available for cache-only reading. */
    private fun hasReadableChapterCache(chapter: ReaderChapter): Boolean {
        return chapterCache.hasReadableChapterCache(manga.title, chapter.chapter)
    }

    /** Creates a local download chapter loader. */
    private fun createReaderCachePageLoader(chapter: ReaderChapter): PageLoader {
        val manifest = checkNotNull(chapterCache.getReadableManifest(manga.title, chapter.chapter)) {
            "Requested cached chapter is unavailable"
        }
        return ReaderCachePageLoader(manifest, chapterCache) { pageNumber ->
            context.stringResource(MR.strings.xyoye_reader_cache_missing_page, pageNumber)
        }
    }

    /**
     * Creates a cache loader fully independent of database entities using stable chapter identity.
     *
     * @param chapter Reader Chapter.
     * @return Original Page Loader.
     */
    private fun createStandaloneCachePageLoader(chapterId: String): PageLoader {
        val manifest = if (cacheVariantKind != null && cacheSourceKey != null) {
            // Cache-management entries must choose the best variant within the specified source and never fall back to another source.
            readerCacheRepository.getReadableManifest(chapterId, cacheVariantKind, cacheSourceKey)
        } else {
            // Support legacy cache-only entries by using the globally best variant when source identity is absent.
            readerCacheRepository.getReadableManifest(chapterId)
        }
        checkNotNull(manifest) {
            "Requested standalone cached chapter is unavailable"
        }
        return ReaderCachePageLoader(manifest, chapterCache) { pageNumber ->
            context.stringResource(MR.strings.xyoye_reader_cache_missing_page, pageNumber)
        }
    }

    /** Creates a local download chapter loader. */
    private fun createDownloadPageLoader(chapter: ReaderChapter): PageLoader {
        return DownloadPageLoader(chapter, manga, source, downloadManager, downloadProvider)
    }

    /**
     * Returns the original page loader of the local manga or plugin source.
     *
     * @param chapter Reader Chapter.
     * @param preferReaderCache Whether the plugin page gives priority to a unified cache.
     * @return Original Page Loader.
     */
    private fun getNativePageLoader(
        chapter: ReaderChapter,
        preferReaderCache: Boolean,
    ): PageLoader {
        return when {
            source is LocalSource -> source.getFormat(chapter.chapter.toSChapter()).let { format ->
                when (format) {
                    is Format.Directory -> DirectoryPageLoader(format.file)
                    is Format.Archive -> ArchivePageLoader(format.file.archiveReader(context))
                    is Format.Epub -> EpubPageLoader(format.file.epubReader(context))
                }
            }
            source is HttpSource -> HttpPageLoader(
                chapter,
                manga.title,
                source,
                chapterCache,
                appScope,
                canLoadAhead,
                preferReaderCache,
            )
            source is StubSource -> error(context.stringResource(MR.strings.source_not_installed, source.toString()))
            else -> error(context.stringResource(MR.strings.loader_not_implemented_error))
        }
    }
}

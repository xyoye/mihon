package com.xyoye.mihon.reader

import android.content.Context
import com.xyoye.mihon.cache.ReaderCacheAccess
import com.xyoye.mihon.cache.ReaderCacheRepository
import com.xyoye.mihon.thirdparty.content.RemotePageLoaderFactory
import com.xyoye.mihon.thirdparty.content.ThirdPartyContentResolver
import com.xyoye.mihon.thirdparty.content.ThirdPartyPageLoader
import com.xyoye.mihon.thirdparty.content.shouldPreferReaderCache
import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Selects a source for one reading session, handles initial-open fallback, and exposes the chosen loader to upstream entry points.
 */
class ReaderContentBridge(
    // Android resource context.
    private val context: Context,
    // Upstream download-status query.
    private val downloadManager: DownloadManager,
    // Stable reader-cache access layer.
    private val cacheAccess: ReaderCacheAccess,
    // Cache index repository.
    private val readerCacheRepository: ReaderCacheRepository,
    // Current manga.
    private val manga: Manga,
    // Current plugin source.
    private val source: Source,
    // Third-party content resolver.
    private val thirdPartyContentResolver: ThirdPartyContentResolver,
    // WebDAV client.
    private val webDavClient: WebDavClient,
    // Source constraint for this session.
    private val request: ReaderSourceRequest,
) {
    // Cache the parsed request in this bridge so upstream integration points remain small and consistent.
    private val sourceOverride = request.sourceOverride
    private val thirdPartySourceId = request.thirdPartySourceId
    private val cacheOnly = request.cacheOnly
    private val cacheVariantKind = request.cacheVariantKind
    private val cacheSourceKey = request.cacheSourceKey
    private val cacheSourceLabel = request.cacheSourceLabel

    /**
     * Creates a source loader and completes initial open, falling back for the whole chapter when it fails.
     *
     * @param chapter Chapter to read.
     * @param native Creates a local-manga or plugin page loader.
     * @param downloaded Creates a local-download loader.
     * @return Loader and page list; chapter lifecycle owns loader cleanup.
     */
    suspend fun load(
        chapter: ReaderChapter,
        native: (ReaderChapter, Boolean) -> PageLoader,
        downloaded: (ReaderChapter) -> PageLoader,
    ): Pair<PageLoader, List<ReaderPage>> {
        val excludedKinds = mutableSetOf<ContentSourceKind>()
        val excludedThirdPartyIds = mutableSetOf<String>()
        while (true) {
            val selected = getPageLoader(chapter, excludedKinds, excludedThirdPartyIds, native, downloaded)
            try {
                return selected.first to selected.first.getPages()
            } catch (error: Throwable) {
                selected.first.recycle()
                // Cancellation ends this load and must not trigger network fallback to another source.
                if (error is kotlinx.coroutines.CancellationException) throw error
                val canTryNext = sourceOverride == ContentSourceKind.THIRD_PARTY && thirdPartySourceId == null
                if (sourceOverride != null && !canTryNext) throw error
                if (selected.second == ContentSourceKind.THIRD_PARTY) {
                    excludedThirdPartyIds += (selected.first as ThirdPartyPageLoader).thirdPartySourceId
                } else {
                    excludedKinds += selected.second
                }
            }
        }
    }

    /**
     * Selects a chapter source using request constraints and global source order.
     *
     * @param chapter Chapter being opened.
     * @param excludedKinds Source kinds that already failed initial open.
     * @param excludedThirdPartyIds Third-party instances that already failed initial open.
     * @param getNativePageLoader Creates the upstream plugin or local-manga loader.
     * @param createDownloadPageLoader Creates the upstream download-directory loader.
     * @return Loader, source kind, and optional third-party instance ID.
     */
    private suspend fun getPageLoader(
        chapter: ReaderChapter,
        excludedKinds: Set<ContentSourceKind>,
        excludedThirdPartyIds: Set<String>,
        getNativePageLoader: (ReaderChapter, Boolean) -> PageLoader,
        createDownloadPageLoader: (ReaderChapter) -> PageLoader,
    ): Triple<PageLoader, ContentSourceKind, String?> {
        val dbChapter = chapter.chapter
        if (cacheOnly) {
            // Cache-only entry stores stable chapter identity in the URL and must never access downloads or plugins.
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
        // A one-session source override affects only this ReaderActivity and never updates chapter or global settings.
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
                    // An explicit plugin request is diagnostic intent and cannot be reordered behind cache by global policy.
                    getNativePageLoader(chapter, false)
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
                            sourceOrder.shouldPreferReaderCache(kind),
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
                            sourceOrder.shouldPreferReaderCache(kind),
                        ),
                        kind,
                        null,
                    )
                }
            }
        }
        error("No chapter content source is available")
    }

    /**
     * Checks if the chapter manifest and the entire page body are still in cache.
     *
     * @param chapter Current Chapter.
     * @return Returns true when the full cache is readable.
     */
    private fun isChapterFullyCached(chapter: ReaderChapter): Boolean {
        return cacheAccess.isChapterFullyCached(manga.title, chapter.chapter)
    }

    /**
     * Checks whether at least one page body is readable for cache-only reading.
     *
     * @param chapter Current Chapter.
     * @return Returns true when at least one page exists.
     */
    private fun hasReadableChapterCache(chapter: ReaderChapter): Boolean {
        return cacheAccess.hasReadableChapterCache(manga.title, chapter.chapter)
    }

    /**
     * Creates a unified disk-cache loader that preserves placeholders for missing page positions.
     *
     * @param chapter Current Chapter.
     * @return Disk-cache-only loader.
     */
    private fun createReaderCachePageLoader(chapter: ReaderChapter): PageLoader {
        val manifest = checkNotNull(cacheAccess.getReadableManifest(manga.title, chapter.chapter)) {
            "Requested cached chapter is unavailable"
        }
        return ReaderCachePageLoader(manifest, cacheAccess) { pageNumber ->
            context.stringResource(MR.strings.xyoye_reader_cache_missing_page, pageNumber)
        }
    }

    /**
     * Creates a cache loader from stable chapter identity without requiring a database entity.
     *
     * @param chapterId Stable chapter identity in the cache index.
     * @return Unified disk-cache-only page loader.
     */
    private fun createStandaloneCachePageLoader(chapterId: String): PageLoader {
        val variantKind = checkNotNull(cacheVariantKind)
        val sourceKey = checkNotNull(cacheSourceKey)
        // Cache-management entry selects the best version within its requested source and never falls back elsewhere.
        val manifest = readerCacheRepository.getReadableManifest(chapterId, variantKind, sourceKey)
        checkNotNull(manifest) {
            "Requested standalone cached chapter is unavailable"
        }
        return ReaderCachePageLoader(manifest, cacheAccess) { pageNumber ->
            context.stringResource(MR.strings.xyoye_reader_cache_missing_page, pageNumber)
        }
    }
}

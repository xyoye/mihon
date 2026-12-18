package com.xyoye.mihon.cache

import com.xyoye.mihon.content.ChapterIdentityCandidate
import com.xyoye.mihon.content.ChapterIdentityResolver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import java.io.InputStream

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Manages unified reader-cache content versions using logical manga and chapter identities.
 */
@Inject
@SingleIn(AppScope::class)
class ReaderCacheRepository(
    private val diskCache: ReaderDiskCache,
    private val json: Json,
    private val identityResolver: ChapterIdentityResolver,
) {
    // Update the chapter content version index sequentially to prevent concurrent sources from overwriting each other.
    private val indexLock = Any()

    /** Get the current usage of the unified reader cache. */
    fun stats(): ReaderCacheStats = diskCache.stats()

    /**
     * Create a source-independent manga identity for use in the cache index.
     *
     * @param mangaTitle Manga title.
     * @return Normalize manga identity.
     */
    fun mangaIdentity(mangaTitle: String): String = identityResolver.createMangaIdentity(mangaTitle)

    /**
     * Enumerate manga and chapters that currently contain at least one page of readable cache.
     *
     * @return Cache summary sorted by manga title.
     */
    fun listCachedManga(): List<ReaderCachedMangaSummary> {
        return synchronized(indexLock) {
            val pageSizes = mutableMapOf<String, Long?>()
            readAllMangaIndices()
                .mapNotNull { index -> createMangaSummary(index, pageSizes) }
                .sortedBy(ReaderCachedMangaSummary::title)
        }
    }

    /**
     * Read a single cached manga by source-independent ID.
     *
     * @param mangaIdentity Normalize manga identity.
     * @return Manga summary that still contains readable pages; returns null when the cache has expired.
     */
    fun getCachedManga(mangaIdentity: String): ReaderCachedMangaSummary? {
        return synchronized(indexLock) {
            val index = readMangaIndex(mangaIndexKeyFromIdentity(mangaIdentity)) ?: return@synchronized null
            createMangaSummary(index, mutableMapOf())
        }
    }

    /**
     * Register a snapshot of a manga that can be saved separately from the library.
     *
     * This method allows an empty manga index to be written first, and this information will be retained when the subsequent chapter manifest is registered.
     *
     * @param manga Current database manga.
     * @param sourceLabel The source name that matches the manga details page at the time of writing; if missing, the existing snapshot is retained.
     */
    fun registerMangaSnapshot(manga: Manga, sourceLabel: String? = null) {
        synchronized(indexLock) {
            val key = mangaIndexKey(manga.title)
            val current = readMangaIndex(key) ?: ReaderMangaCacheIndex(title = manga.title)
            writeMangaIndex(
                key,
                current.copy(
                    title = manga.title,
                    originMangaId = manga.id,
                    sourceId = manga.source,
                    sourceLabel = sourceLabel?.takeIf(String::isNotBlank) ?: current.sourceLabel,
                    status = manga.status.takeUnless { it == SManga.UNKNOWN.toLong() }
                        ?: current.status,
                    // When the new source does not return a cover, the existing snapshot is retained to avoid erasing the available cover due to duplicate registration.
                    thumbnailUrl = manga.thumbnailUrl?.takeIf(String::isNotBlank) ?: current.thumbnailUrl,
                    // Retain existing valid snapshots when the source has not yet returned the data.
                    author = manga.author?.takeIf(String::isNotBlank) ?: current.author,
                    description = manga.description?.takeIf(String::isNotBlank) ?: current.description,
                    viewerFlags = manga.viewerFlags,
                ),
            )
        }
    }

    /**
     * Save the manga-level reading configuration after cache-only reading adjustments.
     *
     * @param mangaIdentity Normalize manga identity.
     * @param viewerFlags Reading mode and screen orientation bit flags.
     */
    fun updateCachedViewerFlags(mangaIdentity: String, viewerFlags: Long) {
        synchronized(indexLock) {
            val key = mangaIndexKeyFromIdentity(mangaIdentity)
            val current = readMangaIndex(key) ?: return
            writeMangaIndex(key, current.copy(viewerFlags = viewerFlags))
        }
    }

    /**
     * Delete the manifest of specified logical chapters under the manga and pages that are no longer referenced by other chapters.
     *
     * @param mangaTitle Manga title.
     * @param chapterId Stable identity of the logical chapter.
     * @return The number of entries and bytes involved in this cleanup.
     */
    fun clearCachedChapter(mangaTitle: String, chapterId: String): ReaderCacheClearResult {
        return clearCachedChapters(
            mangaTitle = mangaTitle,
            chapterIds = setOf(chapterId),
            sourceFilter = null,
        )
    }

    /**
     * Delete all content versions of the specified logical chapter under a single source and pages that are no longer referenced by other manifests.
     *
     * @param mangaTitle Manga title.
     * @param chapterId Stable identity of the logical chapter.
     * @param variantKind Source type.
     * @param sourceKey Plugin source or third-party instance primary key.
     * @return The number of entries and bytes involved in this cleanup.
     */
    fun clearCachedSourceChapter(
        mangaTitle: String,
        chapterId: String,
        variantKind: ReaderCacheVariantKind,
        sourceKey: String,
    ): ReaderCacheClearResult {
        return clearCachedSourceChapters(mangaTitle, setOf(chapterId), variantKind, sourceKey)
    }

    /**
     * Batch delete all content versions of multiple logical chapters under the specified source.
     *
     * All chapters share a single reference scan to avoid repeatedly traversing the entire cache by chapter when deleting all selected items.
     *
     * @param mangaTitle Manga title.
     * @param chapterIds Stable identity of the logical chapter to be deleted.
     * @param variantKind Source type.
     * @param sourceKey Plugin source or third-party instance primary key.
     * @return The number of entries and bytes involved in this cleanup.
     */
    fun clearCachedSourceChapters(
        mangaTitle: String,
        chapterIds: Set<String>,
        variantKind: ReaderCacheVariantKind,
        sourceKey: String,
    ): ReaderCacheClearResult {
        return clearCachedChapters(
            mangaTitle = mangaTitle,
            chapterIds = chapterIds,
            sourceFilter = { manifest ->
                manifest.variantKind == variantKind && manifest.sourceKey == sourceKey
            },
        )
    }

    /**
     * Delete all versions of the selected sources under the manga at once, and share the reference scan to protect the shared pages of other sources.
     *
     * @param mangaTitle Manga title.
     * @param sources Stable identity of the source to be deleted.
     * @return The number of entries deleted and the number of valid cache bytes freed in this operation.
     */
    fun clearCachedSources(mangaTitle: String, sources: Set<ReaderCacheSourceIdentity>): ReaderCacheClearResult {
        return synchronized(indexLock) {
            val chapterIds = readMangaIndex(mangaIndexKey(mangaTitle))
                ?.chapters?.mapTo(mutableSetOf(), ReaderCachedChapterIdentity::id).orEmpty()
            clearCachedChapters(mangaTitle, chapterIds) { manifest ->
                ReaderCacheSourceIdentity(manifest.variantKind, manifest.sourceKey) in sources
            }
        }
    }

    /**
     * Delete all logical chapter caches for the specified manga.
     *
     * @param mangaTitle Manga title.
     * @return Cleanup results after merging.
     */
    fun clearCachedManga(mangaTitle: String): ReaderCacheClearResult {
        return synchronized(indexLock) {
            val mangaIndexKey = mangaIndexKey(mangaTitle)
            val chapterIds =
                readMangaIndex(mangaIndexKey)
                    ?.chapters
                    ?.mapTo(mutableSetOf(), ReaderCachedChapterIdentity::id)
                    .orEmpty()
            val chapterResult = clearCachedChapters(mangaTitle, chapterIds, sourceFilter = null)
            val mangaIndexBytes = diskCache.size(ReaderCacheNamespace.CHAPTER_INDEX, mangaIndexKey) ?: 0L
            diskCache.remove(ReaderCacheNamespace.CHAPTER_INDEX, mangaIndexKey)
            val coverKey = mangaCoverKey(mangaTitle)
            val coverBytes = diskCache.size(ReaderCacheNamespace.MANGA_COVER, coverKey) ?: 0L
            diskCache.remove(ReaderCacheNamespace.MANGA_COVER, coverKey)
            ReaderCacheClearResult(
                entryCount = chapterResult.entryCount +
                    (if (mangaIndexBytes > 0L) 1 else 0) +
                    (if (coverBytes > 0L) 1 else 0),
                bytes = chapterResult.bytes + mangaIndexBytes + coverBytes,
            )
        }
    }

    /**
     * Batch delete chapter content versions, and uniformly converge chapter and manga indexes after a single reference scan.
     *
     * @param mangaTitle Manga title.
     * @param chapterIds Stable identity of the logical chapter to be processed.
     * @param sourceFilter Source filter to be deleted; if null, all sources of the chapter will be deleted.
     * @return The number of entries and bytes involved in this cleanup.
     */
    private fun clearCachedChapters(
        mangaTitle: String,
        chapterIds: Set<String>,
        sourceFilter: ((ReaderChapterManifest) -> Boolean)?,
    ): ReaderCacheClearResult {
        if (chapterIds.isEmpty()) return ReaderCacheClearResult(0, 0L)
        return synchronized(indexLock) {
            val mangaKey = mangaIndexKey(mangaTitle)
            val mangaIndex = readMangaIndex(mangaKey) ?: return@synchronized ReaderCacheClearResult(0, 0L)
            val validChapterIds = mangaIndex.chapters
                .map(ReaderCachedChapterIdentity::id)
                .filterTo(mutableSetOf(), chapterIds::contains)
            if (validChapterIds.isEmpty()) {
                // Maintain idempotence of the delete operation when the item no longer exists after the page is refreshed.
                return@synchronized ReaderCacheClearResult(0, 0L)
            }

            val chapterIndices = validChapterIds.mapNotNull { chapterId ->
                readIndex(chapterIndexKey(chapterId))?.let { index -> chapterId to index }
            }.toMap()
            val targetManifestsByChapter = chapterIndices.mapValues { (_, index) ->
                index.variants.mapNotNull { reference ->
                    readManifest(reference.manifestKey)
                        ?.takeIf { manifest -> sourceFilter == null || sourceFilter(manifest) }
                        ?.let { manifest -> reference.manifestKey to manifest }
                }
            }.filterValues { manifests -> manifests.isNotEmpty() }
            if (targetManifestsByChapter.isEmpty()) {
                // Do not overwrite any indexes when the target source has been cleared due to expiration.
                return@synchronized ReaderCacheClearResult(0, 0L)
            }

            val targetManifestKeys = targetManifestsByChapter.values
                .flatten()
                .mapTo(mutableSetOf()) { (manifestKey, _) -> manifestKey }
            val protectedPages = collectReferencedPageKeys(targetManifestKeys)
            val pageKeys = targetManifestsByChapter.values
                .flatten()
                .flatMap { (_, manifest) -> manifest.pages.map(ReaderCachedPage::cacheKey) }
                .filter(String::isNotEmpty)
                .filterNot(protectedPages::contains)
                .toSet()
            val chapterUpdates = targetManifestsByChapter.mapValues { (chapterId, targets) ->
                val targetKeys = targets.mapTo(mutableSetOf()) { (manifestKey, _) -> manifestKey }
                chapterIndices.getValue(chapterId).variants.filter { reference ->
                    // When deleting the target source, invalid references that have lost the manifest body are also discarded.
                    reference.manifestKey !in targetKeys && readManifest(reference.manifestKey) != null
                }
            }
            val removedChapterIds = chapterUpdates
                .filterValues { variants -> variants.isEmpty() }
                .keys
            val remainingMangaChapters = mangaIndex.chapters.filterNot { chapter ->
                chapter.id in removedChapterIds
            }
            val removalTargets = buildSet {
                pageKeys.forEach { key -> add(ReaderCacheNamespace.PAGE to key) }
                targetManifestKeys.forEach { key -> add(ReaderCacheNamespace.CHAPTER_MANIFEST to key) }
                removedChapterIds.forEach { chapterId ->
                    add(ReaderCacheNamespace.CHAPTER_INDEX to chapterIndexKey(chapterId))
                }
                if (remainingMangaChapters.isEmpty()) {
                    // Deleting the final available chapter also reclaims the manga index and cover.
                    add(ReaderCacheNamespace.CHAPTER_INDEX to mangaKey)
                    add(ReaderCacheNamespace.MANGA_COVER to mangaCoverKey(mangaTitle))
                }
            }
            // Index reduction also frees up space, counting only the keys involved in this operation to prevent parallel reading and writing from interfering with the results.
            val affectedKeys = removalTargets + chapterUpdates.keys.map { chapterId ->
                ReaderCacheNamespace.CHAPTER_INDEX to chapterIndexKey(chapterId)
            } + (ReaderCacheNamespace.CHAPTER_INDEX to mangaKey)
            val bytesBefore = affectedKeys.sumOf { (namespace, key) ->
                diskCache.size(namespace, key) ?: 0L
            }
            val removedCount = removalTargets.count { (namespace, key) -> diskCache.size(namespace, key) != null }
            removalTargets.forEach { (namespace, key) -> diskCache.remove(namespace, key) }

            chapterUpdates.forEach { (chapterId, remainingVariants) ->
                if (remainingVariants.isNotEmpty()) {
                    // Only rewrite the content version index when the current chapter still has other sources.
                    writeIndex(chapterIndexKey(chapterId), ReaderChapterCacheIndex(variants = remainingVariants))
                }
            }
            if (remainingMangaChapters.isNotEmpty() && removedChapterIds.isNotEmpty()) {
                // Rewrite the manga index only when the chapter collection changes.
                writeMangaIndex(mangaKey, mangaIndex.copy(chapters = remainingMangaChapters))
            }
            val bytesAfter = affectedKeys.sumOf { (namespace, key) -> diskCache.size(namespace, key) ?: 0L }
            ReaderCacheClearResult(removedCount, (bytesBefore - bytesAfter).coerceAtLeast(0L))
        }
    }

    /**
     * Clear the reader cache according to the range selected on the settings page.
     *
     * @param scope Scope of cleanup.
     * @return Cleanup results.
     */
    fun clear(scope: ReaderCacheClearScope): ReaderCacheClearResult = diskCache.clear(scope)

    /** Clear all reader cache. */
    fun clearAll(): ReaderCacheClearResult = diskCache.clear(ReaderCacheClearScope.ALL)

    /** Immediately converge the cache based on the current capacity and retention time. */
    fun trim() = diskCache.trim()

    /**
     * Get the list of pages for which the current plugin is still within the freshness period of the online page list.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @param sourceId Primary key of the current plugin source.
     * @return List of fresh pages; returns null if it does not exist or needs to be refreshed.
     */
    fun getFreshPluginPages(mangaTitle: String, chapter: Chapter, sourceId: Long): List<Page>? {
        val manifest = getPluginManifest(mangaTitle, chapter, sourceId) ?: return null
        val ageMillis = System.currentTimeMillis() - manifest.updatedAtMillis
        if (ageMillis < 0L || ageMillis >= PLUGIN_PAGE_LIST_FRESH_MILLIS) return null
        return manifest.toSourcePages()
    }

    /**
     * Get the list of pages most recently saved by the current plugin, without requiring the online page list to still be fresh.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @param sourceId Primary key of the current plugin source.
     * @return List of saved pages; returns null if none exist.
     */
    fun getPluginPages(mangaTitle: String, chapter: Chapter, sourceId: Long): List<Page>? {
        return getPluginManifest(mangaTitle, chapter, sourceId)?.toSourcePages()
    }

    /**
     * Save the page order of the plugin chapter and the image cache mapping.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @param sourceId Plugin source primary key.
     * @param pages Page list.
     * @param sourceLabel Snapshot of the plugin source name.
     */
    fun savePluginManifest(
        mangaTitle: String,
        chapter: Chapter,
        sourceId: Long,
        pages: List<Page>,
        sourceLabel: String? = null,
    ) {
        val cachedPages = pages.map { page ->
            ReaderCachedPage(
                index = page.index,
                url = page.url,
                imageUrl = page.imageUrl,
                cacheKey = page.imageUrl?.let { pluginPageKey(sourceId, it) }.orEmpty(),
            )
        }
        saveManifest(
            mangaTitle = mangaTitle,
            chapter = chapter,
            variantKind = ReaderCacheVariantKind.PLUGIN,
            sourceKey = sourceId.toString(),
            sourceLabel = sourceLabel,
            pages = cachedPages,
        )
    }

    /**
     * Save the order of third-party chapter pages and the mapping of remote page caches.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @param sourceKey Third-party instance primary key.
     * @param pages Third-party page cache mapping.
     * @param sourceLabel Snapshot of third-party instance names.
     */
    fun saveThirdPartyManifest(
        mangaTitle: String,
        chapter: Chapter,
        sourceKey: String,
        pages: List<ReaderCachedPage>,
        sourceLabel: String? = null,
    ) {
        saveManifest(
            mangaTitle = mangaTitle,
            chapter = chapter,
            variantKind = ReaderCacheVariantKind.THIRD_PARTY,
            sourceKey = sourceKey,
            sourceLabel = sourceLabel,
            pages = pages,
        )
    }

    /**
     * Get the latest content version that can be read completely from the disk.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @return The latest manifest where all page bodies exist; returns null when there is no complete candidate.
     */
    fun getCompleteManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return getManifests(mangaTitle, chapter)
            .filter { manifest ->
                manifest.pages.isNotEmpty() && manifest.pages.all(::containsCachedPage)
            }
            .maxByOrNull(ReaderChapterManifest::updatedAtMillis)
    }

    /**
     * Get any content version of the chapter that was most recently saved, without requiring the page body to be complete.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @return Manifest of recently updated chapters; returns null if there is no manifest.
     */
    fun getLatestManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return getManifests(mangaTitle, chapter).maxByOrNull(ReaderChapterManifest::updatedAtMillis)
    }

    /**
     * Get the best cached version that contains at least one page of readable text.
     *
     * Complete versions take precedence over partial versions; when there is no complete version, preference is given to versions with more cached pages and more recent updates.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @return Manifest of chapters that can be used for cache-only reading; returns null if there are no cached pages.
     */
    fun getReadableManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return selectReadableManifest(getManifests(mangaTitle, chapter))
    }

    /**
     * Get the best cached manifest that contains at least one page of text, based on the stable chapter ID.
     *
     * @param chapterId Stable chapter identity in the cache index.
     * @return Manifest of chapters that can be used for cache-only reading; returns null when there is no cached text.
     */
    fun getReadableManifest(chapterId: String): ReaderChapterManifest? {
        return getReadableManifestById(chapterId)
    }

    /**
     * Get the best cached manifest containing at least one page of text based on the stable chapter ID and source.
     *
     * @param chapterId Stable chapter identity in the cache index.
     * @param variantKind Source type.
     * @param sourceKey Plugin source or third-party instance primary key.
     * @return Manifest of chapters from the current source that can be used for cache-only reading; returns null if there is no cached text.
     */
    fun getReadableManifest(
        chapterId: String,
        variantKind: ReaderCacheVariantKind,
        sourceKey: String,
    ): ReaderChapterManifest? {
        return selectReadableManifest(
            getManifestsById(chapterId).filter { manifest ->
                manifest.variantKind == variantKind && manifest.sourceKey == sourceKey
            },
        )
    }

    /** Check whether the single-page text in the manifest is still valid. */
    fun containsCachedPage(page: ReaderCachedPage): Boolean {
        return page.cacheKey.isNotEmpty() && diskCache.contains(ReaderCacheNamespace.PAGE, page.cacheKey)
    }

    /**
     * Check if the chapter has a complete and readable disk cache.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @return Returns true when there is a complete manifest and the full text of all pages.
     */
    fun isChapterFullyCached(mangaTitle: String, chapter: Chapter): Boolean {
        return getCompleteManifest(mangaTitle, chapter) != null
    }

    /** Check whether at least one page of text in the chapter can be read from the cache. */
    fun hasReadableChapterCache(mangaTitle: String, chapter: Chapter): Boolean {
        return getReadableManifest(mangaTitle, chapter) != null
    }

    /** Open the body cache of the page specified in the manifest. */
    fun openCachedPage(page: ReaderCachedPage): InputStream? {
        return diskCache.open(ReaderCacheNamespace.PAGE, page.cacheKey)
    }

    /** Save the manga cover to the unified reader cache. */
    fun putMangaCover(mangaTitle: String, input: InputStream): Boolean {
        return diskCache.put(ReaderCacheNamespace.MANGA_COVER, mangaCoverKey(mangaTitle)) { output ->
            input.copyTo(output)
        }
    }

    /** Read the manga cover used by the cache management page. */
    fun readMangaCover(mangaTitle: String): ByteArray? {
        return diskCache.open(ReaderCacheNamespace.MANGA_COVER, mangaCoverKey(mangaTitle))
            ?.use(InputStream::readBytes)
    }

    /** Check if the plugin page body exists. */
    fun containsPluginPage(sourceId: Long, imageUrl: String): Boolean {
        return diskCache.contains(ReaderCacheNamespace.PAGE, pluginPageKey(sourceId, imageUrl))
    }

    /** Open the plugin page body. */
    fun openPluginPage(sourceId: Long, imageUrl: String): InputStream? {
        return diskCache.open(ReaderCacheNamespace.PAGE, pluginPageKey(sourceId, imageUrl))
    }

    /** Save the plugin page body to the unified page space. */
    fun putPluginPage(sourceId: Long, imageUrl: String, input: InputStream): Boolean {
        return diskCache.put(ReaderCacheNamespace.PAGE, pluginPageKey(sourceId, imageUrl)) { output ->
            input.copyTo(output)
        }
    }

    /**
     * Create a third-party page cache key based on the identity of the remote resource.
     *
     * @param sourceId Third-party instance primary key.
     * @param pathSegments Resource canonical path segment.
     * @param version Resource version consisting of ETag, last modified time, or length.
     * @param pageName CBZ entry name or image file name.
     * @return Stable key that can be given to the disk cache hash.
     */
    fun thirdPartyPageKey(
        sourceId: String,
        pathSegments: List<String>,
        version: String,
        pageName: String,
    ): String {
        return listOf(sourceId, pathSegments.joinToString("/"), version, pageName).joinToString(KEY_SEPARATOR)
    }

    /**
     * Open third-party pages in the order of their sources and write them to the unified page space after the sources have been fully read.
     *
     * @param cacheKey Stable cache key for third-party pages.
     * @param expectedLength Expected page length, null if unknown.
     * @param readCacheFirst Whether to read the existing cache before creating a third-party source stream.
     * @param source Function to create a third-party page source stream.
     * @return Cached input stream or source input stream that can be submitted to the cache after being fully read.
     */
    fun openOrCacheThirdPartyPage(
        cacheKey: String,
        expectedLength: Long?,
        readCacheFirst: Boolean = true,
        source: () -> InputStream,
    ): InputStream {
        return diskCache.openOrCache(
            namespace = ReaderCacheNamespace.PAGE,
            key = cacheKey,
            expectedLength = expectedLength,
            readCacheFirst = readCacheFirst,
            source = source,
        )
    }

    /**
     * Check whether the third-party page already exists in the unified page cache.
     *
     * @param cacheKey Page stable cache key.
     * @return Returns true when the page exists and has not expired.
     */
    fun hasThirdPartyPage(cacheKey: String): Boolean {
        return diskCache.contains(ReaderCacheNamespace.PAGE, cacheKey)
    }

    /**
     * Only open third-party pages that have been fully submitted, and do not create remote sources when the cache is missing.
     *
     * @param cacheKey Page stable cache key.
     * @return Cache input stream; returns null if the page does not exist or has expired.
     */
    fun openThirdPartyPage(cacheKey: String): InputStream? {
        return diskCache.open(ReaderCacheNamespace.PAGE, cacheKey)
    }

    /**
     * Determine whether the page size is suitable for background preloading into the unified cache.
     *
     * @param expectedLength Expected number of bytes for the page; null if unknown.
     * @return Returns true when the page allows writing to the unified cache.
     */
    fun canCacheThirdPartyPage(expectedLength: Long?): Boolean {
        return diskCache.canStore(expectedLength)
    }

    /** Save a content version and register it in the logical chapter index. */
    private fun saveManifest(
        mangaTitle: String,
        chapter: Chapter,
        variantKind: ReaderCacheVariantKind,
        sourceKey: String,
        sourceLabel: String?,
        pages: List<ReaderCachedPage>,
    ) {
        if (pages.isEmpty()) return
        val chapterKey = synchronized(indexLock) {
            resolveChapterKey(mangaTitle, chapter, createIfMissing = true)
        } ?: return
        val variantKey = createVariantKey(variantKind, sourceKey, pages)
        val manifestKey = "$chapterKey$KEY_SEPARATOR$variantKey"
        val updatedAtMillis = System.currentTimeMillis()
        val manifest = ReaderChapterManifest(
            variantKind = variantKind,
            sourceKey = sourceKey,
            sourceLabel = sourceLabel?.trim()?.takeIf(String::isNotEmpty),
            chapterName = chapter.name.trim().takeIf(String::isNotEmpty),
            variantKey = variantKey,
            updatedAtMillis = updatedAtMillis,
            pages = pages,
        )
        if (!writeManifest(manifestKey, manifest)) return

        synchronized(indexLock) {
            val indexKey = chapterIndexKey(chapterKey)
            val current = readIndex(indexKey) ?: ReaderChapterCacheIndex()
            val reference = ReaderManifestReference(variantKey, manifestKey, updatedAtMillis)
            val variants = (listOf(reference) + current.variants.filterNot { it.variantKey == variantKey })
                .sortedByDescending(ReaderManifestReference::updatedAtMillis)
            val manifestsByVariantKey = variants.mapNotNull { candidate ->
                readManifest(candidate.manifestKey)?.let { candidate.variantKey to it }
            }.toMap()
            val retainedVariantKeys = selectRetainedVariantKeys(manifestsByVariantKey.values)
            val retained = variants.filter { candidate -> candidate.variantKey in retainedVariantKeys }
            val dropped = variants.filterNot { candidate -> candidate.variantKey in retainedVariantKeys }
            if (writeIndex(indexKey, ReaderChapterCacheIndex(variants = retained))) {
                removeDroppedVariants(dropped, manifestsByVariantKey)
            }
        }
    }

    /**
     * Retain the latest version and the most readable version by source, with no fixed upper limit on the number of sources.
     *
     * @param manifests All content versions that can still be read in the current chapter.
     * @return Primary key of the content version that needs to be retained.
     */
    private fun selectRetainedVariantKeys(manifests: Collection<ReaderChapterManifest>): Set<String> {
        return manifests
            .groupBy { manifest -> manifest.variantKind to manifest.sourceKey }
            .values
            .flatMapTo(mutableSetOf()) { sourceManifests ->
                buildList {
                    // The latest version describes the page structure currently returned by the source and must be retained even if the page body has not yet started to be cached.
                    sourceManifests.maxByOrNull(ReaderChapterManifest::updatedAtMillis)
                        ?.let { latest -> add(latest.variantKey) }

                    // Continue to retain the old, most readable version when the new version has not yet been fully cached, to avoid immediate disruption of offline reading due to source refreshes.
                    selectReadableManifest(sourceManifests)
                        ?.let { readable -> add(readable.variantKey) }
                }
            }
    }

    /**
     * Delete historical manifests and page bodies that have lost their index references.
     *
     * @param dropped References to historical manifests to be deleted.
     * @param manifestsByVariantKey Mapping of content version primary key to manifest body.
     */
    private fun removeDroppedVariants(
        dropped: List<ReaderManifestReference>,
        manifestsByVariantKey: Map<String, ReaderChapterManifest>,
    ) {
        if (dropped.isEmpty()) return
        val droppedManifestKeys = dropped.mapTo(mutableSetOf(), ReaderManifestReference::manifestKey)
        val protectedPageKeys = collectReferencedPageKeys(droppedManifestKeys)
        dropped
            .mapNotNull { reference -> manifestsByVariantKey[reference.variantKey] }
            .flatMap(ReaderChapterManifest::pages)
            .map(ReaderCachedPage::cacheKey)
            .filter(String::isNotEmpty)
            .filterNot(protectedPageKeys::contains)
            .toSet()
            .forEach { cacheKey -> diskCache.remove(ReaderCacheNamespace.PAGE, cacheKey) }
        dropped.forEach { reference ->
            diskCache.remove(ReaderCacheNamespace.CHAPTER_MANIFEST, reference.manifestKey)
        }
    }

    /** Returns the latest page manifest manifest compatible with the current plugin. */
    private fun getPluginManifest(
        mangaTitle: String,
        chapter: Chapter,
        sourceId: Long,
    ): ReaderChapterManifest? {
        val sourceKey = sourceId.toString()
        return getManifests(mangaTitle, chapter)
            .filter { it.variantKind == ReaderCacheVariantKind.PLUGIN && it.sourceKey == sourceKey }
            .maxByOrNull(ReaderChapterManifest::updatedAtMillis)
    }

    /** Read all valid content versions referenced by the logical chapter index. */
    private fun getManifests(mangaTitle: String, chapter: Chapter): List<ReaderChapterManifest> {
        val chapterKey = synchronized(indexLock) {
            resolveChapterKey(mangaTitle, chapter, createIfMissing = false)
        } ?: return emptyList()
        val index = readIndex(chapterIndexKey(chapterKey)) ?: return emptyList()
        return index.variants.mapNotNull { reference -> readManifest(reference.manifestKey) }
    }

    /** Returns the most readable content version pointed to by the stable chapter ID. */
    private fun getReadableManifestById(chapterId: String): ReaderChapterManifest? {
        return selectReadableManifest(getManifestsById(chapterId))
    }

    /** Returns all valid content versions referenced by the stable chapter ID. */
    private fun getManifestsById(chapterId: String): List<ReaderChapterManifest> {
        return readIndex(chapterIndexKey(chapterId))
            ?.variants
            ?.mapNotNull { reference -> readManifest(reference.manifestKey) }
            .orEmpty()
    }

    /**
     * Converts the manga index to an admin page summary and reuses the page size query results in the current scan.
     *
     * @param index Manga-level cache index.
     * @param pageSizes Snapshot of the number of bytes corresponding to the page cache key.
     * @return Manga summary containing at least one page of readable cache; returns null when there is no readable content.
     */
    private fun createMangaSummary(
        index: ReaderMangaCacheIndex,
        pageSizes: MutableMap<String, Long?>,
    ): ReaderCachedMangaSummary? {
        val manifestsByChapter = index.chapters.associateWith { chapter ->
            getManifestsById(chapter.id)
        }
        val chapters = manifestsByChapter.mapNotNull { (chapter, manifests) ->
            val selectedManifest = selectReadableManifest(manifests, pageSizes) ?: return@mapNotNull null
            val sources = manifests
                .groupBy { manifest -> manifest.variantKind to manifest.sourceKey }
                .mapNotNull { (_, sourceManifests) ->
                    createSourceSummary(sourceManifests, pageSizes)
                }
                .sortedWith(
                    compareBy(
                        ReaderCachedSourceSummary::variantKind,
                        { source -> source.sourceLabel.orEmpty() },
                        ReaderCachedSourceSummary::sourceKey,
                    ),
                )
            val selectedSource = sources.firstOrNull { source ->
                source.selectedVariantKey == selectedManifest.variantKey
            } ?: return@mapNotNull null
            ReaderCachedChapterSummary(
                id = chapter.id,
                names = chapter.names,
                updatedAtMillis = selectedSource.updatedAtMillis,
                pageCount = selectedSource.pageCount,
                cachedPageCount = selectedSource.cachedPageCount,
                bytes = getCachedPageBytes(manifests, pageSizes),
                sources = sources,
            )
        }.sortedByDescending(ReaderCachedChapterSummary::updatedAtMillis)
        val identity = index.title.takeIf(String::isNotBlank)?.let(identityResolver::createMangaIdentity)
        if (identity == null || chapters.isEmpty()) {
            // Do not display empty items when the manga's identity cannot be restored or all pages have been discarded.
            return null
        }
        return ReaderCachedMangaSummary(
            identity = identity,
            title = index.title.ifBlank { identity },
            originMangaId = index.originMangaId,
            sourceId = index.sourceId,
            sourceLabel = index.sourceLabel,
            status = index.status,
            thumbnailUrl = index.thumbnailUrl,
            author = index.author,
            description = index.description,
            viewerFlags = index.viewerFlags,
            chapters = chapters,
            bytes = getCachedPageBytes(manifestsByChapter.values.flatten(), pageSizes),
        )
    }

    /**
     * Prioritize the complete version from the candidates, then select partial versions based on the number of cached pages and update time.
     *
     * @param manifests Candidate content version.
     * @param pageSizes Optional page size query snapshot.
     * @return The current best readable content version; returns null when there is no cached text.
     */
    private fun selectReadableManifest(
        manifests: List<ReaderChapterManifest>,
        pageSizes: MutableMap<String, Long?>? = null,
    ): ReaderChapterManifest? {
        return manifests
            .map { manifest ->
                manifest to manifest.pages.count { page -> containsCachedPage(page, pageSizes) }
            }
            .filter { (_, cachedPageCount) -> cachedPageCount > 0 }
            .maxWithOrNull(
                compareBy<Pair<ReaderChapterManifest, Int>> { (manifest, cachedPageCount) ->
                    cachedPageCount == manifest.pages.size
                }
                    .thenBy(Pair<ReaderChapterManifest, Int>::second)
                    .thenBy { (manifest, _) -> manifest.updatedAtMillis },
            )
            ?.first
    }

    /**
     * Convert all content versions from a single source into a cache management summary.
     *
     * @param manifests Content version retained by a single source.
     * @param pageSizes Snapshot of the number of bytes corresponding to the page cache key.
     * @return The best readable cached summary for the current source; returns null when there is no cached body.
     */
    private fun createSourceSummary(
        manifests: List<ReaderChapterManifest>,
        pageSizes: MutableMap<String, Long?>,
    ): ReaderCachedSourceSummary? {
        val manifest = selectReadableManifest(manifests, pageSizes) ?: return null
        val cachedPages = manifest.pages.filter { page -> containsCachedPage(page, pageSizes) }
        val latestSourceLabel = manifests
            .sortedByDescending(ReaderChapterManifest::updatedAtMillis)
            .firstNotNullOfOrNull(ReaderChapterManifest::sourceLabel)
        val latestChapterName = manifests
            .sortedByDescending(ReaderChapterManifest::updatedAtMillis)
            .firstNotNullOfOrNull(ReaderChapterManifest::chapterName)
        return ReaderCachedSourceSummary(
            variantKind = manifest.variantKind,
            sourceKey = manifest.sourceKey,
            sourceLabel = manifest.sourceLabel ?: latestSourceLabel,
            chapterName = manifest.chapterName ?: latestChapterName,
            selectedVariantKey = manifest.variantKey,
            updatedAtMillis = manifest.updatedAtMillis,
            pageCount = manifest.pages.size,
            cachedPageCount = cachedPages.size,
            bytes = getCachedPageBytes(manifests, pageSizes),
        )
    }

    /**
     * Counts the page body that actually exists in multiple content versions. Duplicate cache keys are counted only once.
     *
     * @param manifests Content version to be counted.
     * @param pageSizes Snapshot of the number of bytes corresponding to the page cache key.
     * @return The number of bytes of page body currently still in the disk cache.
     */
    private fun getCachedPageBytes(
        manifests: Collection<ReaderChapterManifest>,
        pageSizes: MutableMap<String, Long?>,
    ): Long {
        return manifests
            .flatMap(ReaderChapterManifest::pages)
            .map(ReaderCachedPage::cacheKey)
            .filter(String::isNotEmpty)
            .toSet()
            .sumOf { cacheKey -> cachedPageSize(cacheKey, pageSizes) ?: 0L }
    }

    /**
     * Determine whether the page body still exists and reuse the size results from the current summary scan as needed.
     *
     * @param page Cached page description.
     * @param pageSizes Optional page size query snapshot.
     * @return Returns true when the page body is still readable.
     */
    private fun containsCachedPage(
        page: ReaderCachedPage,
        pageSizes: MutableMap<String, Long?>?,
    ): Boolean {
        if (page.cacheKey.isEmpty()) return false
        return if (pageSizes == null) {
            containsCachedPage(page)
        } else {
            cachedPageSize(page.cacheKey, pageSizes) != null
        }
    }

    /**
     * Query the number of bytes in the page. Even if there are no results in the same digest build, the disk is only accessed once.
     *
     * @param cacheKey Page stable cache key.
     * @param pageSizes Snapshot of the number of bytes corresponding to the page cache key.
     * @return Number of bytes in the page; returns null if it does not exist or is expired.
     */
    private fun cachedPageSize(
        cacheKey: String,
        pageSizes: MutableMap<String, Long?>,
    ): Long? {
        if (cacheKey in pageSizes) return pageSizes[cacheKey]
        return diskCache.size(ReaderCacheNamespace.PAGE, cacheKey).also { size ->
            pageSizes[cacheKey] = size
        }
    }

    /**
     * Use the common chapter matching rules to parse or register the stable chapter ID under the manga.
     *
     * @param mangaTitle Manga title.
     * @param chapter Current chapter information.
     * @param createIfMissing Whether to register a new chapter when there is no match.
     * @return Matched or newly created stable chapter ID.
     */
    private fun resolveChapterKey(
        mangaTitle: String,
        chapter: Chapter,
        createIfMissing: Boolean,
    ): String? {
        val mangaKey = mangaIndexKey(mangaTitle)
        val index = readMangaIndex(mangaKey) ?: ReaderMangaCacheIndex(title = mangaTitle)
        val candidates = index.chapters.map { cached ->
            ChapterIdentityCandidate(cached.id, cached.names, cached.semanticKeys)
        }
        val matched = identityResolver.match(mangaTitle, chapter, candidates)?.candidate
        if (matched != null) {
            registerChapterAliases(mangaKey, index, matched.id, mangaTitle, chapter)
            return matched.id
        }
        if (!createIfMissing) return null

        val chapterId = identityResolver.createChapterIdentity(mangaTitle, chapter)
        val uniqueId = if (index.chapters.none { it.id == chapterId }) {
            chapterId
        } else {
            // Use URL disambiguation only in the event of an unexpected conflict with the canonical identity; normal migration will not enter this branch.
            "$chapterId$KEY_SEPARATOR${chapter.url.encodeUtf8().sha256().hex()}"
        }
        val created = createCachedChapterIdentity(uniqueId, mangaTitle, chapter)
        if (!writeMangaIndex(mangaKey, index.copy(title = mangaTitle, chapters = index.chapters + created))) return null
        return uniqueId
    }

    /** New names and semantic keys provided by the plugin after the merge migration. */
    private fun registerChapterAliases(
        mangaKey: String,
        index: ReaderMangaCacheIndex,
        chapterId: String,
        mangaTitle: String,
        chapter: Chapter,
    ) {
        val current = index.chapters.firstOrNull { it.id == chapterId } ?: return
        val incoming = createCachedChapterIdentity(chapterId, mangaTitle, chapter)
        val updated = current.copy(
            names = current.names + incoming.names,
            semanticKeys = current.semanticKeys + incoming.semanticKeys,
        )
        if (updated == current && index.title == mangaTitle) return
        writeMangaIndex(
            mangaKey,
            index.copy(
                title = mangaTitle,
                chapters = index.chapters.map { item -> if (item.id == chapterId) updated else item },
            ),
        )
    }

    /** Read all manga-level cache indexes and ignore chapter version indexes in the same namespace. */
    private fun readAllMangaIndices(): List<ReaderMangaCacheIndex> {
        return diskCache.readAll(ReaderCacheNamespace.CHAPTER_INDEX).mapNotNull { bytes ->
            runCatching { json.decodeFromString<ReaderMangaCacheIndex>(bytes.decodeToString()) }
                .getOrNull()
                ?.takeIf { index ->
                    index.version == ReaderMangaCacheIndex.CURRENT_VERSION && index.chapters.isNotEmpty()
                }
        }
    }

    /** Collect page keys that are still referenced by valid chapter indexes, excluding those on the manifest to be deleted. */
    private fun collectReferencedPageKeys(excludedManifestKeys: Set<String>): Set<String> {
        return readAllMangaIndices()
            .flatMap(ReaderMangaCacheIndex::chapters)
            .flatMap { chapter ->
                readIndex(chapterIndexKey(chapter.id))
                    ?.variants
                    ?.filterNot { reference -> reference.manifestKey in excludedManifestKeys }
                    ?.mapNotNull { reference -> readManifest(reference.manifestKey) }
                    .orEmpty()
            }
            .flatMap(ReaderChapterManifest::pages)
            .map(ReaderCachedPage::cacheKey)
            .filter(String::isNotEmpty)
            .toSet()
    }

    /** Convert the current chapter metadata into a persistent match candidate. */
    private fun createCachedChapterIdentity(
        id: String,
        mangaTitle: String,
        chapter: Chapter,
    ): ReaderCachedChapterIdentity {
        val names = identityResolver.createNameCandidates(chapter) + chapter.name
        val semanticKeys = setOfNotNull(identityResolver.createSemanticKey(mangaTitle, chapter))
        return ReaderCachedChapterIdentity(id, names.toSet(), semanticKeys)
    }

    /** Create a manga-level chapter identity index key. */
    private fun mangaIndexKey(mangaTitle: String): String {
        return "manga$KEY_SEPARATOR${identityResolver.createMangaIdentity(mangaTitle)}"
    }

    /** Create a manga-level index key based on the normalized manga identity. */
    private fun mangaIndexKeyFromIdentity(mangaIdentity: String): String {
        return "manga$KEY_SEPARATOR$mangaIdentity"
    }

    /** Create a source-independent cache key for the manga cover. */
    private fun mangaCoverKey(mangaTitle: String): String {
        return identityResolver.createMangaIdentity(mangaTitle)
    }

    /** Create a content version index key for a single logical chapter. */
    private fun chapterIndexKey(chapterId: String): String = "chapter$KEY_SEPARATOR$chapterId"

    /** Write the content version manifest. */
    private fun writeManifest(key: String, manifest: ReaderChapterManifest): Boolean {
        val bytes = json.encodeToString(manifest).encodeToByteArray()
        return diskCache.put(ReaderCacheNamespace.CHAPTER_MANIFEST, key) { output -> output.write(bytes) }
    }

    /** Write the content version index for the logical chapter. */
    private fun writeIndex(key: String, index: ReaderChapterCacheIndex): Boolean {
        val bytes = json.encodeToString(index).encodeToByteArray()
        return diskCache.put(ReaderCacheNamespace.CHAPTER_INDEX, key) { output -> output.write(bytes) }
    }

    /** Write the chapter ID index under the manga. */
    private fun writeMangaIndex(key: String, index: ReaderMangaCacheIndex): Boolean {
        val bytes = json.encodeToString(index).encodeToByteArray()
        return diskCache.put(ReaderCacheNamespace.CHAPTER_INDEX, key) { output -> output.write(bytes) }
    }

    /** Read and verify the content version manifest. */
    private fun readManifest(key: String): ReaderChapterManifest? {
        val manifest = readJson(ReaderCacheNamespace.CHAPTER_MANIFEST, key) { content ->
            json.decodeFromString<ReaderChapterManifest>(content)
        }
        if (manifest != null && manifest.version != ReaderChapterManifest.CURRENT_VERSION) {
            diskCache.remove(ReaderCacheNamespace.CHAPTER_MANIFEST, key)
            return null
        }
        return manifest
    }

    /** Read and verify the logical chapter index. */
    private fun readIndex(key: String): ReaderChapterCacheIndex? {
        val index = readJson(ReaderCacheNamespace.CHAPTER_INDEX, key) { content ->
            json.decodeFromString<ReaderChapterCacheIndex>(content)
        }
        if (index != null && index.version != ReaderChapterCacheIndex.CURRENT_VERSION) {
            diskCache.remove(ReaderCacheNamespace.CHAPTER_INDEX, key)
            return null
        }
        return index
    }

    /** Read and verify the chapter identity index under the manga. */
    private fun readMangaIndex(key: String): ReaderMangaCacheIndex? {
        val index = readJson(ReaderCacheNamespace.CHAPTER_INDEX, key) { content ->
            json.decodeFromString<ReaderMangaCacheIndex>(content)
        }
        if (index != null && index.version != ReaderMangaCacheIndex.CURRENT_VERSION) {
            diskCache.remove(ReaderCacheNamespace.CHAPTER_INDEX, key)
            return null
        }
        return index
    }

    /** Decode cached JSON; corrupted content will be removed from the index. */
    private fun <T> readJson(
        namespace: ReaderCacheNamespace,
        key: String,
        decode: (String) -> T,
    ): T? {
        return try {
            diskCache.open(namespace, key)?.bufferedReader()?.use { reader -> decode(reader.readText()) }
        } catch (_: SerializationException) {
            diskCache.remove(namespace, key)
            null
        } catch (_: IllegalArgumentException) {
            diskCache.remove(namespace, key)
            null
        } catch (_: IOException) {
            diskCache.remove(namespace, key)
            null
        }
    }

    /** Restore the cached manifest to the plugin page model. */
    private fun ReaderChapterManifest.toSourcePages(): List<Page> {
        return pages.map { page -> Page(page.index, page.url, page.imageUrl) }
    }

    /** Create a stable key for the plugin image in the unified page space. */
    private fun pluginPageKey(sourceId: Long, imageUrl: String): String {
        return "$sourceId$KEY_SEPARATOR$imageUrl"
    }

    /** Generate content version IDs using the order of the source pages, preventing the mixing of pages from different versions. */
    private fun createVariantKey(
        variantKind: ReaderCacheVariantKind,
        sourceKey: String,
        pages: List<ReaderCachedPage>,
    ): String {
        return buildString {
            append(variantKind.name)
            append(KEY_SEPARATOR)
            append(sourceKey)
            pages.forEach { page ->
                append(KEY_SEPARATOR)
                append(page.index)
                append(KEY_SEPARATOR)
                append(page.url)
                append(KEY_SEPARATOR)
                append(page.imageUrl.orEmpty())
                append(KEY_SEPARATOR)
                append(page.cacheKey)
            }
        }.encodeUtf8().sha256().hex()
    }

    companion object {
        private const val KEY_SEPARATOR = "\u0000"
        private const val PLUGIN_PAGE_LIST_FRESH_MILLIS = 60L * 60 * 1000
    }
}

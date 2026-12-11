package com.xyoye.mihon.cache

import com.xyoye.mihon.content.ChapterIdentityCandidate
import com.xyoye.mihon.content.ChapterIdentityResolver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.model.Page
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import tachiyomi.domain.chapter.model.Chapter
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
     */
    fun savePluginManifest(mangaTitle: String, chapter: Chapter, sourceId: Long, pages: List<Page>) {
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
     */
    fun saveThirdPartyManifest(
        mangaTitle: String,
        chapter: Chapter,
        sourceKey: String,
        pages: List<ReaderCachedPage>,
    ) {
        saveManifest(
            mangaTitle = mangaTitle,
            chapter = chapter,
            variantKind = ReaderCacheVariantKind.THIRD_PARTY,
            sourceKey = sourceKey,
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

    /** Open the body cache of the page specified in the manifest. */
    fun openCachedPage(page: ReaderCachedPage): InputStream? {
        return diskCache.open(ReaderCacheNamespace.PAGE, page.cacheKey)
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

    /** Save the plugin page body to the unified page space. */
    fun openOrCacheThirdPartyPage(
        cacheKey: String,
        expectedLength: Long?,
        source: () -> InputStream,
    ): InputStream {
        return diskCache.openOrCache(
            namespace = ReaderCacheNamespace.PAGE,
            key = cacheKey,
            expectedLength = expectedLength,
            source = source,
        )
    }

    /** Save a content version and register it in the logical chapter index. */
    private fun saveManifest(
        mangaTitle: String,
        chapter: Chapter,
        variantKind: ReaderCacheVariantKind,
        sourceKey: String,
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
            val retained = variants.take(MAX_VARIANTS_PER_CHAPTER)
            if (writeIndex(indexKey, ReaderChapterCacheIndex(variants = retained))) {
                variants.drop(MAX_VARIANTS_PER_CHAPTER).forEach { dropped ->
                    diskCache.remove(ReaderCacheNamespace.CHAPTER_MANIFEST, dropped.manifestKey)
                }
            }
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
        val index = readMangaIndex(mangaKey) ?: ReaderMangaCacheIndex()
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
        if (!writeMangaIndex(mangaKey, index.copy(chapters = index.chapters + created))) return null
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
        if (updated == current) return
        writeMangaIndex(
            mangaKey,
            index.copy(chapters = index.chapters.map { item -> if (item.id == chapterId) updated else item }),
        )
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
        private const val MAX_VARIANTS_PER_CHAPTER = 8
    }
}

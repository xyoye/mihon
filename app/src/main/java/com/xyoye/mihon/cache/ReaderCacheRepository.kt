package com.xyoye.mihon.cache

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.model.Page
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import tachiyomi.domain.chapter.model.Chapter
import java.io.IOException
import java.io.InputStream

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Manages plugin and third-party pages and offline chapter manifests on the unified disk cache.
 */
@Inject
@SingleIn(AppScope::class)
class ReaderCacheRepository(
    private val diskCache: ReaderDiskCache,
    private val json: Json,
) {
    /**
     * Get the best cached version that contains at least one page of readable text.
     *
     * @return Cleanup results.
     */
    fun stats(): ReaderCacheStats = diskCache.stats()

    /**
     * Clear the reader cache according to the range selected on the settings page.
     *
     * @param scope Scope of cleanup.
     * @return Cleanup results.
     */
    fun clear(scope: ReaderCacheClearScope): ReaderCacheClearResult = diskCache.clear(scope)

    /**
     * Clear the reader cache according to the range selected on the settings page.
     *
     * @return Cleanup results.
     */
    fun clearAll(): ReaderCacheClearResult = diskCache.clear(ReaderCacheClearScope.ALL)

    /** Immediately converge the cache based on the current capacity and retention time. */
    fun trim() = diskCache.trim()

    /**
     * Get the list of pages for which the current plugin is still within the freshness period of the online page list.
     *
     * @param chapter Chapter information.
     * @return List of fresh pages; returns null if it does not exist or needs to be refreshed.
     */
    fun getFreshPluginPages(chapter: Chapter): List<Page>? {
        val manifest = readManifest(ReaderCacheNamespace.PLUGIN_MANIFEST, chapterKey(chapter)) ?: return null
        if (manifest.sourceKind != ReaderCacheSourceKind.PLUGIN) return null
        val ageMillis = System.currentTimeMillis() - manifest.updatedAtMillis
        if (ageMillis < 0L || ageMillis >= PLUGIN_PAGE_LIST_FRESH_MILLIS) return null
        return manifest.toSourcePages()
    }

    /**
     * Get the list of pages most recently saved by the current plugin, without requiring the online page list to still be fresh.
     *
     * @param chapter Chapter information.
     * @return List of saved pages; returns null if none exist.
     */
    fun getPluginPages(chapter: Chapter): List<Page>? {
        val manifest = readManifest(ReaderCacheNamespace.PLUGIN_MANIFEST, chapterKey(chapter)) ?: return null
        return manifest.takeIf { it.sourceKind == ReaderCacheSourceKind.PLUGIN }?.toSourcePages()
    }

    /**
     * Save the page order of the plugin chapter and the image cache mapping.
     *
     * @param chapter Chapter information.
     * @param sourceId Plugin source primary key.
     * @param pages Page list.
     */
    fun savePluginManifest(chapter: Chapter, sourceId: Long, pages: List<Page>) {
        val manifest = ReaderChapterManifest(
            sourceKind = ReaderCacheSourceKind.PLUGIN,
            updatedAtMillis = System.currentTimeMillis(),
            pages = pages.map { page ->
                ReaderCachedPage(
                    index = page.index,
                    url = page.url,
                    imageUrl = page.imageUrl,
                    namespace = ReaderCacheNamespace.PLUGIN_PAGE,
                    cacheKey = page.imageUrl?.let { pluginPageKey(sourceId, it) }.orEmpty(),
                )
            },
        )
        writeManifest(ReaderCacheNamespace.PLUGIN_MANIFEST, chapterKey(chapter), manifest)
    }

    /**
     * Save the order of third-party chapter pages and the mapping of remote page caches.
     *
     * @param chapter Chapter information.
     * @param pages Third-party page cache mapping.
     */
    fun saveThirdPartyManifest(chapter: Chapter, pages: List<ReaderCachedPage>) {
        val manifest = ReaderChapterManifest(
            sourceKind = ReaderCacheSourceKind.THIRD_PARTY,
            updatedAtMillis = System.currentTimeMillis(),
            pages = pages,
        )
        writeManifest(ReaderCacheNamespace.THIRD_PARTY_MANIFEST, chapterKey(chapter), manifest)
    }

    /**
     * Get the latest content version that can be read completely from the disk.
     *
     * @param chapter Chapter information.
     * @return The latest manifest where all page bodies exist; returns null when there is no complete candidate.
     */
    fun getCompleteManifest(chapter: Chapter): ReaderChapterManifest? {
        val key = chapterKey(chapter)
        return sequenceOf(
            readManifest(ReaderCacheNamespace.PLUGIN_MANIFEST, key),
            readManifest(ReaderCacheNamespace.THIRD_PARTY_MANIFEST, key),
        )
            .filterNotNull()
            .filter { manifest ->
                manifest.pages.isNotEmpty() && manifest.pages.all { page ->
                    containsCachedPage(page)
                }
            }
            .maxByOrNull(ReaderChapterManifest::updatedAtMillis)
    }

    /**
     * Get any content version of the chapter that was most recently saved, without requiring the page body to be complete.
     *
     * @param chapter Chapter information.
     * @return Manifest of recently updated chapters; returns null if there is no manifest.
     */
    fun getLatestManifest(chapter: Chapter): ReaderChapterManifest? {
        val key = chapterKey(chapter)
        return sequenceOf(
            readManifest(ReaderCacheNamespace.PLUGIN_MANIFEST, key),
            readManifest(ReaderCacheNamespace.THIRD_PARTY_MANIFEST, key),
        ).filterNotNull().maxByOrNull(ReaderChapterManifest::updatedAtMillis)
    }

    /**
     * Checks whether a page body referenced by the manifest is still valid.
     *
     * @param pages Third-party page cache mapping.
     * @return Returns true when the page exists and has not expired.
     */
    fun containsCachedPage(page: ReaderCachedPage): Boolean {
        return page.cacheKey.isNotEmpty() && diskCache.contains(page.namespace, page.cacheKey)
    }

    /**
     * Check if the chapter has a complete and readable disk cache.
     *
     * @param chapter Chapter information.
     * @return Returns true when there is a complete manifest and the full text of all pages.
     */
    fun isChapterFullyCached(chapter: Chapter): Boolean = getCompleteManifest(chapter) != null

    /**
     * Delete historical manifests and page bodies that have lost their index references.
     *
     * @param pages Third-party page cache mapping.
     * @return List of saved pages; returns null if none exist.
     */
    fun openCachedPage(page: ReaderCachedPage): InputStream? {
        return diskCache.open(page.namespace, page.cacheKey)
    }

    /**
     * Check whether the third-party page already exists in the unified page cache.
     *
     * @param sourceId Plugin source primary key.
     * @param pages Page list.
     * @return Returns true when the page allows writing to the unified cache.
     */
    fun containsPluginPage(sourceId: Long, imageUrl: String): Boolean {
        return diskCache.contains(ReaderCacheNamespace.PLUGIN_PAGE, pluginPageKey(sourceId, imageUrl))
    }

    /**
     * Save the page order of the plugin chapter and the image cache mapping.
     *
     * @param sourceId Plugin source primary key.
     * @param pages Page list.
     * @return List of saved pages; returns null if none exist.
     */
    fun openPluginPage(sourceId: Long, imageUrl: String): InputStream? {
        return diskCache.open(ReaderCacheNamespace.PLUGIN_PAGE, pluginPageKey(sourceId, imageUrl))
    }

    /**
     * Save the page order of the plugin chapter and the image cache mapping.
     *
     * @param sourceId Plugin source primary key.
     * @param pages Page list.
     * @param pages Page list.
     * @return Returns true when the page allows writing to the unified cache.
     */
    fun putPluginPage(sourceId: Long, imageUrl: String, input: InputStream): Boolean {
        return diskCache.put(ReaderCacheNamespace.PLUGIN_PAGE, pluginPageKey(sourceId, imageUrl)) { output ->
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
     * @param source Function to create a third-party page source stream.
     * @return Cached input stream or source input stream that can be submitted to the cache after being fully read.
     */
    fun openOrCacheThirdPartyPage(
        cacheKey: String,
        expectedLength: Long?,
        source: () -> InputStream,
    ): InputStream {
        return diskCache.openOrCache(
            namespace = ReaderCacheNamespace.THIRD_PARTY_PAGE,
            key = cacheKey,
            expectedLength = expectedLength,
            source = source,
        )
    }

    /** Write the content version manifest. */
    private fun writeManifest(
        namespace: ReaderCacheNamespace,
        key: String,
        manifest: ReaderChapterManifest,
    ) {
        val bytes = json.encodeToString(manifest).encodeToByteArray()
        diskCache.put(namespace, key) { output -> output.write(bytes) }
    }

    /** Write the content version manifest. */
    private fun readManifest(namespace: ReaderCacheNamespace, key: String): ReaderChapterManifest? {
        val manifest = try {
            diskCache.open(namespace, key)?.bufferedReader()?.use { reader ->
                json.decodeFromString<ReaderChapterManifest>(reader.readText())
            }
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
        if (manifest != null && manifest.version != ReaderChapterManifest.CURRENT_VERSION) {
            diskCache.remove(namespace, key)
            return null
        }
        return manifest
    }

    /** Restore the cached manifest to the plugin page model. */
    private fun ReaderChapterManifest.toSourcePages(): List<Page> {
        return pages.map { page -> Page(page.index, page.url, page.imageUrl) }
    }

    /** Create a stable key for the plugin image in the unified page space. */
    private fun pluginPageKey(sourceId: Long, imageUrl: String): String {
        return "$sourceId$KEY_SEPARATOR$imageUrl"
    }

    /** Create a stable key for the plugin image in the unified page space. */
    private fun chapterKey(chapter: Chapter): String = "${chapter.mangaId}$KEY_SEPARATOR${chapter.url}"

    companion object {
        private const val KEY_SEPARATOR = "\u0000"
        private const val PLUGIN_PAGE_LIST_FRESH_MILLIS = 60L * 60 * 1000
    }
}

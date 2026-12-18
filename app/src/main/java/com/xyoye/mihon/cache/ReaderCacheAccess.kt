package com.xyoye.mihon.cache

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.model.Page
import okhttp3.Response
import tachiyomi.domain.chapter.model.Chapter
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Provides a stable access interface for the plugin page list and the unified reader cache.
 */
@Inject
@SingleIn(AppScope::class)
open class ReaderCacheAccess(
    // Unify persistent indexing and body storage.
    private val repository: ReaderCacheRepository,
) {
    /**
     * Get a list of plugin pages that are still within the freshness period of the online page list.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @param sourceId Primary key of the current plugin source.
     * @return Page list.
     * @throws FileNotFoundException Thrown when the page list does not exist or needs to be refreshed online.
     */
    fun getFreshPageListFromCache(mangaTitle: String, chapter: Chapter, sourceId: Long): List<Page> {
        return repository.getFreshPluginPages(mangaTitle, chapter, sourceId)
            ?: throw FileNotFoundException("Fresh page list is unavailable")
    }

    /**
     * Get the most recently saved list of plugin pages, allowing the list to exceed the freshness period of the online page list.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @param sourceId Primary key of the current plugin source.
     * @return Page list.
     * @throws FileNotFoundException Thrown when the page list does not exist.
     */
    fun getPageListFromCache(mangaTitle: String, chapter: Chapter, sourceId: Long): List<Page> {
        return repository.getPluginPages(mangaTitle, chapter, sourceId)
            ?: throw FileNotFoundException("Page list is unavailable")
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
    fun putPageListToCache(
        mangaTitle: String,
        chapter: Chapter,
        sourceId: Long,
        pages: List<Page>,
        sourceLabel: String? = null,
    ) {
        repository.savePluginManifest(mangaTitle, chapter, sourceId, pages, sourceLabel)
    }

    /**
     * Check whether the plugin image is located in the unified disk cache.
     *
     * @param sourceId Plugin source primary key.
     * @param imageUrl Image address.
     * @return Returns true when the image cache is valid.
     */
    fun isImageInCache(sourceId: Long, imageUrl: String): Boolean {
        return repository.containsPluginPage(sourceId, imageUrl)
    }

    /**
     * Open the plugin image cache and hold the read lease.
     *
     * @param sourceId Plugin source primary key.
     * @param imageUrl Image address.
     * @return Image input stream; returns null when the cache does not exist.
     */
    fun openImage(sourceId: Long, imageUrl: String): InputStream? {
        return repository.openPluginPage(sourceId, imageUrl)
    }

    /**
     * Saves the plugin image response to the unified disk cache.
     *
     * @param sourceId Plugin source primary key.
     * @param imageUrl Image address.
     * @param response Plugin image response. The response will be closed after the method is completed.
     * @return Returns true when the image is successfully submitted to the cache.
     */
    fun putImageToCache(sourceId: Long, imageUrl: String, response: Response): Boolean {
        return response.body.use { body ->
            repository.putPluginPage(sourceId, imageUrl, body.byteStream())
        }
    }

    /**
     * Get the latest manifest of chapters that can be read entirely from the cache.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @return Complete manifest of chapters; returns null if any page is missing.
     */
    fun getCompleteManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return repository.getCompleteManifest(mangaTitle, chapter)
    }

    /**
     * Get the most recently saved plugin or third-party manifest for the chapter.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @return Most recently updated manifest; returns null if it does not exist.
     */
    fun getLatestManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return repository.getLatestManifest(mangaTitle, chapter)
    }

    /**
     * Get the best cached chapter manifest that contains at least one page of text.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @return Can be used for a cache-only reading manifest with empty page placeholders; returns null when there is no cached text.
     */
    fun getReadableManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return repository.getReadableManifest(mangaTitle, chapter)
    }

    /**
     * Check whether the single-page body exists in the chapter manifest.
     *
     * @param page Page cache mapping.
     * @return Returns true when the page body is valid.
     */
    fun isPageInCache(page: ReaderCachedPage): Boolean {
        return repository.containsCachedPage(page)
    }

    /**
     * Open the specified page from the complete chapter manifest.
     *
     * @param page Page cache mapping.
     * @return Page stream with read lease; returns null if the body does not exist.
     */
    fun openCachedPage(page: ReaderCachedPage): InputStream? {
        return repository.openCachedPage(page)
    }

    /**
     * Check whether the chapter manifest and all page bodies are complete.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter information.
     * @return Returns true when the chapter can be opened entirely from the cache.
     */
    fun isChapterFullyCached(mangaTitle: String, chapter: Chapter): Boolean {
        return repository.isChapterFullyCached(mangaTitle, chapter)
    }

    /** Check whether at least one page of text in the chapter can be read from the cache. */
    fun hasReadableChapterCache(mangaTitle: String, chapter: Chapter): Boolean {
        return repository.hasReadableChapterCache(mangaTitle, chapter)
    }

    /**
     * Clear all reading caches for plugin sources and third-party sources.
     *
     * @return Number of entries that have been cleared or marked for delayed clearing.
     */
    fun clear(): Int = repository.clearAll().entryCount
}

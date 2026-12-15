package eu.kanade.tachiyomi.data.cache

import com.xyoye.mihon.cache.ReaderCacheRepository
import com.xyoye.mihon.cache.ReaderCachedPage
import com.xyoye.mihon.cache.ReaderChapterManifest
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.model.Page
import okhttp3.Response
import tachiyomi.domain.chapter.model.Chapter
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Class used to access plugin chapter pages through the unified reader cache.
 *
 * @param repository unified reader cache repository.
 */
@Inject
@SingleIn(AppScope::class)
class ChapterCache(
    private val repository: ReaderCacheRepository,
) {
    /**
     * Gets a plugin page list that remains within its network freshness period.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter metadata.
     * @param sourceId Current plugin source key.
     * @return Page list.
     * @throws FileNotFoundException When the page list is absent or requires a network refresh.
     */
    fun getFreshPageListFromCache(mangaTitle: String, chapter: Chapter, sourceId: Long): List<Page> {
        return repository.getFreshPluginPages(mangaTitle, chapter, sourceId)
            ?: throw FileNotFoundException("Fresh page list is unavailable")
    }

    /**
     * Gets the most recently saved plugin page list even when it exceeds network freshness.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter metadata.
     * @param sourceId Current plugin source key.
     * @return Page list.
     * @throws FileNotFoundException When the page list is absent.
     */
    fun getPageListFromCache(mangaTitle: String, chapter: Chapter, sourceId: Long): List<Page> {
        return repository.getPluginPages(mangaTitle, chapter, sourceId)
            ?: throw FileNotFoundException("Page list is unavailable")
    }

    /**
     * Saves plugin chapter page order and image cache mappings.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter metadata.
     * @param sourceId Plugin source key.
     * @param pages Page list.
     * @param sourceLabel Plugin source-name snapshot.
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
     * Checks whether a plugin image exists in the unified disk cache.
     *
     * @param sourceId Plugin source key.
     * @param imageUrl Image URL.
     * @return True when the image cache entry is valid.
     */
    fun isImageInCache(sourceId: Long, imageUrl: String): Boolean {
        return repository.containsPluginPage(sourceId, imageUrl)
    }

    /**
     * Opens a plugin image cache entry while holding a read lease.
     *
     * @param sourceId Plugin source key.
     * @param imageUrl Image URL.
     * @return The image input stream, or null when the cache entry does not exist.
     */
    fun openImage(sourceId: Long, imageUrl: String): InputStream? {
        return repository.openPluginPage(sourceId, imageUrl)
    }

    /**
     * Saves a plugin image response into the unified disk cache.
     *
     * @param sourceId Plugin source key.
     * @param imageUrl Image URL.
     * @param response Plugin image response whose body is closed when the method completes.
     * @return True when the image is committed to cache successfully.
     */
    fun putImageToCache(sourceId: Long, imageUrl: String, response: Response): Boolean {
        return response.body.use { body ->
            repository.putPluginPage(sourceId, imageUrl, body.byteStream())
        }
    }

    /**
     * Gets the newest chapter manifest that can be read entirely from cache.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter metadata.
     * @return A complete chapter manifest, or null when any page is missing.
     */
    fun getCompleteManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return repository.getCompleteManifest(mangaTitle, chapter)
    }

    /**
     * Gets the most recently saved plugin or third-party manifest for a chapter.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter metadata.
     * @return The most recently updated manifest, or null when none exists.
     */
    fun getLatestManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return repository.getLatestManifest(mangaTitle, chapter)
    }

    /**
     * Gets the best cached chapter manifest containing at least one page body.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter metadata.
     * @return A manifest usable for cache-only reading with missing-page placeholders, or null when no page body is cached.
     */
    fun getReadableManifest(mangaTitle: String, chapter: Chapter): ReaderChapterManifest? {
        return repository.getReadableManifest(mangaTitle, chapter)
    }

    /**
     * Checks whether a page body referenced by a chapter manifest exists.
     *
     * @param page Page cache mapping.
     * @return True when the page body is valid.
     */
    fun isPageInCache(page: ReaderCachedPage): Boolean {
        return repository.containsCachedPage(page)
    }

    /**
     * Opens a specified page from a complete chapter manifest.
     *
     * @param page Page cache mapping.
     * @return A page stream holding a read lease, or null when the body is absent.
     */
    fun openCachedPage(page: ReaderCachedPage): InputStream? {
        return repository.openCachedPage(page)
    }

    /**
     * Checks whether the chapter manifest and all page bodies are complete.
     *
     * @param mangaTitle Manga title.
     * @param chapter Chapter metadata.
     * @return True when the chapter can be opened entirely from cache.
     */
    fun isChapterFullyCached(mangaTitle: String, chapter: Chapter): Boolean {
        return repository.isChapterFullyCached(mangaTitle, chapter)
    }

    /** Checks whether at least one chapter page body can be read from cache. */
    fun hasReadableChapterCache(mangaTitle: String, chapter: Chapter): Boolean {
        return repository.hasReadableChapterCache(mangaTitle, chapter)
    }

    /**
     * Clears all reader cache content from plugin and third-party sources.
     *
     * @return Number of entries removed or marked for deferred cleanup.
     */
    fun clear(): Int = repository.clearAll().entryCount
}

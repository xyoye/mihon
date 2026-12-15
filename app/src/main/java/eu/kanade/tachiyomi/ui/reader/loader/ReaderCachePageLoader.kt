package eu.kanade.tachiyomi.ui.reader.loader

import com.xyoye.mihon.cache.ReaderChapterManifest
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import java.io.FileNotFoundException
import java.io.IOException

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/12
 * desc  : Marks uncached pages that retain their original positions during cache-only reading.
 */
internal class ReaderCacheMissingPageException(message: String) : IOException(message)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Loads every page from the unified reader disk cache according to an offline chapter manifest.
 */
internal class ReaderCachePageLoader(
    private val manifest: ReaderChapterManifest,
    private val chapterCache: ChapterCache,
    private val missingPageText: (Int) -> String,
) : PageLoader() {
    // Reader cache is not a download directory, so reader behavior still treats these as online pages.
    override var isLocal: Boolean = false

    /**
     * Converts an offline chapter manifest into reader pages.
     *
     * @return Readable pages ordered by the manifest.
     */
    override suspend fun getPages(): List<ReaderPage> {
        return manifest.pages.mapIndexed { position, cachedPage ->
            val isCached = chapterCache.isPageInCache(cachedPage)
            ReaderPage(
                index = cachedPage.index,
                url = if (isCached) cachedPage.url else "",
                imageUrl = if (isCached) cachedPage.imageUrl else null,
            ) {
                if (!isCached) {
                    // Show missing pages with the reader's centered message layout so synthetic images never enter decoding or page navigation.
                    throw ReaderCacheMissingPageException(missingPageText(position + 1))
                } else {
                    chapterCache.openCachedPage(cachedPage)
                        ?: throw FileNotFoundException("Reader cache page was removed")
                }
            }.apply {
                status = Page.State.Ready
            }
        }
    }
}

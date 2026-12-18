package com.xyoye.mihon.reader

import com.xyoye.mihon.cache.ReaderCacheAccess
import com.xyoye.mihon.cache.ReaderChapterManifest
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import java.io.FileNotFoundException
import java.io.IOException

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/12
 * desc  : Represents an uncached placeholder page that preserves its original position during cache-only reading.
 */
internal class ReaderCacheMissingPageException(message: String) : IOException(message)

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/11
 * desc  : Loads an offline chapter manifest entirely from the unified reader disk cache.
 */
internal class ReaderCachePageLoader(
    private val manifest: ReaderChapterManifest,
    private val chapterCache: ReaderCacheAccess,
    private val missingPageText: (Int) -> String,
) : PageLoader() {
    // Read caches are not downloadable directories, so reader behaviour is still processed on the online page.
    override var isLocal: Boolean = false

    /**
     * Converts the offline chapter manifest to a reader page.
     *
     * @return Readable pages in order of listing.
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
                    // A missing page is displayed through the reader ' s existing middle-difficult layout to avoid counterfeit pictures entering the decoding and page-cutting process.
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

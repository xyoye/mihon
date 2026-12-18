package com.xyoye.mihon.reader

import com.xyoye.mihon.cache.ReaderCacheRepository
import eu.kanade.tachiyomi.data.cache.CoverCache
import tachiyomi.domain.manga.model.Manga

/**
 * Copies covers already present in the upstream cover cache into the unified reader cache while reading.
 *
 * Cover caching must not interrupt chapter reading. A remote cover that is not yet available can be retried during later reading or cache-management access.
 *
 * @param manga A manga currently read.
 * @param coverCache Upstream cover cache.
 */
fun ReaderCacheRepository.captureMangaCover(manga: Manga, coverCache: CoverCache) {
    val coverFile = if (coverCache.hasCustomCover(manga.id)) {
        // Custom cover represents a clear choice by the user and should take precedence over the ordinary cover provided by the plugin.
        coverCache.getCustomCoverFile(manga.id)
    } else {
        // The ordinary cover is copied only when it has been written by the upstream cover loader, avoiding additional networking during the initial reading.
        coverCache.getCoverFile(manga.thumbnailUrl)
    }
    if (coverFile?.isFile != true) return
    runCatching {
        coverFile.inputStream().use { input -> putMangaCover(manga.title, input) }
    }
}

package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.model.ContentSourceKind

/**
 * Determines whether, after auto-reading the selected source, the corresponding page cache of the source should be given priority.
 *
 * Only the relative location of the cache to the current source is compared; if any source is missing, no priority is given to the cache treatment to avoid an unusual configuration bypassing the source.
 *
 * @param sourceKind The current intended plugin source or third-party source type.
 * @return Returns true when the current source exists.
 */
internal fun List<ContentSourceKind>.shouldPreferReaderCache(sourceKind: ContentSourceKind): Boolean {
    val cacheIndex = indexOf(ContentSourceKind.CACHE)
    val sourceIndex = indexOf(sourceKind)
    return cacheIndex >= 0 && sourceIndex >= 0 && cacheIndex < sourceIndex
}

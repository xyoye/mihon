package com.xyoye.mihon.cache

/**
 * Select a cache-only reading recovery target from the currently readable cached chapters.
 *
 * @param restoredChapterId The stable identity of the current chapter saved before process reclamation.
 * @param initialChapterId The stable identity of the chapter when entering the reader for the first time.
 * @param availableChapterIds The stable identity of the chapter that can still be read from the current source.
 * @return Prioritize restoring the current chapter, then revert to the initial entry point; return null if neither is available.
 */
internal fun selectCachedChapterIdentity(
    restoredChapterId: String?,
    initialChapterId: String,
    availableChapterIds: Set<String>,
): String? {
    if (restoredChapterId in availableChapterIds) {
        // When the current chapter is still readable, maintain the position before the process was reclaimed.
        return restoredChapterId
    }
    if (initialChapterId in availableChapterIds) {
        // When the current chapter has expired, revert to the initial entry point to prevent the temporary numeric ID from pointing to other chapters.
        return initialChapterId
    }
    // When both stable identities are unavailable, the reader is tasked with displaying the initialization failure.
    return null
}

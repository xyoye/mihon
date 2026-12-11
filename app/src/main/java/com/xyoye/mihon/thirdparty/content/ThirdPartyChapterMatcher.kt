package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.content.ChapterIdentityCandidate
import com.xyoye.mihon.content.ChapterIdentityMatchLevel
import com.xyoye.mihon.content.ChapterIdentityResolver
import com.xyoye.mihon.thirdparty.model.ThirdPartyChapterMatchLevel
import com.xyoye.mihon.thirdparty.webdav.WebDavResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.domain.chapter.model.Chapter

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Matches a current chapter to third-party resource names using fixed priority tiers.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyChapterMatcher(
    private val identityResolver: ChapterIdentityResolver,
) {

    /**
     * Select the resources for the current chapter from the name of the remote resource.
     *
     * @param mangaTitle Manga title.
     * @param chapter Local chapter information.
     * @param resourceNames The name of the remote resource that has been verified with the format and size.
     * @param index An index of manga that is maintained by App uploads.
     * @return Match results; returns null when no candidate is available.
     */
    fun match(
        mangaTitle: String,
        chapter: Chapter,
        resourceNames: Collection<String>,
        index: ThirdPartyMangaIndex = ThirdPartyMangaIndex(),
    ): ThirdPartyChapterMatch? {
        val candidates = resourceNames.distinct().map { resourceName ->
            val semanticKeys = index.entries
                .filter { entry -> resourceName == entry.resourceName || resourceName in entry.aliases }
                .mapTo(mutableSetOf(), ThirdPartyChapterIndexEntry::key)
            ChapterIdentityCandidate(
                id = resourceName,
                names = setOf(resourceName),
                semanticKeys = semanticKeys,
            )
        }
        val match = identityResolver.match(mangaTitle, chapter, candidates) ?: return null
        return ThirdPartyChapterMatch(
            resourceName = match.candidate.id,
            level = match.level.toThirdPartyLevel(),
            candidateCount = match.candidateCount,
        )
    }

    /**
     * Generates cross-plugin index keys for chapters uploaded by App.
     *
     * @param mangaTitle Manga title.
     * @param chapter Local chapter information.
     * @return Regular chapter keys; returns null when the number cannot be confirmed.
     */
    fun createSemanticKey(mangaTitle: String, chapter: Chapter): String? {
        return identityResolver.createSemanticKey(mangaTitle, chapter)
    }

    /**
     * Returns the current name and historical alias that you can write to the index.
     *
     * @param chapter Local chapter information.
     * @return Remove the chapter resource name.
     */
    fun createIndexAliases(chapter: Chapter): Set<String> {
        return identityResolver.createNameCandidates(chapter).toSet()
    }

    /** Convert the public matching level to a third-party diagnostic model. */
    private fun ChapterIdentityMatchLevel.toThirdPartyLevel(): ThirdPartyChapterMatchLevel {
        return when (this) {
            // The current official name is identical.
            ChapterIdentityMatchLevel.CURRENT_NAME -> ThirdPartyChapterMatchLevel.CURRENT_NAME

            // Mihon History name is identical.
            ChapterIdentityMatchLevel.LEGACY_NAME -> ThirdPartyChapterMatchLevel.LEGACY_NAME

            // App-registered semantic index hit.
            ChapterIdentityMatchLevel.INDEX -> ThirdPartyChapterMatchLevel.INDEX

            // Normalized name.
            ChapterIdentityMatchLevel.NORMALIZED_NAME -> ThirdPartyChapterMatchLevel.NORMALIZED_NAME

            // Chapter semantic inference of consistency.
            ChapterIdentityMatchLevel.SEMANTIC -> ThirdPartyChapterMatchLevel.SEMANTIC
        }
    }
}

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Match results for third-party chapter resources
 */
data class ThirdPartyChapterMatch(
    // The name of the remote resource that was eventually selected.
    val resourceName: String,
    // The rule level used for hit resources.
    val level: ThirdPartyChapterMatchLevel,
    // Number of candidates participating in stable ordering at the selected match tier.
    val candidateCount: Int = 1,
)

/**
 * Filter temporary files, empty CBZs and unsupported ordinary files.
 *
 * @return Participating in remote resources for chapter matching.
 */
internal fun Collection<WebDavResource>.validChapterResources(): List<WebDavResource> {
    return filter { resource ->
        val name = resource.displayName
        when {
            name.endsWith(".part", ignoreCase = true) -> false
            name.endsWith("_tmp", ignoreCase = true) -> false
            resource.isDirectory -> true
            name.endsWith(".cbz", ignoreCase = true) -> (resource.contentLength ?: 0L) > 0L
            else -> false
        }
    }
}

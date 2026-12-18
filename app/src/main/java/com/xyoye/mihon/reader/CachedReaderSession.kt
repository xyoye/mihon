package com.xyoye.mihon.reader

import com.xyoye.mihon.cache.ReaderCacheRepository
import com.xyoye.mihon.cache.selectCachedChapterIdentity
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.ChapterRecognition
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import kotlin.time.Instant

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Holds cached model snapshots required to initialize cache-only reading without database records.
 */
data class CachedReaderSession(
    // Temporary manga.
    val manga: Manga,
    // Placeholder plugin source used by cache-only sessions.
    val source: StubSource,
    // List of chapters from the current source.
    val chapters: List<ReaderChapter>,
    // The current chapter after restoration.
    val initialChapter: ReaderChapter,
) {
    companion object {
        /**
         * Construct a reading session from a cache snapshot.
         *
         * @param readerCacheRepository Cache Repository.
         * @param request Source Constraint.
         * @param restoredChapterId Chapter Identity for Process Restoration.
         * @return A temporary model for the reader.
         */
        fun create(
            readerCacheRepository: ReaderCacheRepository,
            request: ReaderSourceRequest,
            restoredChapterId: String?,
        ): CachedReaderSession {
            val mangaIdentity = checkNotNull(request.cacheMangaIdentity)
            val initialCacheChapterId = checkNotNull(request.cacheChapterIdentity)
            val cachedManga = checkNotNull(readerCacheRepository.getCachedManga(mangaIdentity)) {
                "Requested cached manga is unavailable"
            }
            val syntheticManga = Manga.create().copy(
                id = CACHE_MANGA_ID,
                source = cachedManga.sourceId ?: CACHE_SOURCE_ID,
                title = cachedManga.title,
                thumbnailUrl = cachedManga.thumbnailUrl,
                viewerFlags = cachedManga.viewerFlags,
            )
            val syntheticSource = StubSource(
                id = syntheticManga.source,
                lang = "",
                name = "",
            )
            val cachedVariantKind = checkNotNull(request.cacheVariantKind)
            val cachedSourceKey = checkNotNull(request.cacheSourceKey)
            val sourceChapters = cachedManga.chapters.mapNotNull { cachedChapter ->
                // The source-level entrance retains only those chapters of the current source with readable caches and ensures that pre- and post-code navigation does not cross-source.
                val cachedSource = cachedChapter.sources.firstOrNull { source ->
                    source.variantKind == cachedVariantKind && source.sourceKey == cachedSourceKey
                } ?: return@mapNotNull null
                cachedChapter to cachedSource
            }
            val chapterList = sourceChapters.mapIndexed { index, (cachedChapter, cachedSource) ->
                val name = cachedSource.chapterName
                    ?.takeIf(String::isNotBlank)
                    ?: cachedChapter.names.minByOrNull(String::length).orEmpty()
                ReaderChapter(
                    Chapter.create().copy(
                        id = CACHE_CHAPTER_ID_BASE - index,
                        mangaId = CACHE_MANGA_ID,
                        dateFetch = Instant.fromEpochMilliseconds(
                            cachedSource.updatedAtMillis,
                        ),
                        sourceOrder = index.toLong(),
                        url = cachedChapter.id,
                        name = name,
                        chapterNumber = ChapterRecognition.parseChapterNumber(cachedManga.title, name),
                    ),
                )
            }.sortedWith(compareBy { chapter -> chapter.chapter.chapterNumber })
            val selectedChapterIdentity = selectCachedChapterIdentity(
                restoredChapterId = restoredChapterId,
                initialChapterId = initialCacheChapterId,
                availableChapterIds = chapterList.mapTo(mutableSetOf()) { chapter -> chapter.chapter.url },
            ) ?: error("Requested cached chapter is unavailable")
            val initialChapter = chapterList.first { chapter ->
                chapter.chapter.url == selectedChapterIdentity
            }

            return CachedReaderSession(syntheticManga, syntheticSource, chapterList, initialChapter)
        }
    }
}

private const val CACHE_MANGA_ID = -2L
private const val CACHE_SOURCE_ID = -2L
private const val CACHE_CHAPTER_ID_BASE = -10_000L

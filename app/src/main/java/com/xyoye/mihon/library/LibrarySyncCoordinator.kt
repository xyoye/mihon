package com.xyoye.mihon.library

import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanCacheStore
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanner
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.library.LibraryItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.source.service.SourceManager

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Projects cached third-party scan results onto library items without starting remote scans while scrolling or filtering.
 */
@Inject
class LibrarySyncCoordinator(
    private val preferences: LibrarySyncPreferences,
    private val sourcePreferences: ThirdPartySourcePreferences,
    private val scanCache: ThirdPartyMangaScanCacheStore,
    private val scanner: ThirdPartyMangaScanner,
    private val chapterRepository: ChapterRepository,
    private val sourceManager: SourceManager,
) {
    /**
     * Adds synchronization state and badge preferences to upstream library entries.
     *
     * @param items Upstream library-item flow.
     * @return Display items updated from chapter data, scan cache, and source configuration.
     */
    fun decorate(items: Flow<List<LibraryItem>>): Flow<List<LibraryItem>> {
        return items.flatMapLatest { library ->
            // Rebuild the directory-to-manga index only when enabled instances change.
            sourcePreferences.settings.changes().map { settings -> settings.instances.filter { it.enabled } }
                .distinctUntilChanged().flatMapLatest {
                    val sources = library.map { it.libraryManga.manga.source }.distinct()
                        .associateWith { sourceManager.getOrStub(it) }
                    val keysByManga = library.associate { item ->
                        val manga = item.libraryManga.manga
                        item.id to scanner.getCacheKeys(manga, sources.getValue(manga.source))
                    }
                    val mangaById = library.associateBy(LibraryItem::id)
                    // One remote directory may map to multiple local manga, so retain every mapping.
                    val mangaIdsByKey = mutableMapOf<String, MutableSet<Long>>()
                    keysByManga.forEach { (id, keys) ->
                        keys.forEach { key -> mangaIdsByKey.getOrPut(key) { mutableSetOf() }.add(id) }
                    }
                    val coverages = mutableMapOf<Long, ThirdPartyMangaSyncCoverage>()
                    var previousVersions: Map<String, Long>? = null
                    val states = scanCache.changes.map { versions ->
                        val previous = previousVersions
                        val affected = if (previous == null) {
                            // The first emission loads all persisted results; later emissions process only changed directories.
                            library
                        } else {
                            val affectedIds = versions.keys.asSequence()
                                .filter { versions[it] != previous[it] }
                                .flatMap { mangaIdsByKey[it].orEmpty().asSequence() }
                                .toSet()
                            affectedIds.mapNotNull(mangaById::get)
                        }
                        previousVersions = versions
                        coverages.putAll(loadStates(affected, sources))
                        coverages.toMap()
                    }.distinctUntilChanged()
                    combine(states, preferences.showBadge.changes()) { current, showBadge ->
                        library.map { item ->
                            val coverage = current[item.id] ?: ThirdPartyMangaSyncCoverage.Empty
                            item.copy(
                                syncState = LibrarySyncState.from(coverage),
                                badges = item.badges.copy(syncCoverage = coverage.takeIf { showBadge }),
                            )
                        }
                    }
                }
        }.flowOn(Dispatchers.IO)
    }

    /**
     * Loads chapters and calculates coverage only for manga whose remote directory has content.
     *
     * @param library Library items affected by this update.
     * @param sources Resolved plugin sources reused throughout the cache emission.
     * @return Updated coverage keyed by manga ID.
     */
    private suspend fun loadStates(
        library: List<LibraryItem>,
        sources: Map<Long, Source>,
    ): Map<Long, ThirdPartyMangaSyncCoverage> {
        // Skip chapter queries for manga with no cached remote resources; failed scans retain their last successful cache.
        val candidates = library.filter { item ->
            val manga = item.libraryManga.manga
            scanner.getCachedEntries(manga, sources.getValue(manga.source)).values
                .any { it.resourceNames.isNotEmpty() }
        }
        val chaptersByManga = candidates.map(LibraryItem::id).chunked(500)
            .flatMap { chapterRepository.getChaptersByMangaIds(it).entries }
            .associate { it.toPair() }
        val updated = library.associate { it.id to ThirdPartyMangaSyncCoverage.Empty }.toMutableMap()
        candidates.forEach { item ->
            val manga = item.libraryManga.manga
            val chapters = chaptersByManga[item.id].orEmpty()
            val snapshot = scanner.getCachedSnapshot(manga, chapters, sources.getValue(manga.source))
            updated[item.id] = ThirdPartyMangaSyncCoverage.from(
                chapters.mapTo(HashSet()) { it.id },
                snapshot.matchedChapterIds,
            )
        }
        return updated
    }
}

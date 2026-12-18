package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.lang.Hash
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Scans manga directories for each third-party instance and maps remote chapter names to local chapters.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyMangaScanner(
    private val preferences: ThirdPartySourcePreferences,
    private val cacheStore: ThirdPartyMangaScanCacheStore,
    private val downloadProvider: DownloadProvider,
    private val chapterMatcher: ThirdPartyChapterMatcher,
    private val indexStore: ThirdPartyMangaIndexStore,
    private val webDavClient: WebDavClient,
) {
    /**
     * Reads the current manga's local scan cache.
     *
     * @param manga Manga information.
     * @param chapters List of current chapters.
     * @param source Plugin source.
     * @return Scan snapshots that can be displayed immediately.
     */
    fun getCachedSnapshot(
        manga: Manga,
        chapters: List<Chapter>,
        source: Source,
    ): ThirdPartyMangaScanSnapshot {
        val context = createContext(manga, source)
        val entries = cacheStore.getEntries(context.cacheKeys)
        return createSnapshot(context, chapters, entries)
    }

    /**
     * Reads cached resources for enabled instances so library projection can skip manga with no remote records or changes.
     *
     * @param manga Manga information.
     * @param source Plugin source.
     * @return Cached resources grouped by enabled-instance key.
     */
    fun getCachedEntries(manga: Manga, source: Source): Map<String, ThirdPartyMangaScanCacheEntry> {
        val context = createContext(manga, source)
        return cacheStore.getEntries(context.cacheKeys)
    }

    /**
     * Creates the directory keys used to map library manga and recalculate only changed content.
     *
     * @param manga Manga information.
     * @param source Plugin source.
     * @return Stable cache keys for currently enabled instances.
     */
    fun getCacheKeys(manga: Manga, source: Source): Set<String> = createContext(manga, source).cacheKeys

    /**
     * Batches disk writes during a full-library scan while publishing directory state to observers immediately.
     *
     * @param block The full library scanning task for the current cycle.
     */
    suspend fun withBatchedCacheUpdates(block: suspend () -> Unit) = cacheStore.withBatchedPersistence(block)

    /**
     * Scans every enabled instance, listing each manga directory once.
     *
     * @param manga Manga information.
     * @param chapters List of current chapters.
     * @param source Plugin source.
     * @param session Optional full-library session that suppresses repeated requests to a failing source.
     * @return Snapshot after merging new results with retained cache for failed instances.
     */
    suspend fun scan(
        manga: Manga,
        chapters: List<Chapter>,
        source: Source,
        session: ThirdPartyScanSession? = null,
    ): ThirdPartyMangaScanSnapshot = supervisorScope {
        val context = createContext(manga, source)
        if (context.instances.isEmpty()) {
            return@supervisorScope ThirdPartyMangaScanSnapshot()
        }

        val baseline = cacheStore.getEntries(context.cacheKeys)
        val scannedAtMillis = System.currentTimeMillis()
        val results = context.instances.map { config ->
            async {
                val result = if (session == null) {
                    // A standalone detail scan retries independently and does not inherit full-library failure limits.
                    scanInstance(config, context, scannedAtMillis)
                } else {
                    // Retain cached results after the session stops requests to a failed instance.
                    session.request(config) { scanInstance(config, context, scannedAtMillis) }
                }
                config.id to result
            }
        }.awaitAll()
        val successfulEntries = results.mapNotNull { (_, result) -> result.getOrNull() }
        val failedSourceIds = results.mapNotNullTo(HashSet()) { (sourceId, result) ->
            sourceId.takeIf { result.isFailure }
        }
        // Read the merged snapshot under lock so it includes upload confirmations and retained failed-instance cache.
        val mergedEntries = cacheStore.merge(successfulEntries, context.cacheKeys, baseline)
        createSnapshot(
            context = context,
            chapters = chapters,
            entries = mergedEntries,
            failedSourceIds = failedSourceIds,
        )
    }

    /** Scans one instance and captures recoverable failures as Result. */
    private suspend fun scanInstance(
        config: ThirdPartySourceConfig,
        context: ScanContext,
        scannedAtMillis: Long,
    ): Result<ThirdPartyMangaScanCacheEntry> {
        return try {
            val resources = try {
                webDavClient.propFind(config, listOf(context.sourceDir, context.mangaDir), depth = 1)
            } catch (_: WebDavException.NotFound) {
                emptyList()
            }
            val validResources = resources.validChapterResources()
            val mangaIndex = if (validResources.isEmpty()) {
                ThirdPartyMangaIndex()
            } else {
                indexStore.loadOrEmpty(config, context.sourceDir, context.mangaDir)
            }
            Result.success(
                ThirdPartyMangaScanCacheEntry(
                    key = context.cacheKeyBySourceId.getValue(config.id),
                    resourceNames = validResources.mapTo(HashSet()) { it.displayName },
                    mangaIndex = mangaIndex,
                    scannedAtMillis = scannedAtMillis,
                ),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /** Creates scan context containing remote directory names and instance cache keys. */
    private fun createContext(manga: Manga, source: Source): ScanContext {
        val instances = preferences.settings.get().normalized().instances.filter(ThirdPartySourceConfig::enabled)
        val sourceDir = downloadProvider.getSourceDirName(source)
        val mangaDir = downloadProvider.getMangaDirName(manga.title)
        val cacheKeyBySourceId = instances.associate { config ->
            config.id to thirdPartyMangaScanCacheKey(config, sourceDir, mangaDir)
        }
        return ScanContext(instances, manga.title, sourceDir, mangaDir, cacheKeyBySourceId)
    }

    /** Maps cached remote resource names to local chapter IDs. */
    private fun createSnapshot(
        context: ScanContext,
        chapters: List<Chapter>,
        entries: Map<String, ThirdPartyMangaScanCacheEntry>,
        failedSourceIds: Set<String> = emptySet(),
    ): ThirdPartyMangaScanSnapshot {
        if (context.instances.isEmpty()) return ThirdPartyMangaScanSnapshot()
        val matchedChapterIdsBySourceId = context.instances.associate { instance ->
            val entry = entries[context.cacheKeyBySourceId.getValue(instance.id)]
            val resourceNames = entry?.resourceNames.orEmpty()
            val mangaIndex = entry?.mangaIndex ?: ThirdPartyMangaIndex()
            val matchedIds = chapters.mapNotNullTo(HashSet()) { chapter ->
                chapter.id.takeIf {
                    chapterMatcher.match(context.mangaTitle, chapter, resourceNames, mangaIndex) != null
                }
            }
            instance.id to matchedIds
        }
        return ThirdPartyMangaScanSnapshot(
            hasEnabledSources = true,
            hasEnabledDownloadSources = preferences.downloadFromThirdParty.get() &&
                context.instances.any(ThirdPartySourceConfig::downloadEnabled),
            matchedChapterIds = matchedChapterIdsBySourceId.values.flatMapTo(HashSet()) { it },
            matchedChapterIdsBySourceId = matchedChapterIdsBySourceId,
            failedSourceCount = failedSourceIds.size,
            failedSourceIds = failedSourceIds,
        )
    }

    /**
     * @author xyoye1997@outlook.com
     * @time 2026/12/07
     * @desc Remote directory and instance cache keys for a single manga scan.
     */
    private data class ScanContext(
        // A third-party instance currently in use.
        val instances: List<ThirdPartySourceConfig>,
        // The title of the current manga is used to exclude title text from the resource name.
        val mangaTitle: String,
        // Source directory name of the plugin generated by the Mihon rule.
        val sourceDir: String,
        // Manga directory name generated by Mihon rules.
        val mangaDir: String,
        // Map of third-party instance ID to cache key.
        val cacheKeyBySourceId: Map<String, String>,
    ) {
        // Cache keys for all instances currently enabled for the manga.
        val cacheKeys = cacheKeyBySourceId.values.toSet()
    }
}

/**
 * Generates the stable key shared by scans and upload confirmations; connection or directory changes naturally invalidate old matches.
 *
 * @param config Third-party instance configuration.
 * @param sourceDir Plugin-source directory name.
 * @param mangaDir Manga directory name.
 * @return Stable cache key that contains no plaintext connection details.
 */
internal fun thirdPartyMangaScanCacheKey(config: ThirdPartySourceConfig, sourceDir: String, mangaDir: String): String {
    return Hash.sha256(
        listOf(config.id, config.baseUrl.trimEnd('/'), config.username, sourceDir, mangaDir).joinToString("\n"),
    )
}

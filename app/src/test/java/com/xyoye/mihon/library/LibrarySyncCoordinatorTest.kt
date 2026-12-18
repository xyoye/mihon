package com.xyoye.mihon.library

import android.content.Context
import com.xyoye.mihon.content.ChapterIdentityResolver
import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.content.ThirdPartyChapterMatcher
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaIndex
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaIndexStore
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanCacheEntry
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanCacheStore
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanner
import com.xyoye.mihon.thirdparty.content.thirdPartyMangaScanCacheKey
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceSettings
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import com.xyoye.mihon.thirdparty.webdav.WebDavResource
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.library.LibraryItem
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.io.File

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies projection of real scan-cache data into library badges and filters, including configuration failure and hidden badges.
 */
class LibrarySyncCoordinatorTest {
    // Each test independently stores a scan cache to verify a reconstructed disk.
    @TempDir
    lateinit var directory: File

    /**
     * After uploading the register, it is never synchronized to partially and fully synchronized, and reloading remains the result.
     */
    @Test
    fun observesConfirmedUploadsAndRestoresCachedCoverage() = runTest {
        val fixture = createFixture()
        val observations = mutableListOf<LibrarySyncState?>()
        val updates = fixture.coordinator.decorate(fixture.library).map { it.single().syncState }
        val collector = launch {
            updates.take(3).collect { state ->
                observations += state
                // Simulates an additional chapter after each remote confirmation, driving the same observer to update.
                if (state != LibrarySyncState.FULLY_SYNCED) {
                    fixture.cache.recordResource(fixture.key, "第${observations.size}话.cbz", null)
                }
            }
        }
        collector.join()
        observations shouldBe LibrarySyncState.entries
        fixture.coordinator.decorate(fixture.library).first().single().syncState shouldBe
            LibrarySyncState.FULLY_SYNCED
        coVerify(exactly = 0) { fixture.client.propFind(any(), any(), any()) }
    }

    /**
     * When you are also partially synchronised, each chapter should be updated in proportion and cannot be discarded in state.
     */
    @Test
    fun updatesActualCoverageWhileRemainingPartiallySynced() = runTest {
        val fixture = createFixture(chapterCount = 4)
        val progresses = mutableListOf<Float>()
        fixture.coordinator.decorate(fixture.library).take(5).collect { items ->
            val coverage = items.single().badges.syncCoverage
            progresses += requireNotNull(coverage).progress
            // The next chapter will be confirmed after each consumption, covering 25%, 50%, 75%, three partial synchronisations.
            if (!coverage.isComplete) {
                fixture.cache.recordResource(fixture.key, "第${progresses.size}话.cbz", null)
            }
        }
        progresses shouldBe listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
    }

    /**
     * Merges hits of multiple enablers, disables instances or changes addresses and stops using old records.
     */
    @Test
    fun unionsEnabledSourcesAndInvalidatesChangedConfigurations() = runTest {
        val fixture = createFixture()
        val second = fixture.config.copy(id = "second")
        fixture.cache.recordResource(fixture.key, "第1话.cbz", null)
        fixture.cache.recordResource(thirdPartyMangaScanCacheKey(second, "Source", "漫画"), "第2话.cbz", null)
        fixture.settings.value = ThirdPartySourceSettings(instances = listOf(fixture.config, second))
        fixture.coordinator.decorate(fixture.library).first().single().syncState shouldBe
            LibrarySyncState.FULLY_SYNCED

        fixture.settings.value =
            ThirdPartySourceSettings(instances = listOf(fixture.config, second.copy(enabled = false)))
        fixture.coordinator.decorate(fixture.library).first().single().syncState shouldBe
            LibrarySyncState.PARTIALLY_SYNCED

        fixture.settings.value =
            ThirdPartySourceSettings(instances = listOf(fixture.config.copy(baseUrl = "https://new/")))
        fixture.coordinator.decorate(fixture.library).first().single().syncState shouldBe
            LibrarySyncState.NOT_SYNCED
    }

    /**
     * Closing the cloud corner does not affect the synchronous status filter, and a successful empty directory scan removes the old match.
     */
    @Test
    fun filtersWithHiddenBadgesAndAcceptsAuthoritativeEmptyScans() = runTest {
        val fixture = createFixture()
        fixture.cache.recordResource(fixture.key, "第1话.cbz", null)
        fixture.showBadge.value = false
        fixture.filters.value = LibrarySyncFilters(TriState.DISABLED, TriState.ENABLED_IS, TriState.DISABLED)
        val hidden = fixture.coordinator.decorate(fixture.library).first().single()
        hidden.badges.syncCoverage shouldBe null
        fixture.filters.value.matches(hidden.syncState) shouldBe true

        fixture.cache.merge(
            listOf(ThirdPartyMangaScanCacheEntry(fixture.key, emptySet(), scannedAtMillis = Long.MAX_VALUE)),
        )
        val updated = fixture.coordinator.decorate(fixture.library).first().single()
        fixture.filters.value.matches(updated.syncState) shouldBe false
    }

    /**
     * If you do not open the manga details, you can also refresh the remote chapters by using the full library to find additions, partial deletions and all deletions.
     */
    @Test
    fun refreshesRemoteCoverageWithoutOpeningMangaDetails() = runTest {
        val fixture = createFixture()
        var resources = (1..2).map { number ->
            WebDavResource("/$number.cbz", "第${number}话.cbz", false, 1024L, null)
        }
        coEvery { fixture.client.propFind(any(), any(), any()) } answers { resources }
        fixture.coordinator.decorate(fixture.library).first().single().syncState shouldBe LibrarySyncState.NOT_SYNCED

        fixture.refresher.refresh()
        fixture.coordinator.decorate(fixture.library).first().single().badges.syncCoverage?.progress shouldBe 1f

        resources = resources.take(1)
        fixture.refresher.refresh()
        fixture.coordinator.decorate(fixture.library).first().single().badges.syncCoverage?.progress shouldBe 0.5f

        resources = emptyList()
        fixture.refresher.refresh()
        fixture.coordinator.decorate(fixture.library).first().single().syncState shouldBe LibrarySyncState.NOT_SYNCED
    }

    /**
     * The unrelated directory and only scanned time updates should not be retraced for chapters, and the actual resource changes are still immediately updated for coverage.
     */
    @Test
    fun recomputesOnlyMangaWithContentChanges(): Unit = runBlocking {
        val fixture = createFixture()
        fixture.cache.recordResource(fixture.key, "第1话.cbz", null)
        val partial = CompletableDeferred<Unit>()
        val complete = CompletableDeferred<Unit>()
        val collector = launch {
            fixture.coordinator.decorate(fixture.library).collect { items ->
                val state = items.single().syncState
                if (state == LibrarySyncState.PARTIALLY_SYNCED) partial.complete(Unit)
                if (state == LibrarySyncState.FULLY_SYNCED) complete.complete(Unit)
            }
        }
        try {
            withTimeout(5_000) { partial.await() }
            val entry = fixture.cache.getEntries(setOf(fixture.key)).getValue(fixture.key)
            fixture.cache.merge(listOf(entry.copy(scannedAtMillis = entry.scannedAtMillis + 1)))
            fixture.cache.recordResource("unrelated-manga", "第9话.cbz", null)
            fixture.cache.recordResource(fixture.key, "第2话.cbz", null)
            withTimeout(5_000) { complete.await() }
            coVerify(exactly = 2) { fixture.chapterRepository.getChaptersByMangaIds(listOf(1L)) }
        } finally {
            collector.cancelAndJoin()
        }
    }

    /**
     * Creates a test environment backed by real chapter matching and disk-cache behavior.
     *
     * @return Test dependence on dynamically changing source configurations, badges and filter conditions.
     */
    private fun createFixture(chapterCount: Long = 2L): Fixture {
        val config = ThirdPartySourceConfig("dav", "WebDAV", ThirdPartySourceType.WEB_DAV, "https://dav/", "user")
        val settings = MutableStateFlow(ThirdPartySourceSettings(instances = listOf(config)))
        val sourcePreferences = mockk<ThirdPartySourcePreferences> {
            every { this@mockk.settings } returns preference(settings)
            every { downloadFromThirdParty } returns preference(MutableStateFlow(true))
        }
        val showBadge = MutableStateFlow(true)
        val filters = MutableStateFlow(LibrarySyncFilters(TriState.DISABLED, TriState.DISABLED, TriState.DISABLED))
        val preferences = mockk<LibrarySyncPreferences> {
            every { this@mockk.showBadge } returns preference(showBadge)
            every { this@mockk.filters } returns filters
        }
        val source = mockk<Source>()
        val provider = mockk<DownloadProvider> {
            every { getSourceDirName(source) } returns "Source"
            every { getMangaDirName(any()) } answers { firstArg() }
            every { getValidChapterDirNames(any(), any(), any()) } answers { listOf(firstArg()) }
        }
        val chapters = (1L..chapterCount).map {
            Chapter.create().copy(id = it, name = "第${it}话", chapterNumber = it.toDouble())
        }
        val chapterRepository = mockk<ChapterRepository> {
            coEvery { getChaptersByMangaIds(any()) } returns mapOf(1L to chapters)
        }
        val cache = ThirdPartyMangaScanCacheStore(mockk<Context> { every { cacheDir } returns directory }, Json)
        val client = mockk<WebDavClient>()
        val scanner = ThirdPartyMangaScanner(
            sourcePreferences,
            cache,
            provider,
            ThirdPartyChapterMatcher(ChapterIdentityResolver(provider)),
            mockk<ThirdPartyMangaIndexStore> {
                coEvery { loadOrEmpty(any(), any(), any()) } returns
                    ThirdPartyMangaIndex()
            },
            client,
        )
        val sourceManager = mockk<SourceManager> { coEvery { getOrStub(any()) } returns source }
        val coordinator = LibrarySyncCoordinator(
            preferences,
            sourcePreferences,
            cache,
            scanner,
            chapterRepository,
            sourceManager,
        )
        val manga = mockk<Manga> {
            every { id } returns 1L
            every { this@mockk.source } returns 1L
            every { title } returns "漫画"
        }
        val libraryManga = mockk<LibraryManga> {
            every { id } returns 1L
            every { this@mockk.manga } returns manga
        }
        val item = LibraryItem(libraryManga, 0, 0, false, "Source", "zh", LibraryItem.Badges(0, 0, false, ""))
        val refresher = LibrarySyncRefresher(
            mockk<GetLibraryManga> { coEvery { await() } returns listOf(libraryManga) },
            sourcePreferences,
            sourceManager,
            scanner,
        )
        return Fixture(
            coordinator, cache, client, config, settings, showBadge, filters, MutableStateFlow(listOf(item)),
            thirdPartyMangaScanCacheKey(config, "Source", "漫画"),
            refresher,
            chapterRepository,
        )
    }

    /**
     * Replace Android preferences with an observable state to avoid starting Android storage in JVM tests.
     *
     * @param state The current test preference value.
     * @return Supports synchronizing reading and flow observations preferences.
     */
    private fun <T> preference(state: MutableStateFlow<T>): Preference<T> = mockk {
        every { get() } answers { state.value }
        every { changes() } returns state
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/18
     * desc  : Holds observable inputs used to test library synchronization projection.
     */
    private data class Fixture(
        // Monitored projector.
        val coordinator: LibrarySyncCoordinator,
        // Real Disk Scan Cache.
        val cache: ThirdPartyMangaScanCacheStore,
        // Librarys should not be called by a remote client.
        val client: WebDavClient,
        // First Enable instance.
        val config: ThirdPartySourceConfig,
        // An instance configuration that can be changed.
        val settings: MutableStateFlow<ThirdPartySourceSettings>,
        // The cloud cloud badge displays the switch.
        val showBadge: MutableStateFlow<Boolean>,
        // Synchronizes the filter conditions.
        val filters: MutableStateFlow<LibrarySyncFilters>,
        // Current library entry.
        val library: MutableStateFlow<List<LibraryItem>>,
        // The manga cache key for the first instance.
        val key: String,
        // A full library refresher that shares a true directory cache with a projection.
        val refresher: LibrarySyncRefresher,
        // Does not repeat chapters to verify unchanged manga.
        val chapterRepository: ChapterRepository,
    )
}

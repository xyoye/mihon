package com.xyoye.mihon.library

import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanSnapshot
import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaScanner
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceSettings
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies full-library refresh scope, request coalescing, concurrency limits, and retry after failure.
 */
class LibrarySyncRefresherTest {
    /**
     * Each round scans a complete database library, including manga without a scan cache, and once completed, triggers a re-scanning.
     */
    @Test
    fun refreshesEveryLibraryMangaOnEachCompletedRequest(): Unit = runBlocking {
        val fixture = fixture()
        repeat(2) { fixture.refresher.refresh() }
        fixture.library.forEach { item ->
            coVerify(exactly = 2) { fixture.scanner.scan(item.manga, emptyList(), any(), any()) }
        }
    }

    /**
     * Page repeat triggers only one round when refreshing and not more than two manga are scanned.
     */
    @Test
    fun coalescesOverlappingRequestsAndBoundsConcurrency(): Unit = runBlocking {
        val fixture = fixture()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        coEvery { fixture.scanner.scan(any(), any(), any(), any()) } coAnswers {
            val count = active.incrementAndGet()
            maximum.accumulateAndGet(count) { current, value -> maxOf(current, value) }
            // Trigger a duplicate request after both workers start so the test covers genuinely overlapping scans.
            if (count == 2) started.complete(Unit)
            try {
                release.await()
                ThirdPartyMangaScanSnapshot()
            } finally {
                active.decrementAndGet()
            }
        }
        val first = async { fixture.refresher.refresh() }
        try {
            withTimeout(5_000) { started.await() }
            withTimeout(5_000) { fixture.refresher.refresh() }
            coVerify(exactly = 2) { fixture.scanner.scan(any(), any(), any(), any()) }
            release.complete(Unit)
            withTimeout(5_000) { first.await() }
            maximum.get() shouldBe 2
            coVerify(exactly = fixture.library.size) { fixture.scanner.scan(any(), any(), any(), any()) }
        } finally {
            first.cancelAndJoin()
        }
    }

    /**
     * A single manga anomaly should not prevent the rest of the manga from being refreshed, nor the next round of refreshing.
     */
    @Test
    fun continuesAfterMangaFailureAndAllowsRetry(): Unit = runBlocking {
        val fixture = fixture()
        coEvery { fixture.scanner.scan(fixture.library.first().manga, any(), any(), any()) } throws
            IOException("offline")
        repeat(2) { fixture.refresher.refresh() }
        fixture.library.forEach { item ->
            coVerify(exactly = 2) { fixture.scanner.scan(item.manga, emptyList(), any(), any()) }
        }
    }

    /**
     * Unrenewed will terminate active scans and release each other's locks, and will be able to refresh all manga again.
     */
    @Test
    fun releasesRefreshLockAfterCancellation(): Unit = runBlocking {
        val fixture = fixture()
        val started = CompletableDeferred<Unit>()
        coEvery { fixture.scanner.scan(any(), any(), any(), any()) } coAnswers {
            started.complete(Unit)
            awaitCancellation()
        }
        val request = async { fixture.refresher.refresh() }
        withTimeout(5_000) { started.await() }
        request.cancelAndJoin()
        coEvery { fixture.scanner.scan(any(), any(), any(), any()) } returns ThirdPartyMangaScanSnapshot()
        withTimeout(5_000) { fixture.refresher.refresh() }
        fixture.library.forEach { item ->
            coVerify(atLeast = 1) { fixture.scanner.scan(item.manga, emptyList(), any(), any()) }
        }
    }

    /**
     * Do not visit remotes or search full bookshelves without enabling instances.
     */
    @Test
    fun skipsRefreshWithoutEnabledSources(): Unit = runBlocking {
        val fixture = fixture()
        fixture.preferences.settings.set(ThirdPartySourceSettings())
        fixture.refresher.refresh()
        coVerify(exactly = 0) { fixture.getLibraryManga.await() }
        coVerify(exactly = 0) { fixture.scanner.scan(any(), any(), any(), any()) }
    }

    /**
     * Creates a refreshing environment with a complete library and a controlled directory scanner.
     *
     * @return Dependencies used by the refresher test.
     */
    private fun fixture(): Fixture {
        val preferences = ThirdPartySourcePreferences(InMemoryPreferenceStore(), Json)
        preferences.settings.set(
            ThirdPartySourceSettings(
                instances = listOf(
                    ThirdPartySourceConfig("dav", "WebDAV", ThirdPartySourceType.WEB_DAV, "https://dav/", "user"),
                ),
            ),
        )
        val library = (1L..5L).map { id ->
            val manga = Manga.create().copy(id = id, source = 1L, title = "漫画$id")
            LibraryManga(
                manga = manga,
                categories = listOf(id % 2),
                totalChapters = 0,
                readCount = 0,
                bookmarkCount = 0,
                latestUpload = null,
                chapterFetchedAt = null,
                lastRead = null,
            )
        }
        val getLibraryManga = mockk<GetLibraryManga> { coEvery { await() } returns library }
        val sources = mockk<SourceManager> { coEvery { getOrStub(any()) } returns mockk<Source>() }
        val scanner = mockk<ThirdPartyMangaScanner> {
            coEvery { withBatchedCacheUpdates(any()) } coAnswers { firstArg<suspend () -> Unit>().invoke() }
            coEvery { scan(any(), any(), any(), any()) } returns ThirdPartyMangaScanSnapshot()
        }
        return Fixture(
            LibrarySyncRefresher(getLibraryManga, preferences, sources, scanner),
            preferences,
            getLibraryManga,
            library,
            scanner,
        )
    }

    /**
     * author: xyoye1997@outlook.com
     * time  : 2026/12/18
     * desc  : Holds the dependencies for a full-library refresh test and the original library snapshot.
     */
    private data class Fixture(
        // Full library refresher measured.
        val refresher: LibrarySyncRefresher,
        // Toggleable Enable instance configuration.
        val preferences: ThirdPartySourcePreferences,
        // Full Bookmark Query Entrance.
        val getLibraryManga: GetLibraryManga,
        // Does not contain any page-screened library entries.
        val library: List<LibraryManga>,
        // Scanners that control completion, failure and cancellation.
        val scanner: ThirdPartyMangaScanner,
    )
}

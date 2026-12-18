package com.xyoye.mihon.thirdparty.content

import android.content.Context
import com.xyoye.mihon.content.ChapterIdentityResolver
import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceSettings
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import com.xyoye.mihon.thirdparty.webdav.WebDavResource
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.io.IOException

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Verifies full third-party scans, resource filtering, and fallback to cached results on failure.
 */
class ThirdPartyMangaScannerTest {

    // Scanning cache files using a separate temporary directory to avoid sharing status between tests.
    @TempDir
    lateinit var temporaryDirectory: File

    /** Once a successful release has been validated, the chapter can be merged into an instance matching state with the global one. */
    @Test
    fun updatesChapterMatchAfterSuccessfulSync() {
        val snapshot = ThirdPartyMangaScanSnapshot(
            hasEnabledSources = true,
            matchedChapterIds = setOf(46L),
            matchedChapterIdsBySourceId = mapOf("dav-1" to setOf(46L)),
        )

        val updated = snapshot.withMatchedChapter("dav-1", 47L)

        updated.matchedChapterIds.shouldContainExactlyInAnyOrder(46L, 47L)
        updated.matchedChapterIdsBySourceId.getValue("dav-1")
            .shouldContainExactlyInAnyOrder(46L, 47L)
    }

    /** Validates a single instance to list a directory only once and filters a zero byte CBZ. */
    @Test
    fun scansMangaDirectoryOnceAndMatchesValidChapters() = runTest {
        val fixture = createFixture()
        coEvery { fixture.webDavClient.propFind(fixture.config, listOf("Mihon", "十罪"), 1) } returns listOf(
            resource("第46话.cbz", contentLength = 0L),
            resource("第47话.cbz", contentLength = 1024L),
            resource("第48话", isDirectory = true),
            resource("第49话.part", contentLength = 1024L),
        )

        val snapshot = fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source)

        snapshot.hasEnabledSources shouldBe true
        snapshot.hasEnabledDownloadSources shouldBe true
        snapshot.failedSourceCount shouldBe 0
        snapshot.matchedChapterIds.shouldContainExactlyInAnyOrder(47L, 48L)
        snapshot.matchedChapterIdsBySourceId[fixture.config.id]
            .orEmpty()
            .shouldContainExactlyInAnyOrder(47L, 48L)
        coVerify(exactly = 1) {
            fixture.webDavClient.propFind(fixture.config, listOf("Mihon", "十罪"), 1)
        }
    }

    /** Verifies that disabling the global feature exposes no selectable download source to the details screen. */
    @Test
    fun hidesSourceSelectionWhenGlobalThirdPartyDownloadIsDisabled() {
        val fixture = createFixture(downloadFromThirdParty = false)

        val snapshot = fixture.scanner.getCachedSnapshot(fixture.manga, fixture.chapters, fixture.source)

        snapshot.hasEnabledSources shouldBe true
        snapshot.hasEnabledDownloadSources shouldBe false
    }

    /** Authenticating cases to disable download capacity does not provide a download source selection to a more detailed page. */
    @Test
    fun hidesSourceSelectionWhenInstanceDownloadIsDisabled() {
        val fixture = createFixture(downloadEnabled = false)

        val snapshot = fixture.scanner.getCachedSnapshot(fixture.manga, fixture.chapters, fixture.source)

        snapshot.hasEnabledSources shouldBe true
        snapshot.hasEnabledDownloadSources shouldBe false
    }

    /** Continues to use the last successful local cache when validating a failed refresher. */
    @Test
    fun retainsPreviousMatchesWhenScanFails() = runTest {
        val fixture = createFixture()
        coEvery { fixture.webDavClient.propFind(any(), any(), any()) } returns listOf(
            resource("第47话.cbz", contentLength = 1024L),
        )
        fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source)
        coEvery { fixture.webDavClient.propFind(any(), any(), any()) } throws
            WebDavException.Network(IOException("offline"))

        val snapshot = fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source)

        snapshot.matchedChapterIds shouldBe setOf(47L)
        snapshot.failedSourceCount shouldBe 1
        snapshot.failedSourceIds shouldBe setOf(fixture.config.id)
    }

    /** Verifies that successful instances replace tentative matches while failed instances retain them for later confirmation. */
    @Test
    fun reconcilesTemporaryUploadMatchesWithScanResults() {
        val snapshot = ThirdPartyMangaScanSnapshot(
            failedSourceCount = 1,
            failedSourceIds = setOf("dav-failed"),
        )
        val confirmedMatches = mapOf(
            "dav-success" to setOf(47L),
            "dav-failed" to setOf(48L),
        )

        snapshot.reconcileConfirmedMatches(confirmedMatches) shouldBe mapOf(
            "dav-failed" to setOf(48L),
        )
    }

    /** Verifies that scan cancellation propagates and does not overwrite the latest successful cache. */
    @Test
    fun retainsPreviousMatchesWhenScanIsCancelled() = runTest {
        val fixture = createFixture()
        coEvery { fixture.webDavClient.propFind(any(), any(), any()) } returns listOf(
            resource("第47话.cbz", contentLength = 1024L),
        )
        fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source)
        coEvery { fixture.webDavClient.propFind(any(), any(), any()) } coAnswers { awaitCancellation() }

        val scanJob = launch {
            fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source)
        }
        runCurrent()
        scanJob.cancelAndJoin()

        val snapshot = fixture.scanner.getCachedSnapshot(fixture.manga, fixture.chapters, fixture.source)
        snapshot.matchedChapterIds shouldBe setOf(47L)
    }

    /**
     * When uploading is completed during network scanning, the scan return value and cache contain new chapters.
     */
    @Test
    fun returnsMergedSnapshotWhenUploadCompletesDuringScan() = runTest {
        val fixture = createFixture()
        val key = thirdPartyMangaScanCacheKey(fixture.config, "Mihon", "十罪")
        coEvery { fixture.webDavClient.propFind(any(), any(), any()) } coAnswers {
            fixture.cache.recordResource(key, "第48话.cbz", null)
            listOf(resource("第47话.cbz", contentLength = 1024L))
        }
        val result = fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source)
        result.matchedChapterIds shouldBe setOf(47L, 48L)
        fixture.scanner.getCachedSnapshot(fixture.manga, fixture.chapters, fixture.source).matchedChapterIds shouldBe
            result.matchedChapterIds
    }

    /**
     * If the scan fails, it must also return the upload that was just registered during the request period and cannot be returned to the empty pre-scan cache.
     */
    @Test
    fun includesConcurrentUploadEvenWhenScanFails() = runTest {
        val fixture = createFixture()
        val key = thirdPartyMangaScanCacheKey(fixture.config, "Mihon", "十罪")
        coEvery { fixture.webDavClient.propFind(any(), any(), any()) } coAnswers {
            fixture.cache.recordResource(key, "第48话.cbz", null)
            throw WebDavException.Network(IOException("offline"))
        }
        val result = fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source)
        result.matchedChapterIds shouldBe setOf(48L)
        result.failedSourceIds shouldBe setOf(fixture.config.id)
    }

    /**
     * Keeps a matching cache after the failure of the current source, while the health source continues to scan and the next round resumes.
     */
    @Test
    fun boundsFailedSourceRequestsWithoutLosingCachedMatches() = runTest {
        val fixture = createFixture()
        val healthy = fixture.config.copy(id = "healthy")
        fixture.preferences.settings.set(ThirdPartySourceSettings(instances = listOf(fixture.config, healthy)))
        fixture.cache.recordResource(thirdPartyMangaScanCacheKey(fixture.config, "Mihon", "十罪"), "第47话.cbz", null)
        coEvery { fixture.webDavClient.propFind(fixture.config, any(), any()) } throws
            WebDavException.Network(IOException("offline"))
        coEvery { fixture.webDavClient.propFind(healthy, any(), any()) } returns
            listOf(resource("第48话.cbz", contentLength = 1024L))
        val session = ThirdPartyScanSession()
        repeat(5) {
            val snapshot = fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source, session)
            snapshot.matchedChapterIds shouldBe setOf(47L, 48L)
            snapshot.failedSourceIds shouldBe setOf(fixture.config.id)
        }
        coVerify(exactly = 2) { fixture.webDavClient.propFind(fixture.config, any(), any()) }
        coVerify(exactly = 5) { fixture.webDavClient.propFind(healthy, any(), any()) }
        fixture.scanner.scan(fixture.manga, fixture.chapters, fixture.source, ThirdPartyScanSession())
        coVerify(exactly = 3) { fixture.webDavClient.propFind(fixture.config, any(), any()) }
    }

    /** Creates a test environment that contains an instance to enable WebDAV and four chapters. */
    private fun createFixture(
        downloadFromThirdParty: Boolean = true,
        downloadEnabled: Boolean = true,
    ): Fixture {
        val preferenceStore = InMemoryPreferenceStore()
        val json = Json { ignoreUnknownKeys = true }
        val preferences = ThirdPartySourcePreferences(preferenceStore, json)
        val config = ThirdPartySourceConfig(
            id = "dav-1",
            name = "WebDAV",
            type = ThirdPartySourceType.WEB_DAV,
            baseUrl = "http://example.invalid/root/",
            username = "tester",
            downloadEnabled = downloadEnabled,
        )
        preferences.settings.set(ThirdPartySourceSettings(instances = listOf(config)))
        preferences.downloadFromThirdParty.set(downloadFromThirdParty)

        val manga = mockk<Manga> { every { title } returns "十罪" }
        val source = mockk<Source>()
        val chapters = (46L..49L).map { number ->
            mockk<Chapter> {
                every { id } returns number
                every { name } returns "第${number}话"
                every { scanlator } returns null
                every { url } returns "/chapter/$number"
                every { chapterNumber } returns number.toDouble()
            }
        }
        val downloadProvider = mockk<DownloadProvider> {
            every { getSourceDirName(source) } returns "Mihon"
            every { getMangaDirName("十罪") } returns "十罪"
            (46L..49L).forEach { number ->
                val chapterName = "第${number}话"
                every {
                    getValidChapterDirNames(chapterName, null, "/chapter/$number")
                } returns listOf(chapterName, "$chapterName.cbz")
            }
        }
        val webDavClient = mockk<WebDavClient>()
        val indexStore = mockk<ThirdPartyMangaIndexStore> {
            coEvery { loadOrEmpty(any(), any(), any()) } returns ThirdPartyMangaIndex()
        }
        val cache = ThirdPartyMangaScanCacheStore(
            context = mockk<Context> { every { cacheDir } returns temporaryDirectory },
            json = json,
        )
        val scanner = ThirdPartyMangaScanner(
            preferences = preferences,
            cacheStore = cache,
            downloadProvider = downloadProvider,
            chapterMatcher = ThirdPartyChapterMatcher(ChapterIdentityResolver(downloadProvider)),
            indexStore = indexStore,
            webDavClient = webDavClient,
        )
        return Fixture(scanner, webDavClient, config, manga, chapters, source, cache, preferences)
    }

    /** Creates WebDAV directory entries. */
    private fun resource(
        name: String,
        isDirectory: Boolean = false,
        contentLength: Long? = null,
    ): WebDavResource {
        return WebDavResource(
            href = "/$name",
            displayName = name,
            isDirectory = isDirectory,
            contentLength = contentLength,
            etag = null,
        )
    }

    /**
     * @author xyoye1997@outlook.com
     * @time 2026/12/07
     * @desc Holds dependencies used by third-party manga scan tests.
     */
    private data class Fixture(
        // Scanner.
        val scanner: ThirdPartyMangaScanner,
        // A WebDAV client that can verify the number of calls.
        val webDavClient: WebDavClient,
        // Third-party instance configuration used for testing.
        val config: ThirdPartySourceConfig,
        // Test manga.
        val manga: Manga,
        // Test chapter list.
        val chapters: List<Chapter>,
        // Test the plugin source.
        val source: Source,
        // A real cache of upload confirmations can be registered and sent.
        val cache: ThirdPartyMangaScanCacheStore,
        // Used to verify failure segregation from different sources.
        val preferences: ThirdPartySourcePreferences,
    )
}

package com.xyoye.mihon.thirdparty.content

import android.content.Context
import com.hippo.unifile.UniFile
import com.xyoye.mihon.cache.ReaderCacheVariantKind
import com.xyoye.mihon.cache.ReaderCachedPage
import com.xyoye.mihon.cache.ReaderChapterManifest
import com.xyoye.mihon.content.ChapterIdentityResolver
import com.xyoye.mihon.thirdparty.config.ThirdPartySourcePreferences
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceSettings
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import com.xyoye.mihon.thirdparty.webdav.WebDavClient
import com.xyoye.mihon.thirdparty.webdav.WebDavException
import com.xyoye.mihon.thirdparty.webdav.WebDavResource
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.storage.service.StorageManager
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/08
 * @desc Verifies that WebDAV chapter sync succeeds or skips only after remote content is confirmed.
 */
class WebDavChapterSyncerTest {

    // Test to generate a temporary directory for CBZ.
    @TempDir
    lateinit var temporaryDirectory: File

    /** Validation of invalid root directory failed directly before obtaining chapter content. */
    @Test
    fun failsSyncWhenRootDirectoryIsMissing() = runTest {
        val fixture = createFixture()
        coEvery { fixture.webDavClient.propFind(fixture.config, emptyList(), 0) } throws
            WebDavException.NotFound()

        val result = fixture.syncer.sync(
            fixture.config.id,
            fixture.manga,
            fixture.chapter,
            fixture.source,
        )

        result shouldBe ChapterSyncResult.Failed("webdav_root_not_found")
        coVerify(exactly = 0) { fixture.webDavClient.makeCollection(any(), any()) }
        coVerify(exactly = 0) { fixture.webDavClient.put(any(), any(), any(), any()) }
    }

    /** Verifies that synonymous chapter names from different plugins reuse the remote resource and skip upload by default. */
    @Test
    fun skipsSyncWhenSemanticallyEquivalentRemoteChapterExists() = runTest {
        val fixture = createFixture()
        coEvery { fixture.webDavClient.propFind(fixture.config, emptyList(), 0) } returns emptyList()
        coEvery { fixture.webDavClient.propFind(fixture.config, fixture.destination.dropLast(1), 1) } returns listOf(
            WebDavResource(
                href = "/Mihon/十罪/连载_第47话.cbz",
                displayName = "连载_第47话.cbz",
                isDirectory = false,
                contentLength = 1024L,
                etag = null,
            ),
        )

        val result = fixture.syncer.sync(
            fixture.config.id,
            fixture.manga,
            fixture.chapter,
            fixture.source,
        )

        result shouldBe ChapterSyncResult.Skipped
        coVerify(exactly = 0) { fixture.webDavClient.put(any(), any(), any(), any()) }
    }

    /** Verifies that a directory-creation protocol error is not mistaken for an existing chapter that can be skipped. */
    @Test
    fun failsSyncOnMkcolConflict() = runTest {
        val fixture = createFixture(withLocalArchive = true)
        coEvery { fixture.webDavClient.propFind(fixture.config, emptyList(), 0) } returns emptyList()
        coEvery { fixture.webDavClient.propFind(fixture.config, fixture.destination, 0) } throws
            WebDavException.NotFound()
        coEvery { fixture.webDavClient.makeCollection(any(), any()) } throws
            WebDavException.Protocol("Unexpected WebDAV status 409", statusCode = 409)
        coEvery { fixture.webDavClient.delete(any(), any()) } returns Unit

        val result = fixture.syncer.sync(
            fixture.config.id,
            fixture.manga,
            fixture.chapter,
            fixture.source,
        )

        result shouldBe ChapterSyncResult.Failed("webdav_protocol_409")
        coVerify(exactly = 0) { fixture.webDavClient.put(any(), any(), any(), any()) }
        coVerify(exactly = 0) { fixture.webDavClient.move(any(), any(), any(), any()) }
    }

    /** Validates MOVEs to return skipping only if the official document is valid. */
    @Test
    fun skipsSyncWhenMoveConflictsWithValidTarget() = runTest {
        val fixture = createFixture(withLocalArchive = true)
        var destinationQueryCount = 0
        coEvery { fixture.webDavClient.propFind(fixture.config, emptyList(), 0) } returns emptyList()
        coEvery { fixture.webDavClient.propFind(fixture.config, fixture.destination, 0) } coAnswers {
            if (destinationQueryCount++ == 0) {
                throw WebDavException.NotFound()
            }
            listOf(remoteChapter(contentLength = 3L))
        }
        coEvery { fixture.webDavClient.makeCollection(any(), any()) } returns Unit
        coEvery { fixture.webDavClient.put(any(), any(), any(), any()) } returns null
        coEvery { fixture.webDavClient.move(any(), any(), any(), any()) } throws
            WebDavException.Protocol("Unexpected WebDAV status 412", statusCode = 412)
        coEvery { fixture.webDavClient.delete(any(), any()) } returns Unit

        val result = fixture.syncer.sync(
            fixture.config.id,
            fixture.manga,
            fixture.chapter,
            fixture.source,
        )

        result shouldBe ChapterSyncResult.Skipped
        coVerify(exactly = 2) {
            fixture.webDavClient.propFind(fixture.config, fixture.destination, 0)
        }
    }

    /** Verify that MOVE returned successfully but cannot be marked synchronised when official documents are not visible. */
    @Test
    fun failsSyncWhenPublishedTargetIsMissing() = runTest {
        val fixture = createFixture(withLocalArchive = true)
        coEvery { fixture.webDavClient.propFind(fixture.config, emptyList(), 0) } returns emptyList()
        coEvery { fixture.webDavClient.propFind(fixture.config, fixture.destination, 0) } throws
            WebDavException.NotFound()
        coEvery { fixture.webDavClient.makeCollection(any(), any()) } returns Unit
        coEvery { fixture.webDavClient.put(any(), any(), any(), any()) } returns null
        coEvery { fixture.webDavClient.move(any(), any(), any(), any()) } returns Unit
        coEvery { fixture.webDavClient.delete(any(), any()) } returns Unit

        val result = fixture.syncer.sync(
            fixture.config.id,
            fixture.manga,
            fixture.chapter,
            fixture.source,
        )

        result shouldBe ChapterSyncResult.Failed("published_content_missing")
        coVerify(exactly = 2) {
            fixture.webDavClient.propFind(fixture.config, fixture.destination, 0)
        }
    }

    /** If you verify that there is no local download and no available plugin, you can still sync from the full reader cache. */
    @Test
    fun syncsToThirdPartySourceFromCompleteReaderCache() = runTest {
        val fixture = createFixture(
            cachedPages = listOf(
                "first-page".encodeToByteArray(),
                "second-page".encodeToByteArray(),
            ),
        )
        var destinationQueryCount = 0
        var uploadedArchive = ByteArray(0)
        coEvery { fixture.webDavClient.propFind(fixture.config, emptyList(), 0) } returns emptyList()
        coEvery { fixture.webDavClient.propFind(fixture.config, fixture.destination, 0) } coAnswers {
            if (destinationQueryCount++ == 0) {
                throw WebDavException.NotFound()
            }
            listOf(remoteChapter(contentLength = 32L))
        }
        coEvery { fixture.webDavClient.makeCollection(any(), any()) } returns Unit
        coEvery { fixture.webDavClient.put(fixture.config, any(), any(), false) } coAnswers {
            val sink = okio.Buffer()
            arg<okhttp3.RequestBody>(2).writeTo(sink)
            uploadedArchive = sink.readByteArray()
            null
        }
        coEvery { fixture.webDavClient.move(fixture.config, any(), fixture.destination, false) } returns Unit
        coEvery { fixture.webDavClient.delete(any(), any()) } returns Unit

        val result = fixture.syncer.sync(
            fixture.config.id,
            fixture.manga,
            fixture.chapter,
            fixture.source,
        )

        val entries = ZipInputStream(ByteArrayInputStream(uploadedArchive)).use { zip ->
            buildList {
                var entry = zip.nextEntry
                while (entry != null) {
                    add(entry.name to zip.readBytes().decodeToString())
                    entry = zip.nextEntry
                }
            }
        }
        result shouldBe ChapterSyncResult.Success
        entries shouldBe listOf("001.jpg" to "first-page", "002.jpg" to "second-page")
    }

    /** Creates a non-empty remote chapter resource for testing. */
    private fun remoteChapter(contentLength: Long): WebDavResource {
        return WebDavResource(
            href = "/Mihon/十罪/第47话.cbz",
            displayName = "第47话.cbz",
            isDirectory = false,
            contentLength = contentLength,
            etag = null,
        )
    }

    /** Creates a synchronized test environment with a single WebDAV instance. */
    private fun createFixture(
        withLocalArchive: Boolean = false,
        cachedPages: List<ByteArray> = emptyList(),
    ): Fixture {
        val preferenceStore = InMemoryPreferenceStore()
        val preferences = ThirdPartySourcePreferences(preferenceStore, Json { ignoreUnknownKeys = true })
        val config = ThirdPartySourceConfig(
            id = "dav-1",
            name = "WebDAV",
            type = ThirdPartySourceType.WEB_DAV,
            baseUrl = "http://example.invalid/root/",
            username = "tester",
        )
        preferences.settings.set(ThirdPartySourceSettings(instances = listOf(config)))

        val context = mockk<Context> {
            every { cacheDir } returns temporaryDirectory
        }
        val manga = mockk<Manga> {
            every { title } returns "十罪"
        }
        val chapter = mockk<Chapter> {
            every { name } returns "第47话"
            every { scanlator } returns null
            every { url } returns "/chapter/47"
            every { chapterNumber } returns 47.0
        }
        val source = mockk<Source>()
        val localArchive = mockk<UniFile> {
            every { isFile } returns true
            every { openInputStream() } answers { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
        }
        val downloadProvider = spyk(
            DownloadProvider(
                context = context,
                storageManager = mockk<StorageManager>(),
                libraryPreferences = LibraryPreferences(preferenceStore),
            ),
        )
        coEvery {
            downloadProvider.findChapterDir("第47话", null, "/chapter/47", "十罪", source)
        } returns localArchive.takeIf { withLocalArchive }
        val webDavClient = mockk<WebDavClient>()
        val sourceDir = downloadProvider.getSourceDirName(source)
        coEvery { webDavClient.propFind(config, listOf(sourceDir, "十罪"), 1) } returns emptyList()
        val indexStore = mockk<ThirdPartyMangaIndexStore> {
            coEvery { loadOrEmpty(any(), any(), any()) } returns ThirdPartyMangaIndex()
            coEvery { upsert(any(), any(), any(), any()) } returns true
        }
        val cachedManifest = cachedPages.takeIf(List<ByteArray>::isNotEmpty)?.let { pageBodies ->
            ReaderChapterManifest(
                variantKind = ReaderCacheVariantKind.THIRD_PARTY,
                sourceKey = "cache-source",
                variantKey = "cache-variant",
                updatedAtMillis = 1L,
                pages = pageBodies.mapIndexed { index, _ ->
                    ReaderCachedPage(index, "%03d.jpg".format(index + 1), cacheKey = "cached-$index")
                },
            )
        }
        val chapterCache = mockk<ChapterCache> {
            every { getCompleteManifest("十罪", chapter) } returns cachedManifest
            cachedManifest?.pages?.forEachIndexed { index, page ->
                every { openCachedPage(page) } answers { ByteArrayInputStream(cachedPages[index]) }
            }
        }
        val syncer = WebDavChapterSyncer(
            context = context,
            preferences = preferences,
            downloadProvider = downloadProvider,
            downloadCache = mockk<DownloadCache>(),
            chapterCache = chapterCache,
            chapterMatcher = ThirdPartyChapterMatcher(ChapterIdentityResolver(downloadProvider)),
            indexStore = indexStore,
            webDavClient = webDavClient,
            scanCache = ThirdPartyMangaScanCacheStore(context, Json { ignoreUnknownKeys = true }),
        )
        return Fixture(
            syncer = syncer,
            webDavClient = webDavClient,
            config = config,
            manga = manga,
            chapter = chapter,
            source = source,
            destination = listOf(sourceDir, "十罪", "第47话.cbz"),
        )
    }

    /**
     * @author xyoye1997@outlook.com
     * @time 2026/12/08
     * @desc Holds dependencies and paths used by WebDAV chapter sync tests.
     */
    private data class Fixture(
        // Checked Chapter Synchronizer.
        val syncer: WebDavChapterSyncer,
        // Validates the remote call of the WebDAV client.
        val webDavClient: WebDavClient,
        // Third-party instance configuration used for testing.
        val config: ThirdPartySourceConfig,
        // Test manga.
        val manga: Manga,
        // Test chapter.
        val chapter: Chapter,
        // Test the plugin source.
        val source: Source,
        // The remote final path of the chapter.
        val destination: List<String>,
    )
}

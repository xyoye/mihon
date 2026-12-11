package com.xyoye.mihon.thirdparty.content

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
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.IOException

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Verifies ordered third-party chapter resolution and fallback after instance failures.
 */
class ThirdPartyContentResolverTest {

    /** Continues to use the next available instance when confirming that the first instance is not accessible. */
    @Test
    fun fallsBackToNextAvailableInstanceInOrder() = runTest {
        val preferenceStore = InMemoryPreferenceStore()
        val preferences = ThirdPartySourcePreferences(preferenceStore, Json { ignoreUnknownKeys = true })
        val first = config("dav-1")
        val second = config("dav-2")
        preferences.settings.set(ThirdPartySourceSettings(instances = listOf(first, second)))

        val manga = mockk<Manga> { every { title } returns "十罪" }
        val chapter = mockk<Chapter> {
            every { name } returns "第47话"
            every { scanlator } returns null
            every { url } returns "/chapter/47"
            every { chapterNumber } returns 47.0
        }
        val source = mockk<Source>()
        val downloadProvider = mockk<DownloadProvider> {
            every { getSourceDirName(source) } returns "Mihon"
            every { getMangaDirName("十罪") } returns "十罪"
            every { getValidChapterDirNames("第47话", null, "/chapter/47") } returns
                listOf("第47话", "第47话.cbz")
        }
        val webDavClient = mockk<WebDavClient>()
        val indexStore = mockk<ThirdPartyMangaIndexStore> {
            coEvery { loadOrEmpty(any(), any(), any()) } returns ThirdPartyMangaIndex()
        }
        coEvery { webDavClient.propFind(first, any(), 1) } throws
            WebDavException.Network(IOException("offline"))
        coEvery { webDavClient.propFind(second, any(), 1) } returns listOf(
            WebDavResource(
                href = "/第47话.cbz",
                displayName = "第47话.cbz",
                isDirectory = false,
                contentLength = 1024L,
                etag = null,
            ),
        )
        val resolver = ThirdPartyContentResolver(
            preferences,
            downloadProvider,
            ThirdPartyChapterMatcher(ChapterIdentityResolver(downloadProvider)),
            indexStore,
            webDavClient,
        )

        val remote = resolver.findFirst(manga, chapter, source)

        remote?.source?.id shouldBe second.id
    }

    /** An instance of verifying the ability to close a download will not enter a third-party download candidate. */
    @Test
    fun excludesInstancesWithDownloadDisabledFromCandidates() = runTest {
        val preferenceStore = InMemoryPreferenceStore()
        val preferences = ThirdPartySourcePreferences(preferenceStore, Json { ignoreUnknownKeys = true })
        val disabled = config("dav-disabled").copy(downloadEnabled = false)
        val enabled = config("dav-enabled")
        preferences.settings.set(ThirdPartySourceSettings(instances = listOf(disabled, enabled)))
        val manga = mockk<Manga> { every { title } returns "十罪" }
        val chapter = mockk<Chapter> {
            every { name } returns "第47话"
            every { scanlator } returns null
            every { url } returns "/chapter/47"
            every { chapterNumber } returns 47.0
        }
        val source = mockk<Source>()
        val downloadProvider = mockk<DownloadProvider> {
            every { getSourceDirName(source) } returns "Mihon"
            every { getMangaDirName("十罪") } returns "十罪"
            every { getValidChapterDirNames(any(), any(), any()) } returns listOf("第47话.cbz")
        }
        val webDavClient = mockk<WebDavClient>()
        val indexStore = mockk<ThirdPartyMangaIndexStore> {
            coEvery { loadOrEmpty(any(), any(), any()) } returns ThirdPartyMangaIndex()
        }
        coEvery { webDavClient.propFind(enabled, any(), 1) } returns listOf(
            WebDavResource("/第47话.cbz", "第47话.cbz", false, 1024L, null),
        )
        val resolver = ThirdPartyContentResolver(
            preferences,
            downloadProvider,
            ThirdPartyChapterMatcher(ChapterIdentityResolver(downloadProvider)),
            indexStore,
            webDavClient,
        )

        resolver.findDownloadCandidates(manga, chapter, source).map { it.source.id } shouldBe listOf(enabled.id)
    }

    /** Create test configuration with WebDAV instance. */
    private fun config(id: String): ThirdPartySourceConfig {
        return ThirdPartySourceConfig(
            id = id,
            name = id,
            type = ThirdPartySourceType.WEB_DAV,
            baseUrl = "http://example.invalid/$id/",
            username = "tester",
        )
    }
}

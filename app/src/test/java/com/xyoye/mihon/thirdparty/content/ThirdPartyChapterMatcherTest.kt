package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.content.ChapterIdentityResolver
import com.xyoye.mihon.thirdparty.model.ThirdPartyChapterMatchLevel
import eu.kanade.tachiyomi.data.download.DownloadProvider
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

/**
 *    author: xyoye1997@outlook.com
 *    time  : 2026/12/09
 * desc  : Verifies layered matching and deterministic ordering of third-party chapter names.
 */
class ThirdPartyChapterMatcherTest {

    /** Verifies that a filename containing another plugin's URL hash matches by normalized name. */
    @Test
    fun matchesHashedFileAcrossPluginsByNormalizedName() {
        val fixture = createFixture(chapterName = "第51话", chapterScanlator = "连载")

        val result = fixture.matcher.match(
            mangaTitle = "琉璃龙龙",
            chapter = fixture.chapter,
            resourceNames = listOf("第51话_02e0f5.cbz"),
        )

        result?.resourceName shouldBe "第51话_02e0f5.cbz"
        result?.level shouldBe ThirdPartyChapterMatchLevel.NORMALIZED_NAME
    }

    /** Verifies semantic chapter matching when the filename has an unknown scanlator prefix. */
    @Test
    fun matchesChapterSemanticsAcrossScanlatorPrefixes() {
        val fixture = createFixture(chapterName = "第51话", chapterScanlator = null)

        val result = fixture.matcher.match(
            mangaTitle = "琉璃龙龙",
            chapter = fixture.chapter,
            resourceNames = listOf("连载_第51话.cbz"),
        )

        result?.resourceName shouldBe "连载_第51话.cbz"
        result?.level shouldBe ThirdPartyChapterMatchLevel.SEMANTIC
    }

    /** Verifies that selecting among semantic candidates does not depend on WebDAV response order. */
    @Test
    fun selectsSemanticCandidatesByStableFileNameOrder() {
        val fixture = createFixture(chapterName = "Chapter 51", chapterScanlator = null)

        val result = fixture.matcher.match(
            mangaTitle = "琉璃龙龙",
            chapter = fixture.chapter,
            resourceNames = listOf("乙组_第51话.cbz", "甲组_第51话.cbz"),
        )

        result?.resourceName shouldBe "乙组_第51话.cbz"
        result?.level shouldBe ThirdPartyChapterMatchLevel.SEMANTIC
        result?.candidateCount shouldBe 2
    }

    /** Verify that decimals do not match integer words. */
    @Test
    fun semanticMatchingPreservesDecimalChapterNumbers() {
        val fixture = createFixture(chapterName = "第51话", chapterScanlator = null)

        val result = fixture.matcher.match(
            mangaTitle = "琉璃龙龙",
            chapter = fixture.chapter,
            resourceNames = listOf("第51.5话.cbz"),
        )

        result shouldBe null
    }

    /** Creates a compatibility test environment with specified chapter metadata. */
    private fun createFixture(chapterName: String, chapterScanlator: String?): Fixture {
        val chapter = mockk<Chapter> {
            every { name } returns chapterName
            every { scanlator } returns chapterScanlator
            every { url } returns "/chapter/51"
            every { chapterNumber } returns 51.0
        }
        val downloadProvider = mockk<DownloadProvider> {
            every { getValidChapterDirNames(chapterName, chapterScanlator, "/chapter/51") } returns listOf(
                listOfNotNull(chapterScanlator, chapterName).joinToString("_"),
                "${listOfNotNull(chapterScanlator, chapterName).joinToString("_")}.cbz",
            )
        }
        return Fixture(ThirdPartyChapterMatcher(ChapterIdentityResolver(downloadProvider)), chapter)
    }

    /**
     *    author: xyoye1997@outlook.com
     *    time  : 2026/12/09
     * desc  : Holds objects used by chapter matcher tests.
     */
    private data class Fixture(
        // Matcher.
        val matcher: ThirdPartyChapterMatcher,
        // The chapter provided by the current plugin.
        val chapter: Chapter,
    )
}

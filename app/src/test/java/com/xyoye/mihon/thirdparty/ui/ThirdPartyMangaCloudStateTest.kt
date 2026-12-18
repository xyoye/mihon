package com.xyoye.mihon.thirdparty.ui

import com.xyoye.mihon.thirdparty.content.ThirdPartyMangaSyncCoverage
import com.xyoye.mihon.thirdparty.content.ThirdPartySourceRefreshState
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Verifies the three manga-level cloud coverage states and the display priority of refresh and failure states.
 */
class ThirdPartyMangaCloudStateTest {
    /**
     * Once the scan is completed, it should be displayed as an actual match, and the successful scan cannot be considered directly synchronized.
     */
    @Test
    fun rendersCoverageAfterSuccessfulRefresh() {
        val chapterIds = setOf(1L, 2L, 3L, 4L)
        for (refresh in listOf(ThirdPartySourceRefreshState.NOT_REFRESHED, ThirdPartySourceRefreshState.COMPLETE)) {
            val empty = ThirdPartyMangaSyncCoverage.from(chapterIds, emptySet())
            ThirdPartyMangaCloudState.from(empty, refresh).icon shouldBe ThirdPartySourceRefreshState.NOT_REFRESHED

            val partial = ThirdPartyMangaSyncCoverage.from(chapterIds, setOf(1L, 2L))
            ThirdPartyMangaCloudState.from(partial, refresh) shouldBe
                ThirdPartyMangaCloudState(ThirdPartySourceRefreshState.REFRESHING, 0.5f)

            val full = ThirdPartyMangaSyncCoverage.from(chapterIds, chapterIds)
            ThirdPartyMangaCloudState.from(full, refresh).icon shouldBe ThirdPartySourceRefreshState.COMPLETE
        }
    }

    /**
     * Refreshing to keep loops and refreshing failed to save error icons regardless of the coverage.
     */
    @Test
    fun prioritizesRefreshingAndFailureOverCachedCoverage() {
        val chapterIds = setOf(1L, 2L)
        for (matches in listOf(emptySet(), setOf(1L), chapterIds)) {
            val coverage = ThirdPartyMangaSyncCoverage.from(chapterIds, matches)
            for (refresh in listOf(ThirdPartySourceRefreshState.REFRESHING, ThirdPartySourceRefreshState.FAILED)) {
                ThirdPartyMangaCloudState.from(coverage, refresh) shouldBe ThirdPartyMangaCloudState(refresh)
            }
        }
    }
}

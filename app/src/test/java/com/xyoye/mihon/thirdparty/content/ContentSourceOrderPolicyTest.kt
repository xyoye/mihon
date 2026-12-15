package com.xyoye.mihon.thirdparty.content

import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/15
 * desc  : Verifies that page-cache reuse follows the global chapter source order.
 */
class ContentSourceOrderPolicyTest {

    /** Allows priority reading of the page cache when confirming that the cache is located before the current source. */
    @Test
    fun prefersCacheWhenCachePrecedesSource() {
        val order = listOf(
            ContentSourceKind.LOCAL,
            ContentSourceKind.CACHE,
            ContentSourceKind.THIRD_PARTY,
            ContentSourceKind.PLUGIN,
        )

        order.shouldPreferReaderCache(ContentSourceKind.THIRD_PARTY) shouldBe true
        order.shouldPreferReaderCache(ContentSourceKind.PLUGIN) shouldBe true
    }

    /** An existing page cache is bypassed when confirming that the current source is located before the cache. */
    @Test
    fun bypassesCacheWhenSourcePrecedesCache() {
        val order = listOf(
            ContentSourceKind.LOCAL,
            ContentSourceKind.THIRD_PARTY,
            ContentSourceKind.CACHE,
            ContentSourceKind.PLUGIN,
        )

        order.shouldPreferReaderCache(ContentSourceKind.THIRD_PARTY) shouldBe false
        order.shouldPreferReaderCache(ContentSourceKind.PLUGIN) shouldBe true
    }
}

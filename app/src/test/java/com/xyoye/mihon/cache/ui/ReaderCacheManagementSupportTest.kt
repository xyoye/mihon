package com.xyoye.mihon.cache.ui

import com.xyoye.mihon.cache.ReaderCacheVariantKind
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/15
 * desc  : Verifies source-label disambiguation on the cache management screen.
 */
class ReaderCacheManagementSupportTest {

    /** Shows the end of the identifier when verifying that different sources use the same name. */
    @Test
    fun disambiguatesDuplicateSourceNames() {
        val sources = listOf(
            source(ReaderCacheVariantKind.THIRD_PARTY, "dav-a", "WebDAV"),
            source(ReaderCacheVariantKind.THIRD_PARTY, "dav-b", "WebDAV"),
        )

        shouldDisambiguateSource(sources, "WebDAV") shouldBe true
    }

    /** Continue to use a simple source name when validating a name only. */
    @Test
    fun omitsSourceKeyForUniqueSourceName() {
        val sources = listOf(
            source(ReaderCacheVariantKind.PLUGIN, "100", "插件源"),
            source(ReaderCacheVariantKind.THIRD_PARTY, "dav-a", "WebDAV"),
        )

        shouldDisambiguateSource(sources, "WebDAV") shouldBe false
    }

    /**
     * Creates a source that does not contain chapters
     *
     * @param kind Source type.
     * @param key Source identifier.
     * @param label Source Name.
     * @return Test source Tab.
     */
    private fun source(
        kind: ReaderCacheVariantKind,
        key: String,
        label: String,
    ): CachedSourceTab {
        return CachedSourceTab(kind, key, label, emptyList())
    }
}

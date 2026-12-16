package com.xyoye.mihon.thirdparty.model

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ThirdPartySourceSettingsTest {

    @Test
    fun defaultSourceOrderMatchesInitialProductRules() {
        ThirdPartySourceSettings().sourceOrder shouldBe
            listOf(
                ContentSourceKind.LOCAL,
                ContentSourceKind.CACHE,
                ContentSourceKind.THIRD_PARTY,
                ContentSourceKind.PLUGIN,
            )
    }

    @Test
    fun newSourcesHidePasswordByDefaultOnEdit() {
        config(id = "a", timeout = 10).showPasswordOnEdit shouldBe false
    }

    /** Apply the default two-page pre-drop window when no pre-pages are set. */
    @Test
    fun defaultPrefetchSettingResolvesToTwoPages() {
        val config = config(id = "a", timeout = 10)

        config.readerPrefetchPages shouldBe ThirdPartySourceConfig.DEFAULT_READER_PREFETCH_PAGES_SETTING
        config.effectiveReaderPrefetchPages shouldBe 2
    }

    @Test
    fun normalizedSettingsFillSourcesAndRemoveDuplicateInstances() {
        val settings = ThirdPartySourceSettings(
            sourceOrder = listOf(ContentSourceKind.PLUGIN, ContentSourceKind.PLUGIN),
            instances = listOf(
                config(id = "a", timeout = 1),
                config(id = "a", timeout = 10),
                config(id = "b", timeout = 500),
            ),
        ).normalized()

        settings.sourceOrder shouldBe
            listOf(
                ContentSourceKind.PLUGIN,
                ContentSourceKind.LOCAL,
                ContentSourceKind.THIRD_PARTY,
                ContentSourceKind.CACHE,
            )
        settings.instances.map { it.id } shouldBe listOf("a", "b")
        settings.instances[0].timeoutSeconds shouldBe ThirdPartySourceConfig.MIN_TIMEOUT_SECONDS
        settings.instances[1].timeoutSeconds shouldBe ThirdPartySourceConfig.MAX_TIMEOUT_SECONDS
    }

    /** The custom configuration should limit the number of pre-pages to slider support. */
    @Test
    fun normalizedSettingsClampPrefetchPageCount() {
        val settings = ThirdPartySourceSettings(
            instances = listOf(
                config(id = "a", timeout = 10).copy(readerPrefetchPages = -1),
                config(id = "b", timeout = 10).copy(readerPrefetchPages = 11),
            ),
        ).normalized()

        settings.instances[0].readerPrefetchPages shouldBe ThirdPartySourceConfig.MIN_READER_PREFETCH_PAGES
        settings.instances[0].effectiveReaderPrefetchPages shouldBe 2
        settings.instances[1].readerPrefetchPages shouldBe ThirdPartySourceConfig.MAX_READER_PREFETCH_PAGES
        settings.instances[1].effectiveReaderPrefetchPages shouldBe 10
    }

    private fun config(id: String, timeout: Int) = ThirdPartySourceConfig(
        id = id,
        name = id,
        type = ThirdPartySourceType.WEB_DAV,
        baseUrl = "https://example.invalid/",
        username = "user",
        timeoutSeconds = timeout,
    )
}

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
    fun legacyDefaultSourceOrderMigratesToCacheFirst() {
        val settings = ThirdPartySourceSettings(
            schemaVersion = 2,
            sourceOrder = listOf(
                ContentSourceKind.LOCAL,
                ContentSourceKind.THIRD_PARTY,
                ContentSourceKind.CACHE,
                ContentSourceKind.PLUGIN,
            ),
        ).normalized()

        settings.sourceOrder shouldBe ThirdPartySourceSettings.DEFAULT_SOURCE_ORDER
    }

    @Test
    fun newSourcesHidePasswordByDefaultOnEdit() {
        config(id = "a", timeout = 10).showPasswordOnEdit shouldBe false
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

    private fun config(id: String, timeout: Int) = ThirdPartySourceConfig(
        id = id,
        name = id,
        type = ThirdPartySourceType.WEB_DAV,
        baseUrl = "https://example.invalid/",
        username = "user",
        timeoutSeconds = timeout,
    )
}

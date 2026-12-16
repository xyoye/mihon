package com.xyoye.mihon.thirdparty.config

import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceConfig
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceSettings
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceType
import io.kotest.matchers.shouldBe
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/15
 * desc  : Verifies third-party source defaults, safe decoding, and preservation of user selections.
 */
class ThirdPartySourcePreferencesTest {

    /** Use the first security default value when confirming the absence of an optional field. */
    @Test
    fun usesInitialDefaultsWhenOptionalFieldsAreMissing() {
        val raw = """{"instances":[]}"""

        val settings = decodeThirdPartySourceSettings(JSON, raw)

        settings.schemaVersion shouldBe ThirdPartySourceSettings.CURRENT_SCHEMA_VERSION
        settings.sourceOrder shouldBe ThirdPartySourceSettings.DEFAULT_SOURCE_ORDER
    }

    /** The current application default is automatically used when old instances lack pre-empted fields. */
    @Test
    fun usesDefaultPrefetchCountForLegacyInstance() {
        val raw = JSON.encodeToString(
            ThirdPartySourceSettings(
                instances = listOf(
                    ThirdPartySourceConfig(
                        id = "webdav",
                        name = "WebDAV",
                        type = ThirdPartySourceType.WEB_DAV,
                        baseUrl = "https://example.invalid/",
                        username = "user",
                    ),
                ),
            ),
        )

        val settings = decodeThirdPartySourceSettings(JSON, raw)

        raw.contains("readerPrefetchPages") shouldBe false
        settings.instances.single().effectiveReaderPrefetchPages shouldBe 2
    }

    /** Verifies that a customized source order is not overwritten. */
    @Test
    fun initialSettingsPreserveCustomSourceOrder() {
        val customOrder = listOf(
            ContentSourceKind.LOCAL,
            ContentSourceKind.THIRD_PARTY,
            ContentSourceKind.CACHE,
            ContentSourceKind.PLUGIN,
        )
        val raw = JSON.encodeToString(
            ThirdPartySourceSettings(sourceOrder = customOrder),
        )

        val settings = decodeThirdPartySourceSettings(JSON, raw)

        raw.contains("schemaVersion") shouldBe true
        settings.sourceOrder shouldBe customOrder
    }

    companion object {
        private val JSON = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
    }
}

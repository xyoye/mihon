package com.xyoye.mihon.thirdparty.config

import com.xyoye.mihon.thirdparty.model.ContentSourceKind
import com.xyoye.mihon.thirdparty.model.ThirdPartySourceSettings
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

    /** Verifies that a legacy default configuration without a stored version migrates to the new cache-first order. */
    @Test
    fun missingVersionMigratesLegacyDefaultOrder() {
        val raw = """{"sourceOrder":["LOCAL","THIRD_PARTY","CACHE","PLUGIN"]}"""

        val settings = decodeThirdPartySourceSettings(JSON, raw)

        settings.schemaVersion shouldBe ThirdPartySourceSettings.CURRENT_SCHEMA_VERSION
        settings.sourceOrder shouldBe ThirdPartySourceSettings.DEFAULT_SOURCE_ORDER
    }

    /** Verifies that a customized source order is not overwritten. */
    @Test
    fun explicitNewSchemaPreservesCustomOrder() {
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

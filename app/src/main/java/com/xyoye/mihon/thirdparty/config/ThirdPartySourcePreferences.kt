package com.xyoye.mihon.thirdparty.config

import com.xyoye.mihon.thirdparty.model.ThirdPartySourceSettings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Stores non-sensitive third-party source configuration and falls back safely when persisted data is corrupt.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartySourcePreferences(
    private val preferenceStore: PreferenceStore,
    private val json: Json,
) {
    // The password is stored separately by TrirdPartyCredentialStore, and authentication secrets are not allowed in this preference.
    val settings: Preference<ThirdPartySourceSettings> = preferenceStore.getObjectFromString(
        key = SETTINGS_KEY,
        defaultValue = ThirdPartySourceSettings(),
        serializer = { json.encodeToString(it.normalized()) },
        deserializer = { raw -> decodeThirdPartySourceSettings(json, raw) },
    )

    // Download settings using stand-alone boolean preferences to avoid rewrite complete instance configurations for each switch.
    val downloadFromThirdParty: Preference<Boolean> = preferenceStore.getBoolean(
        DOWNLOAD_FROM_THIRD_PARTY_KEY,
        true,
    )

    companion object {
        private const val SETTINGS_KEY = "xyoye_third_party_source_settings"
        private const val DOWNLOAD_FROM_THIRD_PARTY_KEY = "xyoye_download_from_third_party"
    }
}

/**
 * Decoding and regularizing the durability configuration, retreating to a safe default when parsing failure.
 *
 * Older versions did not always serialize schemaVersion, so configurations without it must use the previous schema.
 *
 * @param json JSON Codec.
 * @param raw Lasting JSON String.
 * @return Configuration after regularization.
 */
internal fun decodeThirdPartySourceSettings(json: Json, raw: String): ThirdPartySourceSettings {
    return try {
        val jsonObject = json.parseToJsonElement(raw).jsonObject
        val decoded = json.decodeFromString<ThirdPartySourceSettings>(raw)
        val versioned = if ("schemaVersion" in jsonObject) {
            // An explicit schema version distinguishes a new custom order from the legacy default order.
            decoded
        } else {
            // Legacy defaults were omitted from JSON; interpreting them with the previous schema enables one-time default-order migration.
            decoded.copy(schemaVersion = ThirdPartySourceSettings.LEGACY_SCHEMA_VERSION)
        }
        versioned.normalized()
    } catch (_: SerializationException) {
        ThirdPartySourceSettings()
    } catch (_: IllegalArgumentException) {
        ThirdPartySourceSettings()
    }
}

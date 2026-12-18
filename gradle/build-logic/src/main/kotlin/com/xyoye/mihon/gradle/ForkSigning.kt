package com.xyoye.mihon.gradle

import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.GradleException
import org.gradle.api.file.Directory
import org.gradle.api.provider.ProviderFactory
import java.util.Properties

/**
 * Keeps Android's debug signature for debug builds and configures a fixed Fork-owned signature for release builds.
 *
 * Release builds remain unsigned when configuration is absent; they never fall back to the current machine's debug key.
 *
 * @param settingsDirectory Project root used to resolve the keystore path.
 * @param providers Reads signing environment variables supplied by CI.
 */
fun ApplicationExtension.configureMihonXSigning(settingsDirectory: Directory, providers: ProviderFactory) {
    val propertiesFile = settingsDirectory.file("mihonx-signing.properties").asFile
    val properties = Properties().apply {
        // Developers may use the ignored local file, while CI can supply every value through environment variables.
        if (propertiesFile.isFile) propertiesFile.inputStream().use(::load)
    }
    val names = mapOf(
        "storeFile" to "MIHONX_SIGNING_STORE_FILE",
        "storePassword" to "MIHONX_SIGNING_STORE_PASSWORD",
        "keyAlias" to "MIHONX_SIGNING_KEY_ALIAS",
        "keyPassword" to "MIHONX_SIGNING_KEY_PASSWORD",
    )
    val values = names.mapValues { (name, environment) ->
        properties.getProperty(name) ?: providers.environmentVariable(environment).orNull
    }
    // Source builds may remain unsigned; an official Fork release must provide the complete independent configuration.
    if (values.values.all { it.isNullOrEmpty() }) return
    if (values.values.any { it.isNullOrEmpty() }) {
        throw GradleException(
            "MihonX signing configuration is incomplete; check mihonx-signing.properties or the MIHONX_SIGNING_* environment variables",
        )
    }
    val signing = signingConfigs.create("mihonxRelease") {
        storeFile = settingsDirectory.asFile.resolve(checkNotNull(values["storeFile"]))
        storePassword = values["storePassword"]
        keyAlias = values["keyAlias"]
        keyPassword = values["keyPassword"]
    }
    if (signing.storeFile?.isFile != true) {
        throw GradleException("The MihonX release keystore does not exist; check the storeFile configuration")
    }
    buildTypes.configureEach {
        // Every non-debug channel uses the same long-lived Fork key, keeping debug and release identities separate.
        if (name != "debug") signingConfig = signing
    }
}

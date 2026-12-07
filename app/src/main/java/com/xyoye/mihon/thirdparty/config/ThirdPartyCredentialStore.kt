package com.xyoye.mihon.thirdparty.config

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * @author xyoye1997@outlook.com
 * @time 2026/12/07
 * @desc Stores third-party content source passwords using Android Keystore.
 */
@Inject
@SingleIn(AppScope::class)
class ThirdPartyCredentialStore(
    context: Context,
) {
    // Secret messages and random vectors can be placed in a general preference, but decrypt keys cannot be exported from Android Keystore.
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    /**
     * Saves the password for the specified instance.
     *
     * @param instanceId Third Party Content Source instance ID.
     * @param password A password to encrypt.
     */
    fun putPassword(instanceId: String, password: String) {
        if (password.isEmpty()) {
            removePassword(instanceId)
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        }
        val encrypted = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
        preferences.edit()
            .putString(ciphertextKey(instanceId), Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(ivKey(instanceId), Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    /**
     * Reads the password for the specified instance.
     *
     * @param instanceId Third Party Content Source instance ID.
     * @return Decrypted Password; returns null if the message does not exist or fails.
     */
    fun getPassword(instanceId: String): String? {
        val ciphertext = preferences.getString(ciphertextKey(instanceId), null) ?: return null
        val iv = preferences.getString(ivKey(instanceId), null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply {
                init(
                    Cipher.DECRYPT_MODE,
                    getOrCreateKey(),
                    GCMParameterSpec(GCM_TAG_LENGTH_BITS, Base64.decode(iv, Base64.NO_WRAP)),
                )
            }
            cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    /**
     * Deletes the password for the specified instance.
     *
     * @param instanceId Third Party Content Source instance ID.
     */
    fun removePassword(instanceId: String) {
        preferences.edit()
            .remove(ciphertextKey(instanceId))
            .remove(ivKey(instanceId))
            .apply()
    }

    /**
     * Fetch or create an AES key that is not exported.
     *
     * @return Keys in Android Keystore.
     */
    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }

    /**
     * Generates the preferred key for the instance encrypt.
     *
     * @param instanceId Third Party Content Source instance ID.
     * @return Secret Word Preferences Key.
     */
    private fun ciphertextKey(instanceId: String) = "${instanceId}_ciphertext"

    /**
     * Generates the preferred key for a random vector of an instance.
     *
     * @param instanceId Third Party Content Source instance ID.
     * @return Random vector preferences.
     */
    private fun ivKey(instanceId: String) = "${instanceId}_iv"

    companion object {
        private const val PREFERENCES_NAME = "xyoye_third_party_credentials"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "xyoye_third_party_content_source_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}

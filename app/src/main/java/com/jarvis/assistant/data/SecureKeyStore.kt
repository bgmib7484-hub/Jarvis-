package com.jarvis.assistant.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and stores the user's BYOK Gemini API key locally using hardware-backed
 * Android Keystore AES-256-GCM (replaces deprecated androidx.security EncryptedSharedPreferences).
 *
 * Security guarantees:
 * - Key material is never logged.
 * - File is excluded from Auto Backup and device transfer rules.
 * - Ciphertext + fresh random IV stored privately in MODE_PRIVATE SharedPreferences.
 */
class SecureKeyStore(
    context: Context,
    private val cipherProvider: KeyCipherProvider = AndroidKeystoreCipherProvider()
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveApiKey(rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val (iv, cipherText) = cipherProvider.encrypt(trimmed.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(KEY_CIPHERTEXT, Base64.encodeToString(cipherText, Base64.NO_WRAP))
                .apply()
            true
        }.getOrDefault(false)
    }

    fun getApiKey(): String? {
        val ivEncoded = prefs.getString(KEY_IV, null) ?: return null
        val ctEncoded = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        return runCatching {
            val iv = Base64.decode(ivEncoded, Base64.NO_WRAP)
            val ct = Base64.decode(ctEncoded, Base64.NO_WRAP)
            String(cipherProvider.decrypt(iv, ct), Charsets.UTF_8).takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun hasApiKey(): Boolean = !getApiKey().isNullOrBlank()

    fun getMaskedApiKey(): String {
        val key = getApiKey() ?: return ""
        return maskKey(key)
    }

    fun clearApiKey() {
        prefs.edit()
            .remove(KEY_IV)
            .remove(KEY_CIPHERTEXT)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "jarvis_secure_store"
        private const val KEY_IV = "api_key_iv"
        private const val KEY_CIPHERTEXT = "api_key_ct"

        fun maskKey(raw: String): String {
            val clean = raw.trim()
            if (clean.isEmpty()) return ""
            if (clean.length <= 8) return "•".repeat(clean.length)
            val prefix = clean.take(4)
            val suffix = clean.takeLast(4)
            return "$prefix••••••••$suffix"
        }
    }
}

interface KeyCipherProvider {
    fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray>
    fun decrypt(iv: ByteArray, cipherText: ByteArray): ByteArray
}

class AndroidKeystoreCipherProvider(
    private val alias: String = DEFAULT_KEY_ALIAS
) : KeyCipherProvider {

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plain: ByteArray): Pair<ByteArray, ByteArray> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val cipherText = cipher.doFinal(plain)
        return cipher.iv to cipherText
    }

    override fun decrypt(iv: ByteArray, cipherText: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), spec)
        return cipher.doFinal(cipherText)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "jarvis_master_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
    }
}

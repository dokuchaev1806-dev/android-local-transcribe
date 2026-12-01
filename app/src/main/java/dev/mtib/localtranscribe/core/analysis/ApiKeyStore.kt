package dev.mtib.localtranscribe.core.analysis

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The DeepSeek API key at rest: AES/GCM with a key that never leaves the Android Keystore, so a
 * copy of the preferences file alone is useless. The model name is stored in the clear.
 */
object ApiKeyStore {
    const val DEFAULT_MODEL = "deepseek-chat"
    const val DEFAULT_BASE_URL = "https://api.deepseek.com/v1"

    private const val PREFS = "deepseek"
    private const val KEY_CT = "key_ct"
    private const val KEY_IV = "key_iv"
    private const val KEY_MODEL = "model"
    private const val KEY_BASE = "base_url"
    private const val ALIAS = "deepseek_api_key"

    fun save(context: Context, apiKey: String) {
        val prefs = prefs(context)
        if (apiKey.isBlank()) {
            clear(context)
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val cipherText = cipher.doFinal(apiKey.trim().toByteArray())
        prefs.edit()
            .putString(KEY_CT, Base64.encodeToString(cipherText, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    /** Returns the stored key, or null when none was saved or the keystore entry is gone. */
    fun load(context: Context): String? {
        val prefs = prefs(context)
        val cipherText = prefs.getString(KEY_CT, null) ?: return null
        val iv = prefs.getString(KEY_IV, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)))
        }.getOrNull()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_CT).remove(KEY_IV).apply()
    }

    /** Chat-completions endpoint; DeepSeek unless the user points the app at their own server. */
    fun endpoint(context: Context): String = baseUrl(context).trimEnd('/') + "/chat/completions"

    fun baseUrl(context: Context): String =
        prefs(context).getString(KEY_BASE, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE_URL

    fun setBaseUrl(context: Context, url: String) {
        val cleaned = url.trim().trimEnd('/')
        prefs(context).edit()
            .putString(KEY_BASE, cleaned.ifBlank { DEFAULT_BASE_URL })
            .apply()
    }

    fun isDefaultServer(context: Context): Boolean = baseUrl(context) == DEFAULT_BASE_URL

    fun model(context: Context): String =
        prefs(context).getString(KEY_MODEL, DEFAULT_MODEL)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL

    fun setModel(context: Context, model: String) {
        prefs(context).edit()
            .putString(KEY_MODEL, model.trim().ifBlank { DEFAULT_MODEL })
            .apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
}

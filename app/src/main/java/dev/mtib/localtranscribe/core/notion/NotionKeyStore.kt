package dev.mtib.localtranscribe.core.notion

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Notion integration token and the parent page it may write under. */
object NotionKeyStore {
    private const val PREFS = "notion"
    private const val KEY_CT = "token_ct"
    private const val KEY_IV = "token_iv"
    private const val KEY_PARENT = "parent"
    private const val ALIAS = "notion_token"

    fun saveToken(context: Context, token: String) {
        val prefs = prefs(context)
        if (token.isBlank()) {
            prefs.edit().remove(KEY_CT).remove(KEY_IV).apply()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val cipherText = cipher.doFinal(token.trim().toByteArray())
        prefs.edit()
            .putString(KEY_CT, Base64.encodeToString(cipherText, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    fun token(context: Context): String? {
        val prefs = prefs(context)
        val cipherText = prefs.getString(KEY_CT, null) ?: return null
        val iv = prefs.getString(KEY_IV, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(cipherText, Base64.NO_WRAP)))
        }.getOrNull()
    }

    fun parentPage(context: Context): String = prefs(context).getString(KEY_PARENT, "")?.trim().orEmpty()

    fun setParentPage(context: Context, pageId: String) {
        prefs(context).edit().putString(KEY_PARENT, normalizeId(pageId)).apply()
    }

    fun isConfigured(context: Context): Boolean =
        !token(context).isNullOrBlank() && parentPage(context).isNotBlank()

    /** Accepts a page id with or without dashes, or a whole Notion URL, and returns the bare id. */
    fun normalizeId(input: String): String {
        val cleaned = input.trim().trimEnd('/').substringAfterLast('-').let { it }
        val hex = cleaned.replace(Regex("[^0-9a-fA-F]"), "")
        if (hex.length >= 32) return format(hex.takeLast(32))
        val fallback = input.replace(Regex("[^0-9a-fA-F]"), "")
        return if (fallback.length >= 32) format(fallback.takeLast(32)) else input.trim()
    }

    private fun format(hex: String): String =
        "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"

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

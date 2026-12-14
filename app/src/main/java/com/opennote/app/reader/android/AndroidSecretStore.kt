package com.opennote.app.reader.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.opennote.app.ClaudeCredentialStore
import com.opennote.app.reader.platform.SecretStore
import com.opennote.app.reader.ui.CLAUDE_KEY
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import androidx.core.content.edit

/**
 * Keeps secrets encrypted with an AES key that never leaves the Android Keystore, so the stored
 * value is useless if the app's files are copied off the tablet. The Claude API key is OpenNote's
 * own (the one its Claude features use), so it is entered once for the whole app.
 */
class AndroidSecretStore(context: Context) : SecretStore {
    private val prefs = context.getSharedPreferences("reader_secrets", Context.MODE_PRIVATE)
    private val alias = "opennote-reader-secrets"
    private val claude = ClaudeCredentialStore(context)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    override fun get(name: String): String? {
        if (name == CLAUDE_KEY) return claude.read().ifBlank { null }
        val stored = prefs.getString(name, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
        }.getOrNull()
    }

    override fun put(name: String, value: String?) {
        if (name == CLAUDE_KEY) {
            claude.write(value?.trim().orEmpty())
            return
        }
        if (value.isNullOrEmpty()) {
            prefs.edit { remove(name) }
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit { putString(name, Base64.encodeToString(encrypted, Base64.NO_WRAP)) }
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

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
 * The encrypted key store behind the providers in [ChatClient.kt]:
 * keys never sit in plain text - each is AES-GCM encrypted with a key
 * that lives in the Android Keystore and never leaves it. Only the
 * ciphertext is kept in app-private prefs. Keys are never logged.
 */
/** The chosen provider/model and the encrypted keys, in app-private prefs. */
class ProviderStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var provider: AiProvider
        get() = AiProvider.byId(prefs.getString(KEY_PROVIDER, null))
        set(value) = prefs.edit().putString(KEY_PROVIDER, value.id).apply()

    fun model(provider: AiProvider): String =
        prefs.getString("model.${provider.id}", null) ?: provider.defaultModel

    /** The model the user actually chose, or null: never a default in disguise. */
    fun savedModel(provider: AiProvider): String? =
        prefs.getString("model.${provider.id}", null)?.takeIf { it.isNotBlank() }

    fun setModel(provider: AiProvider, model: String): Boolean =
        prefs.edit().putString("model.${provider.id}", model.trim()).commit()

    /** A key the agent can actually use: stored and decryptable. */
    fun hasKey(provider: AiProvider): Boolean = !key(provider).isNullOrBlank()

    /** The decrypted key, or null. Callers must never log or show it. */
    fun key(provider: AiProvider): String? {
        val stored = prefs.getString("key.${provider.id}", null) ?: return null
        return runCatching { decrypt(stored) }.getOrNull()
    }

    /** Stores at once (commit, checked): a validated key must survive a kill. */
    fun setKey(provider: AiProvider, key: String): Boolean =
        prefs.edit().putString("key.${provider.id}", encrypt(key.trim())).commit()

    fun removeKey(provider: AiProvider) {
        prefs.edit().remove("key.${provider.id}").commit()
    }

    // The Pixabay key for the Assets panel: same encrypted store, its
    // own slot. Never logged or shown, like the providers' keys.
    fun hasPixabayKey(): Boolean = !pixabayKey().isNullOrBlank()

    fun pixabayKey(): String? {
        val stored = prefs.getString(KEY_PIXABAY, null) ?: return null
        return runCatching { decrypt(stored) }.getOrNull()
    }

    fun setPixabayKey(key: String) {
        prefs.edit().putString(KEY_PIXABAY, encrypt(key.trim())).apply()
    }

    fun removePixabayKey() {
        prefs.edit().remove(KEY_PIXABAY).apply()
    }

    private fun keystoreKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(body, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val (iv, body) = stored.split(":", limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            keystoreKey(),
            GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
        )
        return String(cipher.doFinal(Base64.decode(body, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    private companion object {
        const val PREFS = "jambocut-providers"
        const val KEY_PROVIDER = "provider"
        const val KEY_PIXABAY = "key.pixabay"
        const val ALIAS = "jambocut-provider-keys"
    }
}


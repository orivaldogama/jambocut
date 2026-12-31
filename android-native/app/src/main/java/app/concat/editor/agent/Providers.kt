// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * JamboCut's in-app agent providers (Fase 2): the user's own API key
 * (BYOK) for Grok/xAI, OpenAI, OpenRouter, Gemini or NVIDIA. All five
 * speak the OpenAI chat-completions shape - Gemini and NVIDIA through
 * their OpenAI-compatible endpoints - so one small client serves them
 * all, with per-provider notes where they differ. A consumer
 * subscription (ChatGPT, SuperGrok, Gemini Advanced) or a plain NVIDIA
 * account is not API credit; the key is what counts, and the settings
 * screen says so.
 *
 * Keys never sit in plain text: each is AES-GCM encrypted with a key
 * that lives in the Android Keystore and never leaves it. Only the
 * ciphertext is kept in app-private prefs. Keys are never logged.
 */
enum class AiProvider(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val models: List<String>,
    /** Where the user gets a key, shown in Settings. */
    val keyPage: String,
) {
    OpenAi(
        "openai", "OpenAI", "https://api.openai.com/v1",
        "gpt-5-mini",
        listOf("gpt-5-mini", "gpt-5", "gpt-4.1-mini", "gpt-4.1", "gpt-4o-mini"),
        "platform.openai.com/api-keys",
    ),
    Xai(
        "xai", "Grok (xAI)", "https://api.x.ai/v1",
        "grok-4-fast",
        listOf("grok-4-fast", "grok-4", "grok-3-mini"),
        "console.x.ai",
    ),
    OpenRouter(
        "openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
        "openai/gpt-5-mini",
        listOf(
            "openai/gpt-5-mini", "anthropic/claude-sonnet-4.5",
            "google/gemini-2.5-flash", "x-ai/grok-4-fast",
        ),
        "openrouter.ai/keys",
    ),
    Gemini(
        "gemini", "Gemini (Google)",
        "https://generativelanguage.googleapis.com/v1beta/openai",
        "gemini-2.5-flash",
        listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"),
        "aistudio.google.com/apikey",
    ),
    Nvidia(
        "nvidia", "NVIDIA", "https://integrate.api.nvidia.com/v1",
        "meta/llama-3.3-70b-instruct",
        listOf(
            "meta/llama-3.3-70b-instruct",
            "nvidia/llama-3.3-nemotron-super-49b-v1.5",
            "openai/gpt-oss-120b", "meta/llama-3.1-70b-instruct",
        ),
        "build.nvidia.com",
    ),
    ;

    companion object {
        fun byId(id: String?): AiProvider = entries.firstOrNull { it.id == id } ?: OpenAi
    }
}

/** The chosen provider/model and the encrypted keys, in app-private prefs. */
class ProviderStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var provider: AiProvider
        get() = AiProvider.byId(prefs.getString(KEY_PROVIDER, null))
        set(value) = prefs.edit().putString(KEY_PROVIDER, value.id).apply()

    fun model(provider: AiProvider): String =
        prefs.getString("model.${provider.id}", null) ?: provider.defaultModel

    fun setModel(provider: AiProvider, model: String) {
        prefs.edit().putString("model.${provider.id}", model.trim()).apply()
    }

    fun hasKey(provider: AiProvider): Boolean = prefs.contains("key.${provider.id}")

    /** The decrypted key, or null. Callers must never log or show it. */
    fun key(provider: AiProvider): String? {
        val stored = prefs.getString("key.${provider.id}", null) ?: return null
        return runCatching { decrypt(stored) }.getOrNull()
    }

    fun setKey(provider: AiProvider, key: String) {
        prefs.edit().putString("key.${provider.id}", encrypt(key.trim())).apply()
    }

    fun removeKey(provider: AiProvider) {
        prefs.edit().remove("key.${provider.id}").apply()
    }

    // The Pixabay key for the Assets panel: same encrypted store, its
    // own slot. Never logged or shown, like the providers' keys.
    fun hasPixabayKey(): Boolean = prefs.contains(KEY_PIXABAY)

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

/** One tool the model asked for, assembled from the stream. */
data class ToolCall(val id: String, val name: String, val arguments: String)

/** What one completion cost, when the provider reports it. */
data class Usage(val promptTokens: Int, val completionTokens: Int, val costUsd: Double?)

/** A provider failure in words the settings/chat screens can show. */
class ProviderException(message: String) : Exception(message)

/**
 * The OpenAI-shaped chat client every provider above answers. Blocking:
 * call it off the main thread. [cancel] drops the connection mid-stream.
 */
class ChatClient {
    @Volatile
    private var connection: HttpURLConnection? = null

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
        connection?.disconnect()
    }

    /**
     * One streaming completion. Text arrives through [onToken] as it is
     * written; the return is the whole assistant message (text + tool
     * calls) ready to append to the history, with usage when reported.
     */
    fun complete(
        provider: AiProvider,
        apiKey: String,
        model: String,
        messages: JSONArray,
        tools: JSONArray?,
        onToken: (String) -> Unit,
    ): Pair<JSONObject, Usage?> {
        cancelled = false
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", true)
        if (tools != null && tools.length() > 0) {
            body.put("tools", tools)
            body.put("tool_choice", "auto")
        }
        // Gemini's compatible endpoint rejects unknown fields and
        // NVIDIA's does not promise this one; the rest report usage in
        // the stream only when asked.
        if (provider != AiProvider.Gemini && provider != AiProvider.Nvidia) {
            body.put("stream_options", JSONObject().put("include_usage", true))
        }
        val conn = open(provider, apiKey, "/chat/completions")
        connection = conn
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) throw failure(provider, conn)
            return readStream(conn, onToken)
        } catch (error: ProviderException) {
            throw error
        } catch (error: Exception) {
            if (cancelled) throw ProviderException(CANCELLED)
            throw ProviderException(error.message ?: "network")
        } finally {
            connection = null
            conn.disconnect()
        }
    }

    /** The smallest real call: proves the key and model answer. */
    fun test(provider: AiProvider, apiKey: String, model: String) {
        val messages = JSONArray().put(
            JSONObject().put("role", "user").put("content", "ping"),
        )
        complete(provider, apiKey, model, messages, null) {}
    }

    /**
     * The account's models, and the key's proof: `GET /models` on the
     * same OpenAI-compatible base every provider here answers -
     * Gemini's compatible endpoint included. A wrong key fails here
     * with the provider's own words, before anything is saved.
     * Blocking: call it off the main thread.
     */
    fun listModels(provider: AiProvider, apiKey: String): List<ProviderModel> {
        cancelled = false
        val conn = URL(provider.baseUrl + "/models").openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("Authorization", "Bearer $apiKey")
        if (provider == AiProvider.OpenRouter) {
            conn.setRequestProperty("X-Title", "JamboCut")
        }
        connection = conn
        try {
            if (conn.responseCode !in 200..299) throw failure(provider, conn)
            val body = conn.inputStream.bufferedReader().readText()
            return ProviderModels.ordered(ProviderModels.parse(body), provider.models)
        } catch (error: ProviderException) {
            throw error
        } catch (error: Exception) {
            if (cancelled) throw ProviderException(CANCELLED)
            throw ProviderException(error.message ?: "network")
        } finally {
            connection = null
            conn.disconnect()
        }
    }

    private fun open(provider: AiProvider, apiKey: String, path: String): HttpURLConnection {
        val conn = URL(provider.baseUrl + path).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 20_000
        conn.readTimeout = 180_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer $apiKey")
        if (provider == AiProvider.OpenRouter) {
            conn.setRequestProperty("X-Title", "JamboCut")
        }
        return conn
    }

    private fun failure(provider: AiProvider, conn: HttpURLConnection): ProviderException {
        val text = runCatching {
            conn.errorStream?.bufferedReader()?.readText().orEmpty()
        }.getOrDefault("")
        // OpenAI-shaped errors carry error.message; NVIDIA sometimes
        // answers with a bare detail/title instead. ProviderModels
        // reads both, and the unit tests pin the wording down.
        return ProviderException(
            ProviderModels.errorMessage(provider.label, conn.responseCode, text),
        )
    }

    private fun readStream(
        conn: HttpURLConnection,
        onToken: (String) -> Unit,
    ): Pair<JSONObject, Usage?> {
        val text = StringBuilder()
        val calls = sortedMapOf<Int, ToolCallBuilder>()
        var usage: Usage? = null
        conn.inputStream.bufferedReader().use { reader: BufferedReader ->
            while (true) {
                if (cancelled) throw ProviderException(CANCELLED)
                val line = reader.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data == "[DONE]") break
                val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                chunk.optJSONObject("usage")?.let { u ->
                    usage = Usage(
                        promptTokens = u.optInt("prompt_tokens"),
                        completionTokens = u.optInt("completion_tokens"),
                        costUsd = if (u.has("cost")) u.optDouble("cost") else null,
                    )
                }
                val delta = chunk.optJSONArray("choices")
                    ?.optJSONObject(0)?.optJSONObject("delta") ?: continue
                val piece = delta.optString("content")
                if (piece.isNotEmpty()) {
                    text.append(piece)
                    onToken(piece)
                }
                val toolDeltas = delta.optJSONArray("tool_calls") ?: continue
                for (i in 0 until toolDeltas.length()) {
                    val part = toolDeltas.optJSONObject(i) ?: continue
                    val builder = calls.getOrPut(part.optInt("index")) { ToolCallBuilder() }
                    if (part.has("id")) builder.id = part.optString("id")
                    part.optJSONObject("function")?.let { fn ->
                        if (fn.has("name")) builder.name += fn.optString("name")
                        if (fn.has("arguments")) builder.arguments += fn.optString("arguments")
                    }
                }
            }
        }
        val message = JSONObject().put("role", "assistant")
        message.put("content", if (text.isEmpty()) JSONObject.NULL else text.toString())
        if (calls.isNotEmpty()) {
            val array = JSONArray()
            for ((_, call) in calls) {
                array.put(
                    JSONObject()
                        .put("id", call.id)
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", call.name)
                                .put("arguments", call.arguments.ifEmpty { "{}" }),
                        ),
                )
            }
            message.put("tool_calls", array)
        }
        return message to usage
    }

    private class ToolCallBuilder {
        var id: String = ""
        var name: String = ""
        var arguments: String = ""
    }

    companion object {
        const val CANCELLED = "cancelled"
    }
}

/** The tool calls of an assistant message, in order. */
fun toolCallsOf(message: JSONObject): List<ToolCall> {
    val array = message.optJSONArray("tool_calls") ?: return emptyList()
    return (0 until array.length()).mapNotNull { i ->
        val call = array.optJSONObject(i) ?: return@mapNotNull null
        val fn = call.optJSONObject("function") ?: return@mapNotNull null
        ToolCall(
            id = call.optString("id"),
            name = fn.optString("name"),
            arguments = fn.optString("arguments").ifEmpty { "{}" },
        )
    }
}

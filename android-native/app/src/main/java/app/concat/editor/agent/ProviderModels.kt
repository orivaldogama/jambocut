// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

/** One model the user's account can call, as the provider lists it. */
data class ProviderModel(val id: String, val label: String = id)

/**
 * Reading a provider's model list, with no Android in sight so the
 * unit tests can pin every shape down. All five providers answer
 * `GET {base}/models` in the OpenAI shape (`data[].id`, OpenRouter
 * adding `data[].name`) - Gemini through its OpenAI-compatible
 * endpoint - and Gemini's native shape (`models[].name` as
 * `models/<id>`, with `displayName` and `supportedGenerationMethods`)
 * is read too, so either answer works. A small scanner instead of
 * org.json: the shape is shallow, and this stays testable on the JVM
 * where Android's org.json is only a stub.
 */
object ProviderModels {
    fun parse(body: String): List<ProviderModel> {
        val entries = arrayObjects(body, "data") ?: arrayObjects(body, "models")
            ?: return emptyList()
        val seen = mutableSetOf<String>()
        val out = mutableListOf<ProviderModel>()
        for (entry in entries) {
            val methods = stringArray(entry, "supportedGenerationMethods")
            if (methods != null && "generateContent" !in methods) continue
            val rawId = stringField(entry, "id")
                ?: stringField(entry, "name")?.removePrefix("models/")
                ?: continue
            val id = rawId.trim()
            if (id.isEmpty() || !seen.add(id)) continue
            val label = stringField(entry, "displayName")?.takeIf { it.isNotBlank() }
                ?: stringField(entry, "name")?.takeIf { it.isNotBlank() && it != id && !it.startsWith("models/") }
                ?: id
            out += ProviderModel(id, label)
        }
        return out
    }

    /** Search as the picker offers it: every word, id or label, any case. */
    fun filter(models: List<ProviderModel>, query: String): List<ProviderModel> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val unique = models.distinctBy { it.id }
        if (words.isEmpty()) return unique
        return unique.filter { model ->
            val haystack = "${model.id} ${model.label}".lowercase()
            words.all { it in haystack }
        }
    }

    /** The known-good suggestions first (in their order), then A-Z. */
    fun ordered(models: List<ProviderModel>, suggested: List<String>): List<ProviderModel> {
        val unique = models.distinctBy { it.id }
        val byId = unique.associateBy { it.id }
        val first = suggested.distinct().mapNotNull { byId[it] }
        val rest = unique.filter { it.id !in suggested }.sortedBy { it.id.lowercase() }
        return first + rest
    }

    /**
     * A provider failure in words a screen can show, keeping the
     * provider's own cause: OpenAI-shaped `error.message`, NVIDIA's
     * bare `detail`/`title`, or just the status when neither reads.
     */
    fun errorMessage(label: String, status: Int, body: String): String {
        val detail = stringField(body, "message")
            ?: stringField(body, "detail")
            ?: stringField(body, "title")
            ?: ""
        return "$label $status: $detail".trim().removeSuffix(":")
    }

    /** The objects of the top-level `"key": [ {...}, ... ]` array. */
    private fun arrayObjects(body: String, key: String): List<String>? {
        val keyAt = body.indexOf("\"$key\"")
        if (keyAt < 0) return null
        var i = body.indexOf('[', keyAt)
        if (i < 0) return null
        val out = mutableListOf<String>()
        i++
        while (i < body.length) {
            when (body[i]) {
                ']' -> return out
                '{' -> {
                    val end = matchingBrace(body, i) ?: return out
                    out += body.substring(i, end + 1)
                    i = end + 1
                }
                else -> i++
            }
        }
        return out
    }

    /** Index of the `}` closing the `{` at [start], strings respected. */
    private fun matchingBrace(text: String, start: Int): Int? {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            when {
                escaped -> escaped = false
                inString && c == '\\' -> escaped = true
                c == '"' -> inString = !inString
                !inString && c == '{' -> depth++
                !inString && c == '}' -> if (--depth == 0) return i
            }
        }
        return null
    }

    private fun stringField(obj: String, field: String): String? {
        val match = Regex(
            "\"" + Regex.escape(field) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"",
        ).find(obj) ?: return null
        return unescape(match.groupValues[1])
    }

    private fun stringArray(obj: String, field: String): List<String>? {
        val keyAt = obj.indexOf("\"$field\"")
        if (keyAt < 0) return null
        val open = obj.indexOf('[', keyAt)
        val close = if (open < 0) -1 else obj.indexOf(']', open)
        if (open < 0 || close < 0) return null
        return Regex("\"((?:[^\"\\\\]|\\\\.)*)\"")
            .findAll(obj.substring(open, close))
            .map { unescape(it.groupValues[1]) }
            .toList()
    }

    private fun unescape(text: String): String {
        if ('\\' !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c != '\\' || i + 1 >= text.length) {
                out.append(c)
                i++
                continue
            }
            when (val next = text[i + 1]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'u' -> {
                    val hex = text.substring(i + 2, minOf(i + 6, text.length))
                    val code = hex.toIntOrNull(16)
                    if (code != null && hex.length == 4) {
                        out.append(code.toChar())
                        i += 4
                    } else {
                        out.append(next)
                    }
                }
                else -> out.append(next)
            }
            i += 2
        }
        return out.toString()
    }
}

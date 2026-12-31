// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import android.content.Context
import java.io.File

/**
 * Where the agent's memory lives: the soul in app preferences
 * (global, edited in Settings), MEMORIA.md and chat.json inside the
 * project folder, beside credits.json. Files the user owns: they
 * survive provider and model changes, and clearing the chat removes
 * only chat.json.
 */
class AgentMemoryStore(context: Context, private val projectPath: String?) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var soul: String
        get() = prefs.getString(KEY_SOUL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SOUL, value).apply()

    private fun file(name: String): File? = projectPath?.let { File(it, name) }

    fun projectMemory(): String =
        file(PROJECT_MEMORY_FILE)?.takeIf { it.exists() }
            ?.let { runCatching { it.readText() }.getOrNull() } ?: ""

    fun saveProjectMemory(text: String) {
        val target = file(PROJECT_MEMORY_FILE) ?: return
        runCatching {
            if (text.isBlank()) target.delete() else target.writeText(text)
        }
    }

    fun loadHistory(): List<ChatEntry> =
        decodeChatHistory(
            file(CHAT_HISTORY_FILE)?.takeIf { it.exists() }
                ?.let { runCatching { it.readText() }.getOrNull() },
        )

    fun saveHistory(entries: List<ChatEntry>) {
        val target = file(CHAT_HISTORY_FILE) ?: return
        runCatching { target.writeText(encodeChatHistory(entries)) }
    }

    fun clearHistory() {
        clearChatHistory { name -> file(name)?.delete() }
    }

    private companion object {
        const val PREFS = "jambocut-agent"
        const val KEY_SOUL = "soul"
    }
}

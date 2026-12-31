// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * The agent's memory, in the open: a global soul the user edits in
 * Settings, and a MEMORIA.md inside each project folder. The system
 * prompt is base + soul + project memory, in that order; the chat
 * history is one file per project (chat.json beside MEMORIA.md),
 * cleared without touching the memory. Pure logic, unit-tested;
 * the file work lives in AgentMemoryStore.
 */
fun assembleSystemPrompt(base: String, soul: String?, projectMemory: String?): String {
    val parts = mutableListOf(base.trim())
    soul?.trim()?.takeIf { it.isNotEmpty() }?.let {
        parts += "The user's standing instructions for how you work (soul):\n$it"
    }
    projectMemory?.trim()?.takeIf { it.isNotEmpty() }?.let {
        parts += "What is known about this project (MEMORIA.md):\n$it"
    }
    return parts.joinToString("\n\n")
}

/** One visible chat line, as persisted: user, agent, tool or note. */
data class ChatEntry(val role: String, val text: String, val state: String = "")

fun encodeChatHistory(entries: List<ChatEntry>): String {
    val array = JSONArray()
    for (entry in entries) {
        array.put(
            JSONObject()
                .put("role", entry.role)
                .put("text", entry.text)
                .put("state", entry.state),
        )
    }
    return array.toString()
}

fun decodeChatHistory(raw: String?): List<ChatEntry> {
    if (raw.isNullOrBlank()) return emptyList()
    val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    return buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val role = item.optString("role")
            val text = item.optString("text")
            if (role.isNotEmpty()) add(ChatEntry(role, text, item.optString("state")))
        }
    }
}

const val CHAT_HISTORY_FILE = "chat.json"
const val PROJECT_MEMORY_FILE = "MEMORIA.md"

/** Clearing the conversation removes only the history file. */
fun clearChatHistory(delete: (String) -> Unit) = delete(CHAT_HISTORY_FILE)

/** What the floating button says at a glance. */
enum class FabStatus { Idle, Working, AwaitingApproval, Done }

fun fabStatus(busy: Boolean, awaitingApproval: Boolean, unread: Int): FabStatus = when {
    awaitingApproval -> FabStatus.AwaitingApproval
    busy -> FabStatus.Working
    unread > 0 -> FabStatus.Done
    else -> FabStatus.Idle
}

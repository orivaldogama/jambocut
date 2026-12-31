// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama
package app.concat.editor.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentMemoryTest {
    @Test fun promptJoinsBaseSoulAndProjectMemory() {
        val prompt = assembleSystemPrompt("BASE", "be brief", "Reels da loja, legenda grande")
        assertTrue(prompt.startsWith("BASE"))
        assertTrue(prompt.contains("be brief"))
        assertTrue(prompt.contains("Reels da loja"))
        assertTrue(prompt.indexOf("be brief") < prompt.indexOf("Reels da loja"))
    }
    @Test fun promptSkipsBlankSoulAndMemory() {
        assertEquals("BASE", assembleSystemPrompt("BASE", "  ", ""))
        assertEquals("BASE", assembleSystemPrompt("BASE", null, null))
    }
    @Test fun historyRoundTrips() {
        val lines = listOf(
            ChatEntry("user", "corta os silêncios"),
            ChatEntry("agent", "Cortei 7 trechos."),
            ChatEntry("tool", "clips_remove", "done"),
        )
        assertEquals(lines, decodeChatHistory(encodeChatHistory(lines)))
    }
    @Test fun historyDecodeToleratesGarbage() {
        assertEquals(emptyList<ChatEntry>(), decodeChatHistory("not json"))
        assertEquals(emptyList<ChatEntry>(), decodeChatHistory(""))
        assertEquals(emptyList<ChatEntry>(), decodeChatHistory(null))
    }
    @Test fun clearingHistoryKeepsMemory() {
        val files = mutableMapOf("MEMORIA.md" to "memória", "chat.json" to "[1]")
        clearChatHistory { name -> files.remove(name) }
        assertEquals("memória", files["MEMORIA.md"])
        assertFalse(files.containsKey("chat.json"))
    }
    @Test fun fabStatusPriority() {
        assertEquals(FabStatus.AwaitingApproval, fabStatus(busy = true, awaitingApproval = true, unread = 3))
        assertEquals(FabStatus.Working, fabStatus(busy = true, awaitingApproval = false, unread = 0))
        assertEquals(FabStatus.Done, fabStatus(busy = false, awaitingApproval = false, unread = 2))
        assertEquals(FabStatus.Idle, fabStatus(busy = false, awaitingApproval = false, unread = 0))
    }
    @Test fun projectFormatsCoverSocialPresets() {
        val formats = ProjectFormats.all
        assertEquals(listOf(1080 to 1920, 1080 to 1920, 1080 to 1350, 1080 to 1080, 1920 to 1080),
            formats.map { it.width to it.height })
        assertTrue(formats.all { it.fps == 30 })
        assertEquals("9:16", formats[0].aspectLabel)
        assertEquals("4:5", formats[2].aspectLabel)
    }
}

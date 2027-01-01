// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chat loop's pure parts: history validity, approval, schema. */
class AgentChatLogicTest {
    @Test
    fun `unanswered tool calls are answered so history stays valid`() {
        val history = JSONArray()
            .put(JSONObject().put("role", "user").put("content", "cut it"))
            .put(
                JSONObject().put("role", "assistant").put("content", JSONObject.NULL)
                    .put(
                        "tool_calls",
                        JSONArray()
                            .put(call("c1", "clips_remove"))
                            .put(call("c2", "timeline_read")),
                    ),
            )
            .put(
                JSONObject().put("role", "tool").put("tool_call_id", "c1")
                    .put("content", "done"),
            )
        val repaired = repairToolHistory(history, "cancelled before it ran")
        assertEquals(1, repaired)
        assertEquals(4, history.length())
        val last = history.getJSONObject(3)
        assertEquals("tool", last.getString("role"))
        assertEquals("c2", last.getString("tool_call_id"))
        // Repairing again is a no-op.
        assertEquals(0, repairToolHistory(history, "x"))
    }

    private fun call(id: String, name: String) = JSONObject()
        .put("id", id).put("type", "function")
        .put("function", JSONObject().put("name", name).put("arguments", "{}"))

    @Test
    fun `destructive and outward tools need approval`() {
        for (name in listOf(
            "clips_remove", "project_close", "export_start", "export_cancel",
            "keyframe_clear", "title_clear_word_styles", "project_create",
            "project_open", "project_set_video",
        )) {
            assertTrue(name, needsApproval(name, "{}"))
        }
        for (name in listOf("timeline_read", "clip_trim", "project_save", "export_status")) {
            assertFalse(name, needsApproval(name, "{}"))
        }
        // edit_apply is approved when the command inside it deletes.
        assertTrue(
            needsApproval(
                "edit_apply",
                """{"command":{"op":"batch","commands":[{"op":"removeClips"}]}}""",
            ),
        )
        assertFalse(needsApproval("edit_apply", """{"command":{"op":"addTrack"}}"""))
    }

    @Test
    fun `project path is forced to the open project`() {
        val args = JSONObject().put("path", "/somewhere/else").put("clipId", "c1")
        assertEquals("/open", forceProjectPath("clips_remove", args, "/open").getString("path"))
        val noPath = JSONObject()
        assertEquals("/open", forceProjectPath("timeline_read", noPath, "/open").getString("path"))
        // media_probe's path is a media file, not the project: untouched.
        val probe = JSONObject().put("path", "/media/a.mp4")
        assertEquals("/media/a.mp4", forceProjectPath("media_probe", probe, "/open").getString("path"))
        // Job tools take no path at all.
        val status = JSONObject().put("job", "j1").put("path", "/open")
        assertFalse(forceProjectPath("export_status", status, "/open").has("path"))
    }

    @Test
    fun `prune schema keeps properties however they are named`() {
        val schema = JSONObject(
            """{"type":"object","properties":{
              "format":{"type":"string"},
              "default":{"type":"number"},
              "additionalProperties":{"type":"boolean"},
              "title":{"type":"string","format":"date-time","default":"x"}
            },"required":["format"]}""",
        )
        val pruned = pruneSchema(schema)
        val properties = pruned.getJSONObject("properties")
        assertTrue(properties.has("format"))
        assertTrue(properties.has("default"))
        assertTrue(properties.has("additionalProperties"))
        // The dialect keywords inside a property still go.
        assertFalse(properties.getJSONObject("title").has("format"))
        assertFalse(properties.getJSONObject("title").has("default"))
    }

    @Test
    fun `prune schema anyOf keeps its sibling properties`() {
        val schema = JSONObject(
            """{"type":"object",
              "properties":{"name":{"type":"string"}},
              "required":["name"],
              "anyOf":[{"type":"object","properties":{"extra":{"type":"number"}}},
                       {"type":"null"}]}""",
        )
        val pruned = pruneSchema(schema)
        val properties = pruned.getJSONObject("properties")
        assertTrue(properties.has("name"))
        assertTrue(properties.has("extra"))
        assertEquals("name", pruned.getJSONArray("required").getString(0))
    }

    @Test
    fun `tools cache never keeps an error or an empty list`() {
        assertTrue(shouldCacheTools(toolCount = 50, hasError = false))
        assertFalse(shouldCacheTools(toolCount = 0, hasError = false))
        assertFalse(shouldCacheTools(toolCount = 50, hasError = true))
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.api

import android.view.Surface
import app.concat.editor.engine.EngineBridge
import app.concat.editor.engine.PreviewBridge
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The API client's honesty: a created project is opened by the folder
 * its reply names (never by racing recents), and a reply that is not a
 * project view is a named failure, not an empty project.
 */
class ConcatApiTest {
    /** An engine that answers each method from [replies] and counts the asks. */
    private class Stub(private val replies: Map<String, String>) : EngineBridge {
        override val isFake = true
        override val events: SharedFlow<String> = MutableSharedFlow()
        val asked = mutableListOf<String>()

        override fun call(request: String): String {
            val method = JSONObject(request).optString("method")
            asked += method
            return replies[method] ?: """{"error":{"code":"failed","message":"no stub for $method"}}"""
        }

        override fun preview(projectPath: String): PreviewBridge =
            throw UnsupportedOperationException("no preview in a stub")
    }

    @Test
    fun `createProject returns the folder the reply names, without asking recents`() = runBlocking {
        val stub = Stub(
            mapOf(
                "project.create" to """{"result":{"path":"/projects/Phone","project":{},"settings":{}}}""",
                // Recents would name another project, created since.
                "project.list" to """{"result":[{"path":"/projects/Other","name":"Other"}]}""",
            ),
        )
        val path = ConcatApi(stub).createProject("/projects", "Phone", 1080, 1920, 30)
        assertEquals("/projects/Phone", path)
        assertEquals(listOf("project.create"), stub.asked)
    }

    @Test
    fun `createProject without a folder in the reply fails by name`() {
        val stub = Stub(mapOf("project.create" to """{"result":{"project":{},"settings":{}}}"""))
        val error = assertThrows(ApiException::class.java) {
            runBlocking { ConcatApi(stub).createProject("/projects", "Phone", 1080, 1920, 30) }
        }
        assertTrue(error.message.contains("did not name its folder"))
    }

    @Test
    fun `a view reply that is null is a failure, not an empty project`() {
        val stub = Stub(mapOf("project.get" to """{"result":null}"""))
        val error = assertThrows(ApiException::class.java) {
            runBlocking { ConcatApi(stub).get("/projects/Phone") }
        }
        assertTrue(error.message.contains("no result"))
    }

    @Test
    fun `a view reply without a project is a failure, not an empty project`() {
        val stub = Stub(mapOf("project.get" to """{"result":{"settings":{}}}"""))
        val error = assertThrows(ApiException::class.java) {
            runBlocking { ConcatApi(stub).get("/projects/Phone") }
        }
        assertTrue(error.message.contains("without a project"))
    }

    @Test
    fun `the agent number reads from the version name past 255`() {
        assertEquals(300, app.concat.editor.agent.Updater.agentOf("0.2.15-agent.300"))
        assertEquals(12, app.concat.editor.agent.Updater.agentOf("0.2.15-agent.12"))
        assertEquals(0, app.concat.editor.agent.Updater.agentOf("0.2.15"))
    }

    // Surface is named only so the stub's preview signature reads whole.
    @Suppress("unused")
    private fun surfaceType(): Class<Surface> = Surface::class.java
}

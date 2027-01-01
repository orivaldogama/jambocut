// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.engine

import android.content.Context
import app.concat.editor.R
import android.util.Log
import android.view.Surface
import app.concat.editor.BuildConfig
import kotlinx.coroutines.flow.SharedFlow

/**
 * The editor as the app holds it: the API's one JSON call, its events, and
 * a preview per open project. Two implementations: [FakeEngineBridge],
 * in memory, for a build without the engine, and `NativeEngineBridge`
 * (src/native/java) over the UniFFI `EditorApi`.
 *
 * Every method but [events] may block; call them off the main thread,
 * except [PreviewBridge.attachSurface] and [PreviewBridge.detachSurface],
 * which belong to the SurfaceHolder callbacks that must wait for them.
 */
interface EngineBridge {
    /** True for the in-memory stand-in. */
    val isFake: Boolean

    /**
     * Every event the API raises, as its JSON object. The last events
     * are replayed to a new collector, so a job's terminal event
     * (`export.done`, `captions.failed`, ...) is not lost because the
     * screen that waits for it subscribed after it fired; consumers
     * match events by job id, so a replayed event for a finished job
     * is ignored.
     */
    val events: SharedFlow<String>

    /** One request, `{"method": ...}`, and its reply: `{"result": ...}` or `{"error": ...}`. */
    fun call(request: String): String

    /**
     * One MCP message answered by the engine's tool catalogue over this
     * same API (the remote-control server); "" for a notification. The
     * in-memory stand-in has no catalogue, so it refuses in protocol.
     */
    fun mcpCall(message: String): String =
        """{"jsonrpc":"2.0","id":null,"error":{"code":-32603,"message":"no engine in this build"}}"""

    /**
     * [mcpCall], with every message the server writes handed to [onEvent]
     * as it is written - a long tool's progress notifications, then the
     * reply - for the remote-control server's event stream. The reply is
     * also returned. The stand-in has no progress to report, so its one
     * refusal is the only event.
     */
    fun mcpCallStreaming(message: String, onEvent: (String) -> Unit): String {
        val answer = mcpCall(message)
        if (answer.isNotBlank()) onEvent(answer)
        return answer
    }

    /** The picture and sound of an open project. */
    fun preview(projectPath: String): PreviewBridge
}

/** One project's picture and sound. */
interface PreviewBridge {
    /**
     * Draws on [surface]; `mode` is "vulkan", "gl" or "cpu". Throws
     * with the reason when the surface would not attach - never a
     * silent black preview.
     */
    fun attachSurface(surface: Surface, width: Int, height: Int, mode: String)

    /**
     * Returns once nothing draws on the surface any more. Does not
     * throw from `surfaceDestroyed`; a detach that could not finish in
     * time is in [lastError] and still releases the surface when the
     * render thread reaches it.
     */
    fun detachSurface()

    /** Reads the edit again: after every change sent through the API. Throws with the reason on failure. */
    fun refresh()
    fun play()
    fun pause()
    fun seek(seconds: Double)
    fun position(): Double
    fun duration(): Double
    fun isPlaying(): Boolean

    /** Lets the preview's device and audio stream go. */
    fun release()

    /**
     * Whether the preview moved to a slower way of drawing because the
     * phone's graphics failed under it; the editor says so.
     */
    fun slower(): Boolean = false

    /** The last preview failure in words, or null: attach, refresh, a restarted render thread. */
    fun lastError(): String? = null
}

/** Why a release build has no engine: it shows this rather than run on the stand-in. */
class EngineUnavailable(message: String, cause: Throwable) : RuntimeException(message, cause)

/**
 * Picks the native bridge when it was compiled in and its library loads.
 * A debug build falls back to the in-memory engine, for working on the
 * screens without the engine. A release build never does: the stand-in keeps
 * nothing, so somebody's edits would vanish. It throws [EngineUnavailable].
 */
object EngineFactory {
    private const val TAG = "concat-engine"

    fun create(context: Context): EngineBridge {
        try {
            val native = Class.forName("app.concat.editor.engine.NativeEngineBridge")
            return native.getConstructor(Context::class.java).newInstance(context) as EngineBridge
        } catch (error: ClassNotFoundException) {
            if (!BuildConfig.DEBUG) throw EngineUnavailable(context.getString(R.string.phoneEngine_noEngine), error)
            Log.i(TAG, "built without the engine's bindings: the in-memory engine stands in")
        } catch (error: Throwable) {
            val cause = (error as? java.lang.reflect.InvocationTargetException)?.targetException ?: error
            if (!BuildConfig.DEBUG) throw EngineUnavailable(context.getString(R.string.phoneEngine_wouldNotStart, cause.message ?: cause.javaClass.simpleName), cause)
            // A library that will not load (wrong ABI, a missing .so) is the
            // fake engine in a debug build, not a dead app.
            Log.e(TAG, "the native engine would not start; the in-memory engine stands in", cause)
        }
        return FakeEngineBridge(context)
    }
}

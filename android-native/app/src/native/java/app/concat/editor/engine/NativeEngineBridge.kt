// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

package app.concat.editor.engine

import android.content.Context
import android.util.Log
import android.view.Surface
import app.concat.editor.ConcatNative
import java.io.File
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import uniffi.concat_mobile.ApiEvents
import uniffi.concat_mobile.EditorApi
import uniffi.concat_mobile.KeepAwake
import uniffi.concat_mobile.McpEvents
import uniffi.concat_mobile.Preview
import uniffi.concat_mobile.setKeepAwake

/**
 * The engine itself, through the UniFFI bindings build-rust.sh generates.
 * Compiled only when they exist (app/build.gradle.kts); [EngineFactory]
 * finds it by name, so nothing in src/main names it.
 */
@Suppress("unused") // Made by reflection in EngineFactory.
class NativeEngineBridge(context: Context) : EngineBridge {
    override val isFake = false

    // Replayed to a late collector: a job's terminal event must not be
    // lost because the screen subscribed after it fired. Progress
    // floods drop oldest; the terminal event is a job's last, and the
    // replay window holds it past any one job's progress.
    private val _events = MutableSharedFlow<String>(
        replay = 512,
        extraBufferCapacity = 512,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val events: SharedFlow<String> = _events

    private val api: EditorApi

    /** Held for the process: the phone's text-to-speech stays bound while it lives. */
    private val phoneVoice: AndroidPhoneVoice

    init {
        // Loads the library, and hands it the JavaVM and Context first.
        ConcatNative.init(context.applicationContext, context.filesDir.absolutePath)
        // Settings, recents, templates and models in one folder, the one the
        // Slint app used (its XDG bases were the files folder, under the
        // host's identifier), so an update over it keeps every project in
        // recents, the downloaded models and the settings.
        val home = File(context.filesDir, "app.concat.editor").apply { mkdirs() }
        // Everywhere the app itself writes through the engine - files
        // (settings, models, picked media), cache (exports, covers)
        // and the projects folder on shared storage. An MCP agent over
        // this same API is confined to the same roots.
        val writeRoots = listOfNotNull(
            context.filesDir,
            context.cacheDir,
            context.getExternalFilesDir(null),
        ).map { it.apply { mkdirs() }.absolutePath }
        api = EditorApi(
            home.absolutePath,
            home.absolutePath,
            writeRoots,
            object : ApiEvents {
                // On whichever engine thread raised it; the flow takes it from any.
                override fun event(json: String) {
                    _events.tryEmit(json)
                }
            },
        )
        // Starts the phone's text-to-speech, which offers itself to read
        // aloud once it is up.
        phoneVoice = AndroidPhoneVoice(context)
        setKeepAwake(object : KeepAwake {
            override fun stayAwake(on: Boolean) {
                Wakefulness.held.value = on
            }
        })
    }

    override fun call(request: String): String = api.call(request)

    override fun mcpCall(message: String): String = api.mcpCall(message)

    override fun mcpCallStreaming(message: String, onEvent: (String) -> Unit): String =
        api.mcpCallStreaming(
            message,
            object : McpEvents {
                // On the thread running the call; the server writes each
                // message to its socket from here.
                override fun event(json: String) = onEvent(json)
            },
        )

    override fun preview(projectPath: String): PreviewBridge = NativePreview(api.preview(projectPath))
}

private class NativePreview(private val preview: Preview) : PreviewBridge {
    @Volatile
    private var failure: String? = null

    override fun attachSurface(surface: Surface, width: Int, height: Int, mode: String) {
        val window = ConcatNative.windowFromSurface(surface)
        if (window == 0L) {
            val why = "the surface gave no window to draw on"
            failure = why
            throw IllegalStateException(why)
        }
        try {
            // The engine consumes the window reference on failure as on
            // success (releasing it, or queueing its release), so there
            // is nothing to hand back here - and no silent black
            // preview: the reason goes to the caller.
            val described = preview.attachSurface(window.toULong(), width.toUInt(), height.toUInt(), mode)
            failure = null
            Log.i("concat-preview", "attached ${width}x$height: $described")
        } catch (error: Exception) {
            failure = error.message ?: "the surface would not attach"
            Log.e("concat-preview", "the surface would not attach", error)
            throw error
        }
    }

    override fun detachSurface() {
        try {
            preview.detachSurface()
        } catch (error: Exception) {
            // surfaceDestroyed must return; the queued detach still
            // releases the surface, and the reason stays readable.
            failure = error.message ?: "the surface was not let go in time"
            Log.e("concat-preview", "detach did not finish in time", error)
        }
    }

    override fun refresh() {
        try {
            preview.refresh()
        } catch (error: Exception) {
            failure = error.message ?: "refresh failed"
            Log.e("concat-preview", "refresh failed", error)
            throw error
        }
    }

    override fun play() = transport("play") { preview.play() }
    override fun pause() = transport("pause") { preview.pause() }
    override fun seek(seconds: Double) = transport("seek") { preview.seek(seconds) }

    /** Transport never crashes the editor; its failure is logged and in [lastError]. */
    private fun transport(what: String, work: () -> Unit) {
        try {
            work()
        } catch (error: Exception) {
            failure = error.message ?: "$what failed"
            Log.e("concat-preview", "$what failed", error)
        }
    }

    override fun position(): Double = preview.position()
    override fun duration(): Double = preview.duration()
    override fun isPlaying(): Boolean = preview.isPlaying()
    override fun slower(): Boolean = preview.stats().fallbacks > 0uL
    override fun lastError(): String? = failure ?: preview.stats().lastError.ifBlank { null }
    override fun release() {
        detachSurface()
        preview.close()
    }
}

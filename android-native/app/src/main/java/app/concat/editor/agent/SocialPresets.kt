// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.concat.editor.export.ExportChoice
import app.concat.editor.export.ExportQuality
import app.concat.editor.export.ExportState

/**
 * Social destinations as export guidance plus the Android share sheet.
 * Nothing here publishes: the user finishes the post in the network's own
 * app, which works for personal accounts and needs no API review. Direct
 * publishing through the official APIs is a later phase.
 *
 * A preset names the frame the project should have and the export size;
 * the editor's export keeps the project's aspect, so the frame is set when
 * the project is made or in its settings.
 */
/**
 * Where a network's own interface covers the frame, as fractions of the
 * frame (top and bottom of the height, right of the width). Approximate
 * guides for the editor preview only: they never crop or change the export.
 */
data class SafeInsets(val top: Float = 0f, val bottom: Float = 0f, val right: Float = 0f)

data class SocialPreset(
    val id: String,
    val label: String,
    val width: Int,
    val height: Int,
    val shortSide: Int,
    val fps: Int,
    val safeArea: String,
    val insets: SafeInsets = SafeInsets(),
) {
    fun choice(): ExportChoice = ExportChoice(shortSide, fps, ExportQuality.Recommended)
}

object SocialPresets {
    val all = listOf(
        SocialPreset("reels", "Instagram Reels / Stories", 1080, 1920, 1080, 30, "Evite texto nos 250px de baixo e 120px do topo.", SafeInsets(top = 120f / 1920, bottom = 250f / 1920)),
        SocialPreset("tiktok", "TikTok", 1080, 1920, 1080, 30, "Evite texto nos 320px de baixo e na coluna da direita.", SafeInsets(bottom = 320f / 1920, right = 120f / 1080)),
        SocialPreset("facebook-reels", "Facebook Reels", 1080, 1920, 1080, 30, "Evite texto nos 250px de baixo.", SafeInsets(bottom = 250f / 1920)),
        SocialPreset("feed-45", "Instagram feed 4:5", 1080, 1350, 1080, 30, "Legenda aparece abaixo do vídeo."),
        SocialPreset("feed-11", "Feed quadrado 1:1", 1080, 1080, 1080, 30, "Legenda aparece abaixo do vídeo."),
        SocialPreset("facebook-169", "Facebook vídeo 16:9", 1920, 1080, 1080, 30, "Título e descrição vão na postagem."),
    )

    /** The share sheet for a finished export, with [caption] as its text. */
    fun shareIntent(context: Context, done: ExportState.Done, caption: String): Intent {
        val uri = done.published
            ?: FileProvider.getUriForFile(context, "${context.packageName}.files", done.file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Compartilhar vídeo")
    }
}

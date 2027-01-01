// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui

import android.content.Context

/**
 * What the interface itself remembers per project, in preferences:
 * the format it was born with (Reels or TikTok, same size), the Redes
 * preset and caption draft, the Assets query, the chat draft. The
 * document stays the engine's; these are the screen's own state, and
 * they survive the panel, the editor and the process closing.
 */
class ProjectUiState(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun formatId(projectPath: String): String? = get(projectPath, FORMAT)
    fun setFormatId(projectPath: String, formatId: String) = put(projectPath, FORMAT, formatId)

    fun socialPresetId(projectPath: String): String? = get(projectPath, PRESET)
    fun setSocialPresetId(projectPath: String, presetId: String) = put(projectPath, PRESET, presetId)

    fun captionDraft(projectPath: String): String = get(projectPath, CAPTION) ?: ""
    fun setCaptionDraft(projectPath: String, draft: String) = put(projectPath, CAPTION, draft)

    fun assetsQuery(projectPath: String): String = get(projectPath, ASSETS_QUERY) ?: ""
    fun setAssetsQuery(projectPath: String, query: String) = put(projectPath, ASSETS_QUERY, query)

    fun assetsKind(projectPath: String): String? = get(projectPath, ASSETS_KIND)
    fun setAssetsKind(projectPath: String, kind: String) = put(projectPath, ASSETS_KIND, kind)

    fun chatDraft(projectPath: String): String = get(projectPath, CHAT_DRAFT) ?: ""
    fun setChatDraft(projectPath: String, draft: String) = put(projectPath, CHAT_DRAFT, draft)

    /** The project-memory (soul) draft, per project like the memory itself. */
    fun soulDraft(projectPath: String): String = get(projectPath, SOUL_DRAFT) ?: ""
    fun setSoulDraft(projectPath: String, draft: String) = put(projectPath, SOUL_DRAFT, draft)

    /** Which project the one export belongs to; null when none was started here. */
    var exportOwnerPath: String?
        get() = prefs.getString(EXPORT_OWNER, null)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(EXPORT_OWNER) else putString(EXPORT_OWNER, value)
            }.apply()
        }

    private fun get(projectPath: String, field: String): String? =
        prefs.getString(projectDraftKey(projectPath, field), null)

    private fun put(projectPath: String, field: String, value: String) {
        prefs.edit().putString(projectDraftKey(projectPath, field), value).apply()
    }

    private companion object {
        const val PREFS = "jambocut-ui"
        const val FORMAT = "format"
        const val PRESET = "socialPreset"
        const val CAPTION = "captionDraft"
        const val ASSETS_QUERY = "assetsQuery"
        const val ASSETS_KIND = "assetsKind"
        const val CHAT_DRAFT = "chatDraft"
        const val SOUL_DRAFT = "soulDraft"
        const val EXPORT_OWNER = "exportOwner"
    }
}

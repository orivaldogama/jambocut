// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

/**
 * The frame a project is born with, chosen at creation: the social
 * presets the prototype approved. The format belongs to the project;
 * export inside the project shows and changes only its own. Labels
 * and safe-area notes reuse the social preset strings by id.
 */
data class ProjectFormat(
    val id: String,
    val width: Int,
    val height: Int,
    val fps: Int = 30,
) {
    val aspectLabel: String get() = when {
        width * 16 == height * 9 -> "9:16"
        width * 5 == height * 4 -> "4:5"
        width == height -> "1:1"
        width * 9 == height * 16 -> "16:9"
        else -> "$width×$height"
    }
}

object ProjectFormats {
    val all = listOf(
        ProjectFormat("reels", 1080, 1920),
        ProjectFormat("tiktok", 1080, 1920),
        ProjectFormat("feed-45", 1080, 1350),
        ProjectFormat("feed-11", 1080, 1080),
        ProjectFormat("youtube", 1920, 1080),
    )

    fun bySize(width: Int, height: Int): ProjectFormat? =
        all.firstOrNull { it.width == width && it.height == height }
}

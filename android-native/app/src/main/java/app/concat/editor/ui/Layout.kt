// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui

/**
 * Responsive arrangement, decided by window width alone so the same
 * screens serve phone, tablet and desktop-width windows: compact is
 * a phone, medium a tablet upright, expanded a tablet on its side,
 * ChromeOS or a wide window. Pure functions, unit-tested; screens
 * read them through BoxWithConstraints and only rearrange.
 */
enum class WindowClass { Compact, Medium, Expanded }

fun windowClass(widthDp: Int): WindowClass = when {
    widthDp < 600 -> WindowClass.Compact
    widthDp <= 840 -> WindowClass.Medium
    else -> WindowClass.Expanded
}

/** Project cards across: two on a phone, more as the window widens. */
fun projectColumns(widthDp: Int): Int = when {
    widthDp < 600 -> 2
    widthDp <= 840 -> 3
    widthDp <= 1200 -> 4
    else -> 6
}

/** Settings: categories beside their detail only when there is room. */
fun settingsTwoPane(window: WindowClass): Boolean = window == WindowClass.Expanded

/** The agent chat: a floating modal on a phone, a docked side panel beyond. */
enum class ChatArrangement { FloatingModal, SidePanel }

fun chatArrangement(window: WindowClass): ChatArrangement =
    if (window == WindowClass.Compact) ChatArrangement.FloatingModal
    else ChatArrangement.SidePanel

/** Reading width cap; phone content already fits, so no cap there. */
fun contentMaxWidthDp(window: WindowClass): Int = when (window) {
    WindowClass.Compact -> Int.MAX_VALUE
    WindowClass.Medium -> 840
    WindowClass.Expanded -> 1200
}

/** Sheets and dialogs never stretch across a wide window. */
fun dialogMaxWidthDp(window: WindowClass): Int = when (window) {
    WindowClass.Compact -> Int.MAX_VALUE
    WindowClass.Medium -> 560
    WindowClass.Expanded -> 560
}

/** New-project formats and model lists: one column, then two. */
fun formatGridColumns(window: WindowClass): Int =
    if (window == WindowClass.Compact) 1 else 2

/** Appearance choice, persisted; System follows the device. */
enum class ThemeMode(val id: String) {
    System("system"), Light("light"), Dark("dark");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        System -> systemDark
        Light -> false
        Dark -> true
    }

    companion object {
        fun byId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: System
    }
}

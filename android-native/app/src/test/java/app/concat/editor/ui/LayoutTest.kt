// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama
package app.concat.editor.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutTest {
    @Test fun breakpoints() {
        assertEquals(WindowClass.Compact, windowClass(360))
        assertEquals(WindowClass.Compact, windowClass(599))
        assertEquals(WindowClass.Medium, windowClass(600))
        assertEquals(WindowClass.Medium, windowClass(840))
        assertEquals(WindowClass.Expanded, windowClass(841))
        assertEquals(WindowClass.Expanded, windowClass(1280))
    }
    @Test fun projectColumnsGrowWithWidth() {
        assertEquals(2, projectColumns(360))
        assertEquals(3, projectColumns(700))
        assertEquals(4, projectColumns(900))
        assertTrue(projectColumns(1600) >= 5)
    }
    @Test fun settingsTwoPaneOnlyExpanded() {
        assertFalse(settingsTwoPane(WindowClass.Compact))
        assertFalse(settingsTwoPane(WindowClass.Medium))
        assertTrue(settingsTwoPane(WindowClass.Expanded))
    }
    @Test fun chatModalOnPhoneSidePanelOnLarge() {
        assertEquals(ChatArrangement.FloatingModal, chatArrangement(WindowClass.Compact))
        assertEquals(ChatArrangement.SidePanel, chatArrangement(WindowClass.Medium))
        assertEquals(ChatArrangement.SidePanel, chatArrangement(WindowClass.Expanded))
    }
    @Test fun widthsAreCappedOnLargeScreens() {
        assertTrue(contentMaxWidthDp(WindowClass.Expanded) in 900..1400)
        assertTrue(dialogMaxWidthDp(WindowClass.Expanded) in 420..640)
        assertEquals(Int.MAX_VALUE, contentMaxWidthDp(WindowClass.Compact))
    }
    @Test fun formatGridTwoColumnsWhenRoom() {
        assertEquals(1, formatGridColumns(WindowClass.Compact))
        assertEquals(2, formatGridColumns(WindowClass.Medium))
        assertEquals(2, formatGridColumns(WindowClass.Expanded))
    }
    @Test fun themeModeResolves() {
        assertTrue(ThemeMode.Dark.isDark(systemDark = false))
        assertFalse(ThemeMode.Light.isDark(systemDark = true))
        assertTrue(ThemeMode.System.isDark(systemDark = true))
        assertFalse(ThemeMode.System.isDark(systemDark = false))
        assertEquals(ThemeMode.System, ThemeMode.byId(null))
        assertEquals(ThemeMode.Dark, ThemeMode.byId("dark"))
        assertEquals(ThemeMode.Light, ThemeMode.byId("light"))
        assertEquals(ThemeMode.System, ThemeMode.byId("bogus"))
    }
}

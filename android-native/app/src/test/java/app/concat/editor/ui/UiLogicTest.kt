// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama
package app.concat.editor.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLogicTest {
    @Test fun generationInvalidatesStaleCallbacks() {
        val generation = Generation()
        val turn = generation.current
        assertTrue(generation.isCurrent(turn))
        generation.invalidate()
        assertFalse(generation.isCurrent(turn))
        assertTrue(generation.isCurrent(generation.current))
    }

    @Test fun watchdogExpiresOnlyAfterInactivity() {
        val watchdog = InactivityWatchdog(timeoutMs = 1_000)
        assertFalse(watchdog.expired(10_000))
        watchdog.touch(5_000)
        assertFalse(watchdog.expired(5_999))
        assertTrue(watchdog.expired(6_000))
        watchdog.touch(6_500)
        assertFalse(watchdog.expired(7_499))
        watchdog.reset()
        assertFalse(watchdog.expired(99_000))
    }

    @Test fun cancelBeforeJobKnownIsNotLost() {
        val pending = PendingCancel()
        assertFalse(pending.request(jobKnown = false))
        assertTrue(pending.onJobKnown())
        assertFalse(pending.onJobKnown())
        pending.reset()
        assertTrue(pending.request(jobKnown = true))
        assertFalse(pending.onJobKnown())
    }

    @Test fun templateWithNoSlotsNeedsNoFiles() {
        assertTrue(templatePickAccepted(slots = 0, picked = 0))
        assertTrue(templatePickAccepted(slots = 2, picked = 2))
        assertFalse(templatePickAccepted(slots = 2, picked = 1))
        assertFalse(templatePickAccepted(slots = 0, picked = 1))
    }

    @Test fun exportBelongsOnlyToItsProject() {
        assertTrue(exportBelongsTo("/projects/a", "/projects/a"))
        assertFalse(exportBelongsTo("/projects/a", "/projects/b"))
        assertFalse(exportBelongsTo(null, "/projects/a"))
    }

    @Test fun savedFormatWinsOverSameSizeGuess() {
        val ids = setOf("reels", "tiktok", "feed-45")
        assertEquals("tiktok", resolveSavedFormat("tiktok", ids, bySizeId = "reels"))
        assertEquals("reels", resolveSavedFormat(null, ids, bySizeId = "reels"))
        assertEquals("reels", resolveSavedFormat("gone", ids, bySizeId = "reels"))
        assertNull(resolveSavedFormat(null, ids, bySizeId = null))
    }

    @Test fun sliderSyncsWithDocumentWhenNotDragging() {
        assertEquals(0.5f, syncedSliderValue(document = 0.5f, local = 0.9f, dragging = false))
        assertEquals(0.9f, syncedSliderValue(document = 0.5f, local = 0.9f, dragging = true))
    }

    @Test fun invisibleTimelineButtonsDoNotIntercept() {
        assertFalse(cutButtonVisible(selectedId = "a", firstId = "a", secondId = "b"))
        assertFalse(cutButtonVisible(selectedId = "b", firstId = "a", secondId = "b"))
        assertTrue(cutButtonVisible(selectedId = null, firstId = "a", secondId = "b"))
        assertTrue(cutButtonVisible(selectedId = "c", firstId = "a", secondId = "b"))
        assertFalse(plusButtonVisible(plusLeft = 400f, canvasWidth = 400f))
        assertTrue(plusButtonVisible(plusLeft = 399f, canvasWidth = 400f))
        assertFalse(coverButtonVisible(coverRight = 0f))
        assertTrue(coverButtonVisible(coverRight = 1f))
    }

    @Test fun errorAlwaysCarriesACause() {
        assertEquals("disk full", errorCause(RuntimeException("disk full"), "Failed"))
        assertEquals("Failed (RuntimeException)", errorCause(RuntimeException(), "Failed"))
        assertEquals("Failed (RuntimeException)", errorCause(RuntimeException("  "), "Failed"))
        assertEquals("Failed", errorCause(null, "Failed"))
    }

    @Test fun draftKeysArePerProjectAndField() {
        assertEquals(projectDraftKey("/p/a", "caption"), projectDraftKey("/p/a", "caption"))
        assertNotEquals(projectDraftKey("/p/a", "caption"), projectDraftKey("/p/b", "caption"))
        assertNotEquals(projectDraftKey("/p/a", "caption"), projectDraftKey("/p/a", "assetsQuery"))
    }

    @Test fun busyStaysUntilLastEditLands() {
        val busy = BusyCounter()
        assertFalse(busy.busy)
        busy.begin()
        busy.begin()
        assertTrue(busy.busy)
        busy.end()
        assertTrue(busy.busy)
        busy.end()
        assertFalse(busy.busy)
        busy.end()
        assertFalse(busy.busy)
    }
}

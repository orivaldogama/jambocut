// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.ui

import java.security.MessageDigest

/**
 * The small decisions the screens share, kept pure so they can be
 * tested without a device: which callbacks are still alive, when a
 * silent job is given up on, whose export is on screen, and the like.
 */

/** A turn/search counter: clearing bumps it, and stale callbacks check it. */
class Generation {
    var current: Int = 0
        private set

    fun invalidate() {
        current++
    }

    fun isCurrent(generation: Int): Boolean = generation == current
}

/**
 * A job that says nothing for [timeoutMs] is treated as lost: progress
 * touches it, and the owner cancels the job and shows the cause rather
 * than spinning forever.
 */
class InactivityWatchdog(private val timeoutMs: Long) {
    private var lastActivityMs: Long? = null

    fun touch(nowMs: Long) {
        lastActivityMs = nowMs
    }

    fun expired(nowMs: Long): Boolean {
        val last = lastActivityMs ?: return false
        return nowMs - last >= timeoutMs
    }

    fun reset() {
        lastActivityMs = null
    }
}

/**
 * A cancel pressed before the job's name came back is remembered, so
 * the job is cancelled the moment it is known instead of the press
 * being dropped.
 */
class PendingCancel {
    private var requested = false

    /** True when the caller can cancel right now; false when it must wait for [onJobKnown]. */
    fun request(jobKnown: Boolean): Boolean {
        if (jobKnown) return true
        requested = true
        return false
    }

    /** True once, when a cancel was waiting for the job to be known. */
    fun onJobKnown(): Boolean {
        val waiting = requested
        requested = false
        return waiting
    }

    fun reset() {
        requested = false
    }
}

/** A template is used with exactly one file per slot; no slots, no files. */
fun templatePickAccepted(slots: Int, picked: Int): Boolean = slots == picked

/** The one running export belongs to the project that started it, no other. */
fun exportBelongsTo(ownerPath: String?, projectPath: String): Boolean =
    ownerPath != null && ownerPath == projectPath

/**
 * The format a project was born with, when it was saved: Reels and
 * TikTok share a size, so the size alone cannot tell them apart.
 */
fun resolveSavedFormat(savedId: String?, availableIds: Set<String>, bySizeId: String?): String? =
    savedId?.takeIf { it in availableIds } ?: bySizeId

/** A slider shows the document's value, except under the finger dragging it. */
fun syncedSliderValue(document: Float, local: Float, dragging: Boolean): Float =
    if (dragging) local else document

/** The cut button is not drawn while either neighbour is selected, so it must not take taps then. */
fun cutButtonVisible(selectedId: String?, firstId: String, secondId: String): Boolean =
    selectedId != firstId && selectedId != secondId

/** The "+" after the last clip is drawn only while some of it is on screen. */
fun plusButtonVisible(plusLeft: Float, canvasWidth: Float): Boolean = plusLeft < canvasWidth

/** The cover square is drawn only while some of it is on screen. */
fun coverButtonVisible(coverRight: Float): Boolean = coverRight > 0f

/** An error for the screen: its message, or at least what kind of failure it was. */
fun errorCause(error: Throwable?, fallback: String): String {
    val message = error?.message?.takeIf { it.isNotBlank() }
    if (message != null) return message
    val kind = error?.javaClass?.simpleName?.takeIf { it.isNotBlank() } ?: return fallback
    return "$fallback ($kind)"
}

/** Where a project's draft/choice lives in preferences: one key per project and field. */
fun projectDraftKey(projectPath: String, field: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(projectPath.toByteArray(Charsets.UTF_8))
    val hex = digest.take(8).joinToString("") { "%02x".format(it) }
    return "$field:$hex"
}

/** Busy while any edit is still landing, not just the first of a queue. */
class BusyCounter {
    private var pending = 0
    val busy: Boolean get() = pending > 0

    fun begin() {
        pending++
    }

    fun end() {
        if (pending > 0) pending--
    }
}

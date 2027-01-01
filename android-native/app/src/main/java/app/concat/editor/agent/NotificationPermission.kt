// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat

/**
 * POST_NOTIFICATIONS for the agent's foreground service: without it the
 * pairing prompt and the "agent is running" notification never show on
 * Android 13+, and a pairing request waits unseen until it expires.
 * The permission is in the manifest; this is the asking, wired where
 * the user turns the agent on:
 *
 * ```
 * val askNotifications = rememberNotificationPermissionRequester { granted ->
 *     if (granted) setRunning(true) else setRunning(true) // still runs; say why no prompt will show
 * }
 * // in the toggle's on:
 * if (needsNotificationPermission(context)) askNotifications() else setRunning(true)
 * ```
 */

/** Whether turning the agent on should ask for notifications first. */
fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED

/** A launcher that asks, and reports the answer; call it from the agent toggle. */
@Composable
fun rememberNotificationPermissionRequester(onResult: (Boolean) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
        onResult,
    )
    return remember(launcher) { { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) } }
}

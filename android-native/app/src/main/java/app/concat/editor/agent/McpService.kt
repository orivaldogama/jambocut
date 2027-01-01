// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Orivaldo de Holanda Gama

package app.concat.editor.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.concat.editor.MainActivity
import app.concat.editor.R
import app.concat.editor.concat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Keeps the MCP server reachable while the app is in the background, with
 * a visible notification and a stop action. Started and stopped only from
 * Settings (opt-in); the server itself lives in [McpServer].
 */
class McpService : Service() {
    private var watching: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                concat.mcp.stop()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAIR_ALLOW, ACTION_PAIR_DENY -> {
                // A pairing decision, by request id. An orphan
                // notification (server stopped, request already gone)
                // decides nothing and must never relight the server:
                // only a running service stays foreground here.
                concat.mcp.decidePair(
                    intent.getStringExtra(EXTRA_PAIR_ID),
                    intent.action == ACTION_PAIR_ALLOW,
                )
                if (!concat.mcp.running) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_NOT_STICKY
            }
        }
        channel()
        val notification = notification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        concat.mcp.start()
        watchPairing()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watching?.cancel()
        watching = null
        getSystemService(NotificationManager::class.java).cancel(PAIR_NOTIFICATION_ID)
        concat.mcp.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, McpService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(getString(R.string.phoneAgent_notificationTitle))
            .setContentText(getString(R.string.phoneAgent_notificationText))
            .setContentIntent(open)
            .addAction(0, getString(R.string.phoneAgent_turnOff), stop)
            .setOngoing(true)
            .build()
    }

    /** A pairing request becomes a heads-up notification: Permitir/Negar. */
    private fun watchPairing() {
        if (watching != null) return
        watching = CoroutineScope(Dispatchers.Main).launch {
            concat.mcp.pendingPair.collect { pending ->
                val manager = getSystemService(NotificationManager::class.java)
                if (pending == null) {
                    manager.cancel(PAIR_NOTIFICATION_ID)
                } else {
                    pairChannel()
                    fun action(code: Int, name: String): PendingIntent =
                        PendingIntent.getService(
                            this@McpService,
                            code,
                            Intent(this@McpService, McpService::class.java)
                                .setAction(name)
                                .putExtra(EXTRA_PAIR_ID, pending.id),
                            // The id must reach the intent even when a
                            // previous request used the same code.
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                    val open = PendingIntent.getActivity(
                        this@McpService,
                        2,
                        Intent(this@McpService, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                    manager.notify(
                        PAIR_NOTIFICATION_ID,
                        NotificationCompat.Builder(this@McpService, PAIR_CHANNEL)
                            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                            .setContentTitle(getString(R.string.phoneAgent_pairQuestion, pending.client))
                            .setContentText(getString(R.string.phoneAgent_pairNotificationNote))
                            .setContentIntent(open)
                            .setPriority(NotificationCompat.PRIORITY_HIGH)
                            .setAutoCancel(true)
                            .addAction(0, getString(R.string.phoneAgent_allow), action(3, ACTION_PAIR_ALLOW))
                            .addAction(0, getString(R.string.phoneAgent_deny), action(4, ACTION_PAIR_DENY))
                            .build(),
                    )
                }
            }
        }
    }

    private fun pairChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(PAIR_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    PAIR_CHANNEL,
                    getString(R.string.phoneAgent_pairChannel),
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
    }

    private fun channel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    getString(R.string.phoneAgent_remoteControl),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
    }

    companion object {
        const val ACTION_STOP = "app.jambocut.agent.STOP_MCP"
        const val ACTION_PAIR_ALLOW = "app.jambocut.agent.PAIR_ALLOW"
        const val ACTION_PAIR_DENY = "app.jambocut.agent.PAIR_DENY"
        const val EXTRA_PAIR_ID = "app.jambocut.agent.PAIR_ID"
        private const val CHANNEL = "jambocut-mcp"
        private const val PAIR_CHANNEL = "jambocut-pair"
        private const val NOTIFICATION_ID = 8765
        private const val PAIR_NOTIFICATION_ID = 8766
    }
}

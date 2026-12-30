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
import app.concat.editor.concat

/**
 * Keeps the MCP server reachable while the app is in the background, with
 * a visible notification and a stop action. Started and stopped only from
 * Settings (opt-in); the server itself lives in [McpServer].
 */
class McpService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            concat.mcp.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        channel()
        val notification = notification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        concat.mcp.start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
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
            .setContentTitle("JamboCut: controle remoto ligado")
            .setContentText("Um agente com o token pode editar seus projetos.")
            .setContentIntent(open)
            .addAction(0, "Desligar", stop)
            .setOngoing(true)
            .build()
    }

    private fun channel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Controle remoto (MCP)", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    companion object {
        const val ACTION_STOP = "app.jambocut.agent.STOP_MCP"
        private const val CHANNEL = "jambocut-mcp"
        private const val NOTIFICATION_ID = 8765
    }
}

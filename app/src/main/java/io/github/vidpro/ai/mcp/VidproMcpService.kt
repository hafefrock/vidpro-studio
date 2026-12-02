package io.github.vidpro.ai.mcp

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the local Kotlin HTTP/MCP Server alive in the background when the user
 * switches to Termux, Claude, or another external AI client on the phone or PC.
 */
class VidproMcpService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            VidproMcpServerRuntime.stopDirect(applicationContext)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val res = VidproMcpServerRuntime.startDirect(applicationContext)
        val port = res.getOrElse { McpConfigStore.getPort(applicationContext) }
        val notification = buildNotification(applicationContext, port)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        VidproMcpServerRuntime.stopDirect(applicationContext)
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 8765
        private const val CHANNEL_ID = "vidpro_mcp_server"
        private const val ACTION_STOP = "io.github.vidpro.ai.mcp.STOP"

        fun start(context: Context): Result<Int> {
            val appCtx = context.applicationContext
            val res = VidproMcpServerRuntime.startDirect(appCtx)
            if (res.isSuccess) {
                runCatching {
                    ContextCompat.startForegroundService(appCtx, Intent(appCtx, VidproMcpService::class.java))
                }
            }
            return res
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            VidproMcpServerRuntime.stopDirect(appCtx)
            runCatching { appCtx.stopService(Intent(appCtx, VidproMcpService::class.java)) }
        }

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "MCP Server Lokal",
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        }

        private fun buildNotification(context: Context, port: Int) = run {
            ensureChannel(context)
            val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            val openPending = launchIntent?.let {
                PendingIntent.getActivity(
                    context,
                    1,
                    it,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            val stopIntent = Intent(context, VidproMcpService::class.java).apply { action = ACTION_STOP }
            val stopPending = PendingIntent.getService(
                context,
                2,
                stopIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Vidpro MCP Server Aktif")
                .setContentText("Mendengarkan AI luar di port $port")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPending)
                .addAction(0, "Matikan", stopPending)
                .build()
        }
    }
}

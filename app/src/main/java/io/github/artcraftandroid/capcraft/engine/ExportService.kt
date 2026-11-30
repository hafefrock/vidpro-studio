package io.github.artcraftandroid.capcraft.engine

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

class ExportService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = running(this, 0f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ID, notification)
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 41
        private const val DONE_ID = 42
        private const val CHANNEL = "export"

        @Volatile private var shown = -1

        private fun channel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Exports", NotificationManager.IMPORTANCE_LOW))
            }
        }

        private fun opening(context: Context): PendingIntent? {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
            launch.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        private fun running(context: Context, fraction: Float) = NotificationCompat.Builder(context, CHANNEL.also { channel(context) })
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Exporting video")
            .setContentText("${(fraction * 100).toInt()}%")
            .setProgress(100, (fraction * 100).toInt(), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(opening(context))
            .build()

        private fun canNotify(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context) {
            shown = -1
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ExportService::class.java)) }
        }

        fun progress(context: Context, fraction: Float) {
            val percent = (fraction * 100).toInt()
            if (percent < shown + 2 && percent < 100) return
            shown = percent
            if (!canNotify(context)) return
            try {
                NotificationManagerCompat.from(context).notify(ID, running(context, fraction))
            } catch (_: SecurityException) {
            }
        }

        fun finish(context: Context, message: String?) {
            runCatching { context.stopService(Intent(context, ExportService::class.java)) }
            if (message == null || !canNotify(context)) return
            try {
                channel(context)
                val done = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                    .setContentTitle(message)
                    .setAutoCancel(true)
                    .setContentIntent(opening(context))
                    .build()
                NotificationManagerCompat.from(context).notify(DONE_ID, done)
            } catch (_: SecurityException) {
            }
        }
    }
}

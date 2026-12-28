package com.dl.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

class DownloadService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannels(this)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dl:download_wakelock").apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                onCancelActive?.invoke()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Downloading..."
                val stage = intent.getStringExtra(EXTRA_STAGE) ?: ""
                val speed = intent.getStringExtra(EXTRA_SPEED) ?: ""
                val progress = intent.getIntExtra(EXTRA_PROGRESS, -1)
                val queuedCount = intent.getIntExtra(EXTRA_QUEUED, 0)

                try {
                    wakeLock?.acquire(60 * 60 * 1000L)
                } catch (_: Exception) {}

                val notification = buildProgressNotification(title, stage, speed, progress, queuedCount)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIF_PROGRESS_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIF_PROGRESS_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildProgressNotification(
        title: String,
        stage: String,
        speed: String,
        progress: Int,
        queuedCount: Int
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val indeterminate = progress < 0
        val pctText = if (!indeterminate) "$progress%" else ""
        val queueText = if (queuedCount > 0) "+$queuedCount queued" else ""
        val subLine = listOf(stage, pctText, speed, queueText)
            .filter { it.isNotBlank() }
            .joinToString(" · ")

        return NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subLine.ifBlank { "Downloading..." })
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .setProgress(100, if (indeterminate) 0 else progress.coerceIn(0, 100), indeterminate)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelPending
            )
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_PROGRESS = "dl_progress"
        private const val CHANNEL_DONE = "dl_done"
        private const val NOTIF_PROGRESS_ID = 1001
        private const val NOTIF_DONE_ID = 1002

        private const val ACTION_UPDATE = "com.dl.app.ACTION_UPDATE"
        private const val ACTION_CANCEL = "com.dl.app.ACTION_CANCEL"

        private const val EXTRA_TITLE = "title"
        private const val EXTRA_STAGE = "stage"
        private const val EXTRA_SPEED = "speed"
        private const val EXTRA_PROGRESS = "progress"
        private const val EXTRA_QUEUED = "queued"

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var onCancelActive: (() -> Unit)? = null

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val progressCh = NotificationChannel(
                CHANNEL_PROGRESS,
                "Active Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Live progress while downloading in background"
                setShowBadge(false)
            }

            val doneCh = NotificationChannel(
                CHANNEL_DONE,
                "Download Alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Completed and failed download alerts"
            }

            nm.createNotificationChannel(progressCh)
            nm.createNotificationChannel(doneCh)
        }

        fun update(
            context: Context,
            title: String,
            stage: String,
            speed: String,
            progress: Int,
            queuedCount: Int
        ) {
            val intent = Intent(context.applicationContext, DownloadService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_STAGE, stage)
                putExtra(EXTRA_SPEED, speed)
                putExtra(EXTRA_PROGRESS, progress)
                putExtra(EXTRA_QUEUED, queuedCount)
            }
            try {
                ContextCompat.startForegroundService(context.applicationContext, intent)
            } catch (_: Exception) {}
        }

        fun stop(context: Context) {
            if (!isRunning) return
            try {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, DownloadService::class.java)
                )
            } catch (_: Exception) {}
        }

        fun showDoneNotification(
            context: Context,
            title: String,
            message: String,
            isError: Boolean
        ) {
            ensureChannels(context)
            val openIntent = Intent(context.applicationContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPending = PendingIntent.getActivity(
                context.applicationContext,
                2,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val icon = if (isError) {
                android.R.drawable.stat_notify_error
            } else {
                android.R.drawable.stat_sys_download_done
            }

            val notif = NotificationCompat.Builder(context.applicationContext, CHANNEL_DONE)
                .setSmallIcon(icon)
                .setContentTitle(title)
                .setContentText(message)
                .setAutoCancel(true)
                .setContentIntent(openPending)
                .build()

            try {
                NotificationManagerCompat.from(context.applicationContext).notify(NOTIF_DONE_ID, notif)
            } catch (_: SecurityException) {
                // Notification permission denied by user — ignore gracefully
            }
        }
    }
}

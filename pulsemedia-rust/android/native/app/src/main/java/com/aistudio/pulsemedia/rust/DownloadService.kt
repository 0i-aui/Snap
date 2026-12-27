package com.aistudio.pulsemedia.rust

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
import androidx.core.app.ServiceCompat

/**
 * Android 14+ compliant `dataSync` foreground service displaying live Rust DownloadEngine
 * progress and routing Pause / Resume / Cancel notification actions back into Rust via JNI.
 */
class DownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                val id = intent.getStringExtra(EXTRA_DOWNLOAD_ID).orEmpty()
                if (id.isNotEmpty()) PulseBridge.onDownloadAction("pause", id)
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                val id = intent.getStringExtra(EXTRA_DOWNLOAD_ID).orEmpty()
                if (id.isNotEmpty()) PulseBridge.onDownloadAction("resume", id)
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_DOWNLOAD_ID).orEmpty()
                if (id.isNotEmpty()) PulseBridge.onDownloadAction("cancel", id)
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val id = intent.getStringExtra(EXTRA_DOWNLOAD_ID).orEmpty()
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Downloading media" }
                val progress = intent.getIntExtra(EXTRA_PROGRESS_PCT, 0).coerceIn(0, 100)
                val activeCount = intent.getIntExtra(EXTRA_ACTIVE_COUNT, 1)
                val isPaused = intent.getBooleanExtra(EXTRA_IS_PAUSED, false)

                val notification = buildNotification(id, title, progress, activeCount, isPaused)
                val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgType)
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(
        downloadId: String,
        title: String,
        progressPct: Int,
        activeCount: Int,
        isPaused: Boolean
    ): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, PulseMediaActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleActionIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadService::class.java).apply {
                action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
                putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val subText = if (isPaused) {
            "Paused • $progressPct%"
        } else if (activeCount > 1) {
            "$activeCount active • $progressPct%"
        } else {
            "$progressPct%"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pulse_notification)
            .setContentTitle(title)
            .setContentText(subText)
            .setContentIntent(openAppIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(!isPaused)
            .setProgress(100, progressPct, progressPct == 0 && !isPaused)
            .addAction(
                0,
                getString(if (isPaused) R.string.action_resume else R.string.action_pause),
                toggleActionIntent
            )
            .addAction(0, getString(R.string.action_cancel), cancelIntent)
            .build()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_downloads_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_downloads_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "pulsemedia_downloads"
        const val NOTIFICATION_ID = 2101

        const val ACTION_UPDATE = "com.aistudio.pulsemedia.rust.DOWNLOAD_UPDATE"
        const val ACTION_STOP = "com.aistudio.pulsemedia.rust.DOWNLOAD_STOP"
        const val ACTION_PAUSE = "com.aistudio.pulsemedia.rust.DOWNLOAD_PAUSE"
        const val ACTION_RESUME = "com.aistudio.pulsemedia.rust.DOWNLOAD_RESUME"
        const val ACTION_CANCEL = "com.aistudio.pulsemedia.rust.DOWNLOAD_CANCEL"

        const val EXTRA_DOWNLOAD_ID = "download_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PROGRESS_PCT = "progress_pct"
        const val EXTRA_ACTIVE_COUNT = "active_count"
        const val EXTRA_IS_PAUSED = "is_paused"
    }
}

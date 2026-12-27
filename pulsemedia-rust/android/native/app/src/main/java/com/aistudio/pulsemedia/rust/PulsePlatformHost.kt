package com.aistudio.pulsemedia.rust

import android.Manifest
import android.app.PictureInPictureParams
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.util.Rational
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Rust -> Kotlin JNI host target invoked via `env.call_static_method(...)` on
 * `com/aistudio/pulsemedia/rust/PulsePlatformHost`.
 *
 * All UI/Activity operations are marshaled onto the main Looper thread safely.
 */
object PulsePlatformHost {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContextRef: WeakReference<Context> = WeakReference(null)
    private var activityRef: WeakReference<PulseMediaActivity> = WeakReference(null)

    @Volatile
    private var pendingDownloadPaused: Boolean = false

    fun attachActivity(activity: PulseMediaActivity) {
        appContextRef = WeakReference(activity.applicationContext)
        activityRef = WeakReference(activity)
    }

    fun detachActivity(activity: PulseMediaActivity) {
        if (activityRef.get() === activity) {
            activityRef = WeakReference(null)
        }
    }

    private fun appContext(): Context? = appContextRef.get() ?: activityRef.get()?.applicationContext

    @JvmStatic
    fun isNetworkAvailable(): Boolean {
        val ctx = appContext() ?: return false
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    @JvmStatic
    fun isWifiConnected(): Boolean {
        val ctx = appContext() ?: return false
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    @JvmStatic
    fun readClipboardText(): String? {
        val ctx = appContext() ?: return null
        val result = AtomicReference<String?>(null)
        val latch = CountDownLatch(1)
        val readBlock = Runnable {
            try {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    result.set(clip.getItemAt(0).coerceToText(ctx)?.toString())
                }
            } catch (_: Throwable) {
                result.set(null)
            } finally {
                latch.countDown()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            readBlock.run()
        } else {
            mainHandler.post(readBlock)
            latch.await(500, TimeUnit.MILLISECONDS)
        }
        return result.get()
    }

    @JvmStatic
    fun enterPipMode(): Boolean {
        val activity = activityRef.get() ?: return false
        if (!activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            return false
        }
        val ok = AtomicReference(false)
        val latch = CountDownLatch(1)
        val runBlock = Runnable {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                ok.set(activity.enterPictureInPictureMode(params))
            } catch (_: Throwable) {
                ok.set(false)
            } finally {
                latch.countDown()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runBlock.run()
        } else {
            mainHandler.post(runBlock)
            latch.await(500, TimeUnit.MILLISECONDS)
        }
        return ok.get()
    }

    @JvmStatic
    fun shareFile(path: String, mimeType: String, title: String): Boolean {
        val activity = activityRef.get() ?: return false
        val file = File(path)
        if (!file.exists()) return false
        return try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                file
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType.ifBlank { "application/octet-stream" }
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TITLE, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(
                shareIntent,
                activity.getString(R.string.share_chooser_title)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            mainHandler.post { activity.startActivity(chooser) }
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun launchSafImport(): Boolean {
        val activity = activityRef.get() ?: return false
        mainHandler.post { activity.openSafDocumentPicker() }
        return true
    }

    @JvmStatic
    fun updateDownloadNotification(
        downloadId: String,
        title: String,
        progressPct: Int,
        activeCount: Int,
        isPaused: Boolean
    ) {
        val ctx = appContext() ?: return
        pendingDownloadPaused = isPaused
        if (activeCount <= 0 && !isPaused) {
            clearDownloadNotification()
            return
        }
        val intent = Intent(ctx, DownloadService::class.java).apply {
            action = DownloadService.ACTION_UPDATE
            putExtra(DownloadService.EXTRA_DOWNLOAD_ID, downloadId)
            putExtra(DownloadService.EXTRA_TITLE, title)
            putExtra(DownloadService.EXTRA_PROGRESS_PCT, progressPct.coerceIn(0, 100))
            putExtra(DownloadService.EXTRA_ACTIVE_COUNT, activeCount.coerceAtLeast(0))
            putExtra(DownloadService.EXTRA_IS_PAUSED, isPaused)
        }
        runCatching {
            ContextCompat.startForegroundService(ctx, intent)
        }
    }

    @JvmStatic
    fun clearDownloadNotification() {
        val ctx = appContext() ?: return
        val intent = Intent(ctx, DownloadService::class.java).apply {
            action = DownloadService.ACTION_STOP
        }
        runCatching { ctx.startService(intent) }
    }

    @JvmStatic
    fun startOrUpdatePlayback(
        mediaId: String,
        pathOrUri: String,
        title: String,
        artist: String,
        resumeMs: Long,
        speed: Float,
        isVideo: Boolean
    ): Boolean {
        val ctx = appContext() ?: return false
        val activity = activityRef.get()
        if (isVideo && activity != null) {
            mainHandler.post { activity.showVideoOverlay(true) }
        } else if (activity != null) {
            mainHandler.post { activity.showVideoOverlay(false) }
        }
        val intent = Intent(ctx, AudioPlaybackService::class.java).apply {
            action = AudioPlaybackService.ACTION_LOAD_AND_PLAY
            putExtra(AudioPlaybackService.EXTRA_MEDIA_ID, mediaId)
            putExtra(AudioPlaybackService.EXTRA_PATH_OR_URI, pathOrUri)
            putExtra(AudioPlaybackService.EXTRA_TITLE, title)
            putExtra(AudioPlaybackService.EXTRA_ARTIST, artist)
            putExtra(AudioPlaybackService.EXTRA_RESUME_MS, resumeMs.coerceAtLeast(0L))
            putExtra(AudioPlaybackService.EXTRA_SPEED, if (speed.isFinite()) speed.coerceIn(0.5f, 2.0f) else 1.0f)
            putExtra(AudioPlaybackService.EXTRA_IS_VIDEO, isVideo)
        }
        return runCatching {
            ContextCompat.startForegroundService(ctx, intent)
            true
        }.getOrDefault(false)
    }

    @JvmStatic
    fun controlPlayback(command: String, argValue: Long) {
        val ctx = appContext() ?: return
        if (command == "stop") {
            activityRef.get()?.let { act -> mainHandler.post { act.showVideoOverlay(false) } }
        }
        val intent = Intent(ctx, AudioPlaybackService::class.java).apply {
            action = AudioPlaybackService.ACTION_CONTROL
            putExtra(AudioPlaybackService.EXTRA_COMMAND, command)
            putExtra(AudioPlaybackService.EXTRA_ARG_LONG, argValue)
        }
        runCatching { ctx.startService(intent) }
    }

    @JvmStatic
    fun getAvailableStorageBytes(): Long {
        val target = appContext()?.filesDir ?: Environment.getDataDirectory()
        return runCatching { StatFs(target.absolutePath).availableBytes }.getOrDefault(0L)
    }

    @JvmStatic
    fun getTotalStorageBytes(): Long {
        val target = appContext()?.filesDir ?: Environment.getDataDirectory()
        return runCatching { StatFs(target.absolutePath).totalBytes }.getOrDefault(0L)
    }

    @JvmStatic
    fun extractAudioNative(
        jobId: String,
        inputPath: String,
        outputPath: String,
        format: String,
        bitrateKbps: Int,
        preserveOriginal: Boolean
    ): String {
        return PulseFfmpegBridge.extractAudio(
            jobId = jobId,
            inputPath = inputPath,
            outputPath = outputPath,
            format = format,
            bitrateKbps = bitrateKbps,
            preserveOriginal = preserveOriginal
        )
    }

    @JvmStatic
    fun cancelConversionNative(jobId: String) {
        PulseFfmpegBridge.cancel(jobId)
    }

    @JvmStatic
    fun getAppFilesDir(): String = appContext()?.filesDir?.absolutePath ?: ""

    @JvmStatic
    fun getAppCacheDir(): String = appContext()?.cacheDir?.absolutePath ?: ""

    @JvmStatic
    fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val activity = activityRef.get() ?: return
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        mainHandler.post {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                PulseMediaActivity.REQ_POST_NOTIFICATIONS
            )
        }
    }

    @JvmStatic
    fun setRequestedOrientationMode(mode: String) {
        val activity = activityRef.get() ?: return
        val target = when (mode) {
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        mainHandler.post { activity.requestedOrientation = target }
    }
}

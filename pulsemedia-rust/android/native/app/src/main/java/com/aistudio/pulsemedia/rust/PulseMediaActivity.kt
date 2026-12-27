package com.aistudio.pulsemedia.rust

import android.app.Activity
import android.app.NativeActivity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * Primary Android Activity subclassing `android.app.NativeActivity` to match Slint 1.9's
 * `backend-android-activity-06` (`native-activity`) backend cleanly without conflicting
 * with `android-activity`'s mutually exclusive `game-activity` feature.
 *
 * The Slint UI is rendered natively inside `libpulsemedia_ui.so` via `android_main`.
 * Kotlin provides only Android OS hooks (PiP, video SurfaceView overlay, SAF picker,
 * ACTION_SEND intake, ConnectivityManager callbacks, and foreground service launching).
 */
class PulseMediaActivity : NativeActivity() {

    private var videoOverlay: FrameLayout? = null
    private var videoSurfaceView: SurfaceView? = null
    private var isVideoActive: Boolean = false
    private var connectivityManager: ConnectivityManager? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = pushConnectivityState()
        override fun onLost(network: Network) = pushConnectivityState()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            pushConnectivityState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        PulsePlatformHost.attachActivity(this)
        super.onCreate(savedInstanceState)
        setupVideoSurfaceOverlay()
        registerNetworkMonitor()
        PulseBridge.onLifecycleChanged("create")
        handleShareIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        PulsePlatformHost.attachActivity(this)
        PulseBridge.onLifecycleChanged("start")
        pushConnectivityState()
    }

    override fun onResume() {
        super.onResume()
        PulseBridge.onLifecycleChanged("resume")
    }

    override fun onPause() {
        PulseBridge.onLifecycleChanged("pause")
        super.onPause()
    }

    override fun onStop() {
        PulseBridge.onLifecycleChanged("stop")
        super.onStop()
    }

    override fun onDestroy() {
        unregisterNetworkMonitor()
        AudioPlaybackService.detachVideoSurface()
        PulseBridge.onLifecycleChanged("destroy")
        PulsePlatformHost.detachActivity(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isVideoActive &&
            AudioPlaybackService.isCurrentlyPlaying &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode && isVideoActive) {
            videoOverlay?.visibility = View.VISIBLE
            videoOverlay?.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        } else if (isVideoActive) {
            applyInlineVideoOverlayBounds()
        }
        PulseBridge.onPipModeChanged(isInPictureInPictureMode)
    }

    fun openSafDocumentPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        runCatching { startActivityForResult(intent, REQ_SAF_PICK) }
    }

    @Deprecated("Deprecated in Android API; required on NativeActivity (non-ComponentActivity) for SAF results.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SAF_PICK && resultCode == Activity.RESULT_OK) {
            val uri = data?.data ?: return
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val (name, size) = queryDisplayMeta(uri)
            val mime = contentResolver.getType(uri) ?: "video/mp4"
            PulseBridge.onSafFilePicked(uri.toString(), name, mime, size)
        }
    }

    fun showVideoOverlay(visible: Boolean) {
        isVideoActive = visible
        videoOverlay?.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible && !isInPictureInPictureMode) {
            applyInlineVideoOverlayBounds()
        } else if (!visible) {
            AudioPlaybackService.detachVideoSurface()
        }
    }

    private fun setupVideoSurfaceOverlay() {
        val container = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(0xFF000000.toInt())
        }
        val surface = SurfaceView(this)
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                AudioPlaybackService.attachVideoSurface(holder.surface)
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                AudioPlaybackService.detachVideoSurface()
            }
        })
        container.addView(
            surface,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )
        videoOverlay = container
        videoSurfaceView = surface
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (220 * resources.displayMetrics.density).toInt(),
            Gravity.TOP
        ).apply {
            topMargin = (58 * resources.displayMetrics.density).toInt()
        }
        addContentView(container, lp)
    }

    private fun applyInlineVideoOverlayBounds() {
        val overlay = videoOverlay ?: return
        val heightPx = (220 * resources.displayMetrics.density).toInt()
        val topMarginPx = (58 * resources.displayMetrics.density).toInt()
        overlay.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            heightPx,
            Gravity.TOP
        ).apply {
            topMargin = topMarginPx
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { PulseBridge.onSharedText(it) }
        }
    }

    private fun queryDisplayMeta(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment ?: "media_item"
        var size = 0L
        runCatching {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        }
        return name to size
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm.registerNetworkCallback(req, networkCallback) }
    }

    private fun unregisterNetworkMonitor() {
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
    }

    private fun pushConnectivityState() {
        PulseBridge.onNetworkStateChanged(
            available = PulsePlatformHost.isNetworkAvailable(),
            isWifi = PulsePlatformHost.isWifiConnected()
        )
    }

    companion object {
        const val REQ_SAF_PICK = 4101
        const val REQ_POST_NOTIFICATIONS = 4102
    }
}

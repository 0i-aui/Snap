package com.aistudio.pulsemedia.rust

/**
 * Kotlin -> Rust JNI entry points exported by `crates/android-bridge/src/android_impl.rs`
 * inside `libpulsemedia_ui.so`.
 *
 * Every method is annotated `@JvmStatic` so ART passes `jclass` matching Rust's `JClass` parameter.
 */
object PulseBridge {
    init {
        System.loadLibrary("pulsemedia_ui")
    }

    @JvmStatic
    external fun onSharedText(sharedText: String)

    @JvmStatic
    external fun onSafFilePicked(
        contentUri: String,
        displayName: String,
        mimeType: String,
        sizeBytes: Long
    )

    @JvmStatic
    external fun onDownloadAction(action: String, downloadId: String)

    @JvmStatic
    external fun onPlaybackAction(action: String)

    @JvmStatic
    external fun onPlaybackProgress(positionMs: Long, durationMs: Long, isPlaying: Boolean)

    @JvmStatic
    external fun onPipModeChanged(isInPip: Boolean)

    @JvmStatic
    external fun onLifecycleChanged(state: String)

    @JvmStatic
    external fun onConversionProgress(jobId: String, progress: Float, statusText: String)

    @JvmStatic
    external fun onNetworkStateChanged(available: Boolean, isWifi: Boolean)
}

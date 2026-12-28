package com.snap.downloader.core

/**
 * JNI surface of the Rust core (`rust/snapcore`).
 *
 * Every call is guarded by [available]: if the library is missing from the APK (for example a
 * debug build where the rust script was not run), the app falls back to the Kotlin queue
 * store instead of crashing on a missing symbol.
 */
object NativeCore {

    val available: Boolean = runCatching { System.loadLibrary("snapcore") }.isSuccess

    external fun ping(): String

    external fun version(): String

    external fun init(path: String): Boolean

    external fun loadQueue(): String

    external fun saveQueue(json: String): Boolean

    external fun nextQueuedId(): String

    external fun fileName(title: String, extension: String): String

    fun label(): String = if (available) {
        runCatching { version() }.getOrDefault("snapcore")
    } else {
        "unavailable"
    }
}

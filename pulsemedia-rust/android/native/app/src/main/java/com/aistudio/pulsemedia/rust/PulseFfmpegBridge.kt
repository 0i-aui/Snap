package com.aistudio.pulsemedia.rust

/**
 * JNI wrapper over `libpulsemedia_ffmpeg.so` (built by `src/main/cpp/CMakeLists.txt`).
 * Avoids executing any FFmpeg CLI binary from writable storage (SELinux W^X compliant).
 */
object PulseFfmpegBridge {
    private val nativeLoaded: Boolean = try {
        // Preload transitive FFmpeg shared libraries in dependency order when present
        // (ignored when built in stub mode without prebuilt libav*.so).
        for (lib in listOf("avutil", "swresample", "avcodec", "avformat")) {
            try {
                System.loadLibrary(lib)
            } catch (_: UnsatisfiedLinkError) {
                // Stub build or optional library not packaged.
            }
        }
        System.loadLibrary("pulsemedia_ffmpeg")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    fun isAvailable(): Boolean = nativeLoaded

    fun extractAudio(
        jobId: String,
        inputPath: String,
        outputPath: String,
        format: String,
        bitrateKbps: Int,
        preserveOriginal: Boolean
    ): String {
        if (!nativeLoaded) {
            return "libpulsemedia_ffmpeg.so is not bundled in this build."
        }
        return nativeExtractAudio(jobId, inputPath, outputPath, format, bitrateKbps, preserveOriginal)
    }

    fun cancel(jobId: String) {
        if (!nativeLoaded) return
        nativeCancelConversion(jobId)
    }

    /** Called by C bridge (`pulsemedia_ffmpeg.c`) to report conversion progress into Rust. */
    @JvmStatic
    fun onNativeProgress(jobId: String, progress: Float, statusText: String) {
        PulseBridge.onConversionProgress(jobId, progress, statusText)
    }

    @JvmStatic
    private external fun nativeExtractAudio(
        jobId: String,
        inputPath: String,
        outputPath: String,
        format: String,
        bitrateKbps: Int,
        preserveOriginal: Boolean
    ): String

    @JvmStatic
    private external fun nativeCancelConversion(jobId: String)
}

# Preserve JNI classes and native callbacks invoked from Rust (libpulsemedia_ui.so)
# and C/FFmpeg JNI bridge (libpulsemedia_ffmpeg.so).
-keep class com.aistudio.pulsemedia.rust.PulseBridge { *; }
-keep class com.aistudio.pulsemedia.rust.PulsePlatformHost { *; }
-keep class com.aistudio.pulsemedia.rust.PulseFfmpegBridge { *; }
-keep class com.aistudio.pulsemedia.rust.PulseMediaActivity { *; }
-keep class com.aistudio.pulsemedia.rust.DownloadService { *; }
-keep class com.aistudio.pulsemedia.rust.AudioPlaybackService { *; }

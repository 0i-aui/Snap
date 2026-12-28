# youtubedl-android uses reflection through Jackson to map yt-dlp's JSON.
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**

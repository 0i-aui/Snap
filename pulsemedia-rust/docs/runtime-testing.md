# Physical ARM64 Android Runtime Test Plan

Execute this checklist on a **physical `arm64-v8a` Android device** (recommended: Android 13, 14, or 15 to exercise `POST_NOTIFICATIONS`, foreground service types, and 16 KB alignment).

## Pre-Test Installation & Logcat Setup

```bash
adb devices
adb install -r pulsemedia-rust/android/native/app/build/outputs/apk/debug/app-debug.apk
adb logcat -c
adb logcat -s PulseMediaRust PulseMediaFFmpeg AndroidRuntime DEBUG | tee pulsemedia-runtime.log
```

Record device details:
- Model / SoC: `________`
- Android version / API level: `________`
- Kernel page size (`adb shell getconf PAGE_SIZE`): `________` (`4096` or `16384`)
- APK mode: `[ ] LGPL M4A/AAC   [ ] GPL libmp3lame   [ ] Stub FFmpeg`

---

## 1. Initial Application Launch
- [ ] App icon launches `PulseMediaActivity` without crash or black-screen hang.
- [ ] Logcat shows `PulseMediaRust` initialization without JNI `NoSuchMethodError` / `UnsatisfiedLinkError`.
- [ ] Android 13+ notification permission (`POST_NOTIFICATIONS`) prompt appears on first launch.
- [ ] Verify initial state: trending catalog attempts HTTPS load from Internet Archive; offline launch shows clean error banner instead of crashing.
- [ ] **Check `pulsemedia.db`** is created under app `filesDir`.

## 2. Navigation (All 7 Screens)
- [ ] Tap all 5 bottom navigation tabs: **Home**, **Discover**, **Music**, **Downloads**, **Library**.
- [ ] Open **Settings** and return to the previous tab cleanly.
- [ ] Switch Discover media kind (**Video** / **Audio**) and category filters; verify results refresh.
- [ ] Verify touch targets, scrolling, and soft keyboard behavior (`NativeActivity` IME check: search bar, playlist name input).

## 3. Arabic RTL Localization
- [ ] In **Settings**, toggle language to **Arabic (`ar`)**.
- [ ] Confirm `is_rtl` switches layout labels to Arabic strings immediately.
- [ ] Visually inspect **connected Arabic glyphs** and **bidi reordering** (note: confirm whether system fallback font renders Arabic cleanly before bundling `Cairo`/`Noto Sans Arabic`).
- [ ] Confirm settings persist across force-stop + relaunch.
- [ ] Switch back to English (`en`).

## 4. Dark / Light Themes & Accent Palettes
- [ ] Toggle **Dark** ↔ **Light** theme in **Settings**; check contrast across all 7 screens.
- [ ] Cycle all 4 accent colors (**Coral**, **Teal**, **Amber**, **Violet**).
- [ ] Force-stop and relaunch; verify selected theme and accent persist from SQLite.

## 5. Direct HTTPS Downloads
- [ ] Paste a direct HTTPS `.mp4` or `.m4a` URL (e.g., an authorized public-domain Internet Archive file) and inspect/queue it.
- [ ] Share a text link from Chrome via Android **Share → PulseMedia** (`ACTION_SEND` cold launch and warm `onNewIntent`); confirm banner/input populates.
- [ ] Confirm plain `http://` URLs are **rejected** by URL validation (`usesCleartextTraffic="false"`).
- [ ] Verify download progresses, completes, moves atomically from `cache/dl_parts` to `files/downloads`, and appears in **Library**.

## 6. Download Pause / Resume
- [ ] Start a larger HTTPS download (>= 20 MB) on a server supporting `Accept-Ranges: bytes`.
- [ ] Tap **Pause** in the Downloads tab **and** verify status changes to `Paused` and notification shows **Resume**.
- [ ] Tap **Resume** from the **notification action** (`DownloadService` → `PulseBridge.onDownloadAction`).
- [ ] Verify byte counter continues from the paused offset (no restart from `0`) and final file plays completely without corruption.
- [ ] Test **Cancel** on an active download; verify `.part` file cleanup and notification dismissal.

## 7. Interrupted Download Recovery
- [ ] Start a download and let it reach ~25–50%.
- [ ] Force-stop the app (`adb shell am force-stop com.aistudio.pulsemedia.rust`) **or** toggle Airplane Mode for 15 seconds.
- [ ] Relaunch the app; confirm `recover_interrupted_downloads()` transitions the stale task out of `Downloading` (to `Paused`/`Failed` with partial progress retained).
- [ ] Reconnect network and tap **Resume**; verify download completes cleanly and SHA-256 verification (when available) passes.
- [ ] Toggle **Wi-Fi Only** in Settings while on cellular; verify active/queued downloads respect the live `ConnectivityManager.NetworkCallback` state.

## 8. M4A Extraction (LGPL Default Build)
- [ ] In **Library**, trigger **M4A** audio extraction on a downloaded local `.mp4` video.
- [ ] Confirm progress banner updates (`ConversionProgress` JNI callback from `pulsemedia_ffmpeg.c`).
- [ ] Confirm extracted `.m4a` appears in **Library** and **Music** tabs and plays with synced audio.
- [ ] Confirm source video file remains intact.

## 9. MP3 Extraction (`ENABLE_MP3LAME=1` Build Only)
- [ ] **On LGPL-only build:** Confirm tapping **MP3** displays an honest error explaining `ENABLE_MP3LAME=1` is required (no crash).
- [ ] **On `ENABLE_MP3LAME=1` build:** Trigger **MP3** extraction on a downloaded local `.mp4` video.
- [ ] Confirm progress updates reach 100%, output `.mp3` plays in **Music** tab and external player via Share.

## 10. Background Audio (`AudioPlaybackService`)
- [ ] Play an audio track from **Music** or **Library**.
- [ ] Press **Home** and lock the screen; confirm audio continues smoothly (`mediaPlayback` foreground service).
- [ ] Verify notification shows track title, artist, **Previous**, **Play/Pause**, **Next**, **Stop** (`MediaStyle`).
- [ ] Trigger lock-screen **Pause**, **Play**, and **Next**; confirm mini-player stays in sync on return.
- [ ] Trigger another app's audio (or ringtone) to verify **AudioFocus** pause/duck behavior.
- [ ] Adjust playback speed (`0.5x`–`2.0x`) and verify audio pitch/rate updates.

## 11. Picture-in-Picture (PiP) & Video Overlay
- [ ] Open a downloaded local `.mp4` video in **Library**; confirm **Video Player** tab opens and video renders in the `SurfaceView` overlay.
- [ ] Verify inline `SurfaceView` alignment (`220dp` height / `58dp` top margin) does not cover playback controls or status bar on your device.
- [ ] Tap **PiP** button (and separately test pressing **Home** while video plays for `onUserLeaveHint` auto-PiP).
- [ ] Confirm system PiP window shows video full-bleed with Slint chrome hidden (`is-in-pip == true`).
- [ ] Expand back to full screen; confirm Slint controls return and playback position stayed continuous.
- [ ] Test **Landscape** / **Portrait** orientation toggle and **Seek +/-** buttons (verifying `sync_progress` keeps position accurate).

## 12. SAF Imports (`OpenDocument`)
- [ ] Tap **Import** in **Library**; confirm zero-permission Android document picker opens (no storage permission prompt).
- [ ] Select an `.mp4` or `.mp3` file on device storage.
- [ ] Confirm item appears in **Library** with display name and size and **plays** via `content://` URI.
- [ ] Confirm tapping **M4A/MP3 Extract** on a SAF `content://` item displays a clear unsupported message (no crash).

## 13. Notifications
- [ ] Confirm two channels exist in Android App Info → Notifications: **Downloads** and **Media Playback**.
- [ ] Confirm `DownloadService` notification updates progress and clears when downloads finish or are canceled.
- [ ] Confirm `AudioPlaybackService` notification dismisses cleanly when **Stop** is tapped.
- [ ] Verify no foreground-service timeout or `SecurityException` appears in `logcat` on Android 14/15.

## 14. SQLite Persistence
- [ ] Create 2 playlists, favorite 1 media item, play a video partway through, and change Settings (theme, accent, max concurrent, Wi-Fi-only, default format).
- [ ] Force-stop the app and relaunch.
- [ ] Verify playlists, favorites, library entries, download history, settings, and saved playback resume position all persist.
- [ ] Delete 1 playlist and 1 local library item; verify file and database row are removed cleanly.
- [ ] Tap **Clear Cache** in **Settings** and confirm storage summary updates without deleting completed downloads.

## Sign-Off Summary
- Total passed: `___ / 14 sections`
- Blocking crashes / JNI errors: `________________`
- Follow-up fixes needed (IME, SurfaceView insets, Arabic font, FFmpeg warnings): `________________`

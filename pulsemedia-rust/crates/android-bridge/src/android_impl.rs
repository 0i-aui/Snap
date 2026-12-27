//! Real Android JNI implementation of `PlatformBridge`, `ConnectivityProbe`, and all
//! `PulseBridge` Kotlin -> Rust callbacks.
//!
//! All method signatures match:
//! - `PulseBridge.kt` (`@JvmStatic external fun ...`)
//! - `PulsePlatformHost.kt` (`@JvmStatic fun ...`)

use crate::{AndroidEvent, AndroidPaths, PlatformBridge};
use app_core::{AppError, AppResult};
use jni::objects::{JClass, JString, JValue};
use jni::{JNIEnv, JavaVM};
use networking::ConnectivityProbe;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, OnceLock};
use tokio::sync::mpsc;

const HOST_CLASS: &str = "com/aistudio/pulsemedia/rust/PulsePlatformHost";

static EVENT_TX: OnceLock<mpsc::UnboundedSender<AndroidEvent>> = OnceLock::new();

pub fn register_event_sender(tx: mpsc::UnboundedSender<AndroidEvent>) {
    let _ = EVENT_TX.set(tx);
}

fn emit_event(event: AndroidEvent) {
    if let Some(tx) = EVENT_TX.get() {
        let _ = tx.send(event);
    }
}

#[derive(Clone)]
pub struct AndroidPlatformBridge {
    vm: Arc<JavaVM>,
    network_available: Arc<AtomicBool>,
    wifi_connected: Arc<AtomicBool>,
}

impl AndroidPlatformBridge {
    /// Initializes the JNI bridge from `android_activity::AndroidApp::vm_as_ptr()`.
    ///
    /// # Safety
    /// `vm_ptr` must be a valid non-null `*mut jni::sys::JavaVM` provided by `android_main`.
    pub unsafe fn from_raw_vm(vm_ptr: *mut std::ffi::c_void) -> AppResult<Self> {
        if vm_ptr.is_null() {
            return Err(AppError::Other("Android JavaVM pointer is null".into()));
        }
        let vm = JavaVM::from_raw(vm_ptr.cast())
            .map_err(|e| AppError::Other(format!("Failed wrapping JavaVM: {e}")))?;
        let bridge = Self {
            vm: Arc::new(vm),
            network_available: Arc::new(AtomicBool::new(true)),
            wifi_connected: Arc::new(AtomicBool::new(true)),
        };
        // Prime cached network state immediately.
        let avail = bridge.call_bool("isNetworkAvailable").unwrap_or(true);
        let wifi = bridge.call_bool("isWifiConnected").unwrap_or(true);
        bridge.update_network_cache(avail, wifi);
        Ok(bridge)
    }

    pub fn update_network_cache(&self, available: bool, is_wifi: bool) {
        self.network_available.store(available, Ordering::Relaxed);
        self.wifi_connected.store(is_wifi, Ordering::Relaxed);
    }

    pub fn query_paths(&self) -> AppResult<AndroidPaths> {
        let files_dir = self.call_string_no_args("getAppFilesDir")?.unwrap_or_default();
        let cache_dir = self.call_string_no_args("getAppCacheDir")?.unwrap_or_default();
        if files_dir.is_empty() || cache_dir.is_empty() {
            return Err(AppError::Storage(
                "Android app filesDir/cacheDir returned empty path".into(),
            ));
        }
        Ok(AndroidPaths {
            files_dir,
            cache_dir,
        })
    }

    fn with_env<T>(&self, f: impl FnOnce(&mut JNIEnv<'_>) -> AppResult<T>) -> AppResult<T> {
        let mut guard = self
            .vm
            .attach_current_thread()
            .map_err(|e| AppError::Other(format!("JNI attach_current_thread failed: {e}")))?;
        f(&mut guard)
    }

    fn call_bool(&self, method: &str) -> AppResult<bool> {
        self.with_env(|env| {
            let val = env
                .call_static_method(HOST_CLASS, method, "()Z", &[])
                .map_err(|e| {
                    clear_jni_exception(env);
                    AppError::Other(format!("JNI {method} failed: {e}"))
                })?;
            val.z()
                .map_err(|e| AppError::Other(format!("JNI {method} boolean conversion failed: {e}")))
        })
    }

    fn call_long(&self, method: &str) -> AppResult<i64> {
        self.with_env(|env| {
            let val = env
                .call_static_method(HOST_CLASS, method, "()J", &[])
                .map_err(|e| {
                    clear_jni_exception(env);
                    AppError::Other(format!("JNI {method} failed: {e}"))
                })?;
            val.j()
                .map_err(|e| AppError::Other(format!("JNI {method} long conversion failed: {e}")))
        })
    }

    fn call_void_no_args(&self, method: &str) {
        let _ = self.with_env(|env| {
            let _ = env.call_static_method(HOST_CLASS, method, "()V", &[]);
            clear_jni_exception(env);
            Ok(())
        });
    }

    fn call_string_no_args(&self, method: &str) -> AppResult<Option<String>> {
        self.with_env(|env| {
            let val = env
                .call_static_method(HOST_CLASS, method, "()Ljava/lang/String;", &[])
                .map_err(|e| {
                    clear_jni_exception(env);
                    AppError::Other(format!("JNI {method} failed: {e}"))
                })?;
            let obj = val
                .l()
                .map_err(|e| AppError::Other(format!("JNI {method} object conversion failed: {e}")))?;
            if obj.is_null() {
                return Ok(None);
            }
            let jstr = JString::from(obj);
            let rust_str: String = env
                .get_string(&jstr)
                .map_err(|e| AppError::Other(format!("JNI get_string failed: {e}")))?
                .into();
            Ok(Some(rust_str))
        })
    }
}

fn clear_jni_exception(env: &mut JNIEnv<'_>) {
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_clear();
    }
}

impl ConnectivityProbe for AndroidPlatformBridge {
    fn is_network_available(&self) -> bool {
        self.call_bool("isNetworkAvailable")
            .unwrap_or_else(|_| self.network_available.load(Ordering::Relaxed))
    }

    fn is_wifi_connected(&self) -> bool {
        self.call_bool("isWifiConnected")
            .unwrap_or_else(|_| self.wifi_connected.load(Ordering::Relaxed))
    }
}

impl PlatformBridge for AndroidPlatformBridge {
    fn enter_pip_mode(&self) -> AppResult<()> {
        if self.call_bool("enterPipMode")? {
            Ok(())
        } else {
            Err(AppError::Unsupported(
                "Picture-in-Picture is unavailable or unsupported on this device".into(),
            ))
        }
    }

    fn read_clipboard_text(&self) -> Option<String> {
        self.call_string_no_args("readClipboardText").ok().flatten()
    }

    fn share_file(&self, path: &str, mime_type: &str, title: &str) -> AppResult<()> {
        let ok = self.with_env(|env| {
            let j_path = env
                .new_string(path)
                .map_err(|e| AppError::Other(e.to_string()))?;
            let j_mime = env
                .new_string(mime_type)
                .map_err(|e| AppError::Other(e.to_string()))?;
            let j_title = env
                .new_string(title)
                .map_err(|e| AppError::Other(e.to_string()))?;
            let res = env
                .call_static_method(
                    HOST_CLASS,
                    "shareFile",
                    "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Z",
                    &[JValue::Object(&j_path), JValue::Object(&j_mime), JValue::Object(&j_title)],
                )
                .map_err(|e| {
                    clear_jni_exception(env);
                    AppError::Other(format!("JNI shareFile failed: {e}"))
                })?;
            res.z().map_err(|e| AppError::Other(e.to_string()))
        })?;
        if ok {
            Ok(())
        } else {
            Err(AppError::Other("Unable to share media file via FileProvider".into()))
        }
    }

    fn launch_saf_import(&self) -> AppResult<()> {
        if self.call_bool("launchSafImport")? {
            Ok(())
        } else {
            Err(AppError::Other("Could not open Android document picker".into()))
        }
    }

    fn update_download_notification(
        &self,
        download_id: &str,
        title: &str,
        progress_pct: u32,
        active_count: u32,
        is_paused: bool,
    ) {
        let _ = self.with_env(|env| {
            let j_id = env.new_string(download_id).map_err(|e| AppError::Other(e.to_string()))?;
            let j_title = env.new_string(title).map_err(|e| AppError::Other(e.to_string()))?;
            let _ = env.call_static_method(
                HOST_CLASS,
                "updateDownloadNotification",
                "(Ljava/lang/String;Ljava/lang/String;IIZ)V",
                &[
                    JValue::Object(&j_id),
                    JValue::Object(&j_title),
                    JValue::Int(progress_pct as i32),
                    JValue::Int(active_count as i32),
                    JValue::Bool(if is_paused { 1 } else { 0 }),
                ],
            );
            clear_jni_exception(env);
            Ok(())
        });
    }

    fn clear_download_notification(&self) {
        self.call_void_no_args("clearDownloadNotification");
    }

    fn start_or_update_playback(
        &self,
        media_id: &str,
        path_or_uri: &str,
        title: &str,
        artist: &str,
        resume_ms: u64,
        speed: f32,
        is_video: bool,
    ) -> AppResult<()> {
        let ok = self.with_env(|env| {
            let j_id = env.new_string(media_id).map_err(|e| AppError::Other(e.to_string()))?;
            let j_path = env.new_string(path_or_uri).map_err(|e| AppError::Other(e.to_string()))?;
            let j_title = env.new_string(title).map_err(|e| AppError::Other(e.to_string()))?;
            let j_artist = env.new_string(artist).map_err(|e| AppError::Other(e.to_string()))?;
            let res = env
                .call_static_method(
                    HOST_CLASS,
                    "startOrUpdatePlayback",
                    "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;JFZ)Z",
                    &[
                        JValue::Object(&j_id),
                        JValue::Object(&j_path),
                        JValue::Object(&j_title),
                        JValue::Object(&j_artist),
                        JValue::Long(resume_ms as i64),
                        JValue::Float(speed),
                        JValue::Bool(if is_video { 1 } else { 0 }),
                    ],
                )
                .map_err(|e| {
                    clear_jni_exception(env);
                    AppError::Other(format!("JNI startOrUpdatePlayback failed: {e}"))
                })?;
            res.z().map_err(|e| AppError::Other(e.to_string()))
        })?;
        if ok {
            Ok(())
        } else {
            Err(AppError::Other("AudioPlaybackService failed to start".into()))
        }
    }

    fn control_playback(&self, command: &str, arg_value: i64) {
        let _ = self.with_env(|env| {
            let j_cmd = env.new_string(command).map_err(|e| AppError::Other(e.to_string()))?;
            let _ = env.call_static_method(
                HOST_CLASS,
                "controlPlayback",
                "(Ljava/lang/String;J)V",
                &[JValue::Object(&j_cmd), JValue::Long(arg_value)],
            );
            clear_jni_exception(env);
            Ok(())
        });
    }

    fn stat_device_storage(&self) -> (u64, u64) {
        let avail = self.call_long("getAvailableStorageBytes").unwrap_or(0).max(0) as u64;
        let total = self.call_long("getTotalStorageBytes").unwrap_or(0).max(0) as u64;
        (avail, total)
    }

    fn extract_audio_native(
        &self,
        job_id: &str,
        input_path: &str,
        output_path: &str,
        format: &str,
        bitrate_kbps: u32,
        preserve_original: bool,
    ) -> AppResult<()> {
        let err_msg = self.with_env(|env| {
            let j_job = env.new_string(job_id).map_err(|e| AppError::Other(e.to_string()))?;
            let j_in = env.new_string(input_path).map_err(|e| AppError::Other(e.to_string()))?;
            let j_out = env.new_string(output_path).map_err(|e| AppError::Other(e.to_string()))?;
            let j_fmt = env.new_string(format).map_err(|e| AppError::Other(e.to_string()))?;
            let res = env
                .call_static_method(
                    HOST_CLASS,
                    "extractAudioNative",
                    "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IZ)Ljava/lang/String;",
                    &[
                        JValue::Object(&j_job),
                        JValue::Object(&j_in),
                        JValue::Object(&j_out),
                        JValue::Object(&j_fmt),
                        JValue::Int(bitrate_kbps as i32),
                        JValue::Bool(if preserve_original { 1 } else { 0 }),
                    ],
                )
                .map_err(|e| {
                    clear_jni_exception(env);
                    AppError::MediaProcessing(format!("JNI extractAudioNative failed: {e}"))
                })?;
            let obj = res.l().map_err(|e| AppError::MediaProcessing(e.to_string()))?;
            if obj.is_null() {
                return Ok(String::new());
            }
            let jstr = JString::from(obj);
            let s: String = env
                .get_string(&jstr)
                .map_err(|e| AppError::MediaProcessing(e.to_string()))?
                .into();
            Ok(s)
        })?;
        if err_msg.is_empty() {
            Ok(())
        } else if err_msg == "CANCELLED" {
            Err(AppError::Cancelled)
        } else {
            Err(AppError::MediaProcessing(err_msg))
        }
    }

    fn cancel_conversion_native(&self, job_id: &str) {
        let _ = self.with_env(|env| {
            let j_job = env.new_string(job_id).map_err(|e| AppError::Other(e.to_string()))?;
            let _ = env.call_static_method(
                HOST_CLASS,
                "cancelConversionNative",
                "(Ljava/lang/String;)V",
                &[JValue::Object(&j_job)],
            );
            clear_jni_exception(env);
            Ok(())
        });
    }

    fn request_notification_permission(&self) {
        self.call_void_no_args("requestNotificationPermission");
    }

    fn set_requested_orientation(&self, mode: &str) {
        let _ = self.with_env(|env| {
            let j_mode = env.new_string(mode).map_err(|e| AppError::Other(e.to_string()))?;
            let _ = env.call_static_method(
                HOST_CLASS,
                "setRequestedOrientationMode",
                "(Ljava/lang/String;)V",
                &[JValue::Object(&j_mode)],
            );
            clear_jni_exception(env);
            Ok(())
        });
    }
}

// --- Kotlin -> Rust JNI callbacks (matches PulseBridge.kt @JvmStatic external fun) ---

fn get_string(env: &mut JNIEnv<'_>, s: &JString<'_>) -> Option<String> {
    env.get_string(s).ok().map(Into::into)
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onSharedText<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    shared_text: JString<'local>,
) {
    if let Some(text) = get_string(&mut env, &shared_text) {
        emit_event(AndroidEvent::SharedText(text));
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onSafFilePicked<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    content_uri: JString<'local>,
    display_name: JString<'local>,
    mime_type: JString<'local>,
    size_bytes: jni::sys::jlong,
) {
    if let (Some(uri), Some(name), Some(mime)) = (
        get_string(&mut env, &content_uri),
        get_string(&mut env, &display_name),
        get_string(&mut env, &mime_type),
    ) {
        emit_event(AndroidEvent::SafFilePicked {
            content_uri: uri,
            display_name: name,
            mime_type: mime,
            size_bytes: size_bytes.max(0) as u64,
        });
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onDownloadAction<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    action: JString<'local>,
    download_id: JString<'local>,
) {
    if let (Some(act), Some(id)) = (
        get_string(&mut env, &action),
        get_string(&mut env, &download_id),
    ) {
        emit_event(AndroidEvent::DownloadAction {
            action: act,
            download_id: id,
        });
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onPlaybackAction<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    action: JString<'local>,
) {
    if let Some(act) = get_string(&mut env, &action) {
        emit_event(AndroidEvent::PlaybackAction(act));
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onPlaybackProgress<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    position_ms: jni::sys::jlong,
    duration_ms: jni::sys::jlong,
    is_playing: jni::sys::jboolean,
) {
    emit_event(AndroidEvent::PlaybackProgress {
        position_ms: position_ms.max(0) as u64,
        duration_ms: duration_ms.max(0) as u64,
        is_playing: is_playing != 0,
    });
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onPipModeChanged<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    is_in_pip: jni::sys::jboolean,
) {
    emit_event(AndroidEvent::PipModeChanged(is_in_pip != 0));
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onLifecycleChanged<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    state: JString<'local>,
) {
    if let Some(s) = get_string(&mut env, &state) {
        emit_event(AndroidEvent::LifecycleChanged(s));
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onConversionProgress<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    job_id: JString<'local>,
    progress: jni::sys::jfloat,
    status_text: JString<'local>,
) {
    if let (Some(id), Some(status)) = (
        get_string(&mut env, &job_id),
        get_string(&mut env, &status_text),
    ) {
        emit_event(AndroidEvent::ConversionProgress {
            job_id: id,
            progress: progress.clamp(0.0, 1.0),
            status_text: status,
        });
    }
}

#[no_mangle]
pub extern "system" fn Java_com_aistudio_pulsemedia_rust_PulseBridge_onNetworkStateChanged<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    available: jni::sys::jboolean,
    is_wifi: jni::sys::jboolean,
) {
    emit_event(AndroidEvent::NetworkStateChanged {
        available: available != 0,
        is_wifi: is_wifi != 0,
    });
}

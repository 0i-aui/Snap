//! Android entry point (`android_main`) launching the real Slint UI on top of
//! `slint/backend-android-activity-06` (`NativeActivity` subclass `PulseMediaActivity`).

use crate::{run_app, AppBootstrapConfig};
use android_bridge::android_impl::{register_event_sender, AndroidPlatformBridge};
use android_bridge::AndroidEvent;
use std::path::PathBuf;
use std::sync::Arc;
use tokio::sync::mpsc;

#[no_mangle]
pub fn android_main(app: slint::android::AndroidApp) {
    android_logger::init_once(
        android_logger::Config::default().with_tag("PulseMediaRust"),
    );

    if let Err(err) = slint::android::init_with_event_listener(app.clone(), |event| {
        tracing::trace!("android-activity poll event: {event:?}");
    }) {
        tracing::error!("Failed initializing Slint Android backend: {err}");
        return;
    }

    // Wrap JavaVM pointer owned by ART for the lifetime of the process.
    let bridge = match unsafe { AndroidPlatformBridge::from_raw_vm(app.vm_as_ptr()) } {
        Ok(b) => Arc::new(b),
        Err(err) => {
            tracing::error!("Failed initializing AndroidPlatformBridge: {err}");
            return;
        }
    };

    let (ev_tx, ev_rx) = mpsc::unbounded_channel::<AndroidEvent>();
    register_event_sender(ev_tx);
    bridge.request_notification_permission();

    let (files_dir, cache_dir) = match bridge.query_paths() {
        Ok(paths) => (PathBuf::from(paths.files_dir), PathBuf::from(paths.cache_dir)),
        Err(err) => {
            tracing::warn!("Falling back to AndroidApp::internal_data_path(): {err}");
            let base = app
                .internal_data_path()
                .unwrap_or_else(|| PathBuf::from("/data/data/com.aistudio.pulsemedia.rust/files"));
            (base.clone(), base.join("cache"))
        }
    };
    let db_path = files_dir.join("pulsemedia.db");

    let bridge_net = bridge.clone();
    let config = AppBootstrapConfig {
        files_dir,
        cache_dir,
        db_path,
        bridge: Some(bridge.clone()),
        connectivity: Some(bridge),
        android_events_rx: Some(ev_rx),
        network_cache_updater: Some(Arc::new(move |available, is_wifi| {
            bridge_net.update_network_cache(available, is_wifi);
        })),
    };

    if let Err(err) = run_app(config) {
        tracing::error!("PulseMedia application terminated with error: {err}");
    }
}

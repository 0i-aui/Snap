#[cfg(all(target_os = "android", feature = "android-activity"))]
pub mod android_entry;

use android_bridge::{AndroidEvent, DesktopBridge, PlatformBridge};
use app_core::{
    formatters, AppResult, AppSettings, DownloadStatus, LanguageOption, LocalMediaItem, MediaItem,
    MediaKind, RepeatMode,
};
use database::Database;
use downloader::{DownloadEngine, DownloadEvent};
use localization::Localizer;
use media_engine::{ConversionRequest, FfmpegMediaEngine, NativeFfmpegInvoker, OutputAudioFormat};
use media_player::PlaybackQueueController;
use networking::{build_http_client, ConnectivityProbe};
use provider_api::{MediaProvider, ProviderRegistry};
use slint::{ComponentHandle, ModelRc, SharedString, VecModel};
use std::path::PathBuf;
use std::rc::Rc;
use std::sync::{Arc, Mutex};
use storage::StorageManager;
use tokio::runtime::Runtime;
use tokio::sync::mpsc;

slint::include_modules!();

struct BridgeFfmpegInvoker(Arc<dyn PlatformBridge + Send + Sync>);

impl NativeFfmpegInvoker for BridgeFfmpegInvoker {
    fn extract_audio_native(
        &self,
        job_id: &str,
        input_path: &str,
        output_path: &str,
        format: &str,
        bitrate_kbps: u32,
        preserve_original: bool,
    ) -> AppResult<()> {
        self.0.extract_audio_native(
            job_id,
            input_path,
            output_path,
            format,
            bitrate_kbps,
            preserve_original,
        )
    }

    fn cancel_conversion_native(&self, job_id: &str) {
        self.0.cancel_conversion_native(job_id);
    }
}

pub struct AppBootstrapConfig {
    pub files_dir: PathBuf,
    pub cache_dir: PathBuf,
    pub db_path: PathBuf,
    pub bridge: Option<Arc<dyn PlatformBridge + Send + Sync>>,
    pub connectivity: Option<Arc<dyn ConnectivityProbe>>,
    pub android_events_rx: Option<mpsc::UnboundedReceiver<AndroidEvent>>,
    pub network_cache_updater: Option<Arc<dyn Fn(bool, bool) + Send + Sync>>,
}

/// Entry point wiring all 7 Slint screens to Tokio, SQLite, Internet Archive / Direct URL
/// providers, DownloadEngine, PlaybackQueueController, FFmpeg JNI engine, and PlatformBridge.
pub fn run_app(config: AppBootstrapConfig) -> anyhow::Result<()> {
    let runtime = Arc::new(Runtime::new()?);
    let db = Database::open(&config.db_path)?;
    let _ = db.recover_interrupted_downloads();
    let settings = Arc::new(Mutex::new(db.load_settings().unwrap_or_default()));
    let initial_settings: AppSettings = settings.lock().unwrap_or_else(|e| e.into_inner()).clone();

    let storage = Arc::new(StorageManager::new(&config.files_dir, &config.cache_dir)?);
    let client = build_http_client()?;
    let providers = Arc::new(ProviderRegistry::new(client.clone()));
    let localizer = Arc::new(Localizer::load_embedded());

    let bridge: Arc<dyn PlatformBridge + Send + Sync> = config
        .bridge
        .unwrap_or_else(|| Arc::new(DesktopBridge));
    let connectivity: Arc<dyn ConnectivityProbe> = config
        .connectivity
        .unwrap_or_else(|| Arc::new(DesktopBridge));

    let (dl_tx, mut dl_rx) = mpsc::unbounded_channel::<DownloadEvent>();
    let engine = Arc::new(DownloadEngine::new(
        client,
        db.clone(),
        (*storage).clone(),
        connectivity,
        initial_settings.clone(),
        Some(dl_tx),
    ));

    let cached_catalog: Arc<Mutex<Vec<MediaItem>>> = Arc::new(Mutex::new(Vec::new()));
    let player_ctrl = Arc::new(Mutex::new(PlaybackQueueController::new()));
    let discover_state = Arc::new(Mutex::new((MediaKind::Video, "All".to_string())));

    let window = MainWindow::new()?;
    apply_localization(&window, &localizer, initial_settings.language);
    apply_settings_to_ui(&window, &initial_settings);
    refresh_storage_banner(&window, &storage, &bridge);
    refresh_downloads_ui(&window, &db);
    refresh_library_and_music_ui(&window, &db, 0);
    refresh_playlists_ui(&window, &db);

    // Download events -> UI + Android DownloadService notification
    {
        let weak = window.as_weak();
        let db_dl = db.clone();
        let bridge_dl = bridge.clone();
        let settings_dl = settings.clone();
        runtime.spawn(async move {
            while let Some(event) = dl_rx.recv().await {
                if let DownloadEvent::Failed { error, .. } = &event {
                    set_banner_async(weak.clone(), format!("Download failed: {error}"));
                }
                if let Ok(list) = db_dl.list_downloads() {
                    let active: Vec<_> = list
                        .iter()
                        .filter(|t| matches!(t.status, DownloadStatus::Downloading | DownloadStatus::Queued))
                        .collect();
                    let paused_count = list
                        .iter()
                        .filter(|t| t.status == DownloadStatus::Paused)
                        .count();
                    let pulse_text = format!("{} active • {} paused", active.len(), paused_count);
                    let notifs_on = settings_dl
                        .lock()
                        .unwrap_or_else(|e| e.into_inner())
                        .download_notifications;
                    if notifs_on {
                        if let Some(primary) = active.first() {
                            bridge_dl.update_download_notification(
                                &primary.id,
                                &primary.title,
                                (primary.progress() * 100.0) as u32,
                                active.len() as u32,
                                false,
                            );
                        } else if let Some(paused) = list.iter().find(|t| t.status == DownloadStatus::Paused) {
                            bridge_dl.update_download_notification(
                                &paused.id,
                                &paused.title,
                                (paused.progress() * 100.0) as u32,
                                0,
                                true,
                            );
                        } else {
                            bridge_dl.clear_download_notification();
                        }
                    }

                    let ui_rows = map_download_rows(list);
                    let weak_ui = weak.clone();
                    let _ = slint::invoke_from_event_loop(move || {
                        if let Some(win) = weak_ui.upgrade() {
                            win.set_download_pulse(pulse_text.into());
                            win.set_download_items(ModelRc::from(Rc::new(VecModel::from(ui_rows))));
                        }
                    });
                }
            }
        });
    }

    // Android JNI events -> Tokio runtime & Slint UI
    if let Some(mut ev_rx) = config.android_events_rx {
        let weak = window.as_weak();
        let db_ev = db.clone();
        let eng_ev = engine.clone();
        let player_ev = player_ctrl.clone();
        let bridge_ev = bridge.clone();
        let net_updater = config.network_cache_updater.clone();
        runtime.spawn(async move {
            while let Some(ev) = ev_rx.recv().await {
                match ev {
                    AndroidEvent::SharedText(raw) => {
                        if let Some(url) = formatters::extract_first_url(&raw) {
                            let w = weak.clone();
                            let _ = slint::invoke_from_event_loop(move || {
                                if let Some(win) = w.upgrade() {
                                    win.set_clipboard_url(url.into());
                                    win.set_active_tab(0);
                                }
                            });
                        }
                    }
                    AndroidEvent::SafFilePicked {
                        content_uri,
                        display_name,
                        mime_type,
                        size_bytes,
                    } => {
                        let is_audio = mime_type.starts_with("audio/");
                        let ext = display_name
                            .rsplit_once('.')
                            .map(|(_, e)| e.to_ascii_uppercase())
                            .unwrap_or_else(|| if is_audio { "AUDIO".into() } else { "VIDEO".into() });
                        let item = LocalMediaItem {
                            id: format!("saf_{}", uuid::Uuid::new_v4()),
                            title: display_name,
                            artist: "Imported".into(),
                            album: "Device".into(),
                            file_path: content_uri.clone(),
                            content_uri: Some(content_uri),
                            thumbnail_url: None,
                            source_name: "SAF Import".into(),
                            mime_type,
                            format: ext,
                            resolution: None,
                            size_bytes,
                            duration_ms: 0,
                            kind: if is_audio { MediaKind::Audio } else { MediaKind::Video },
                            is_favorite: false,
                            last_played_at: 0,
                            playback_position_ms: 0,
                            added_at: chrono::Utc::now().timestamp_millis(),
                            sha256_checksum: None,
                        };
                        let _ = db_ev.upsert_library_item(&item);
                        refresh_library_async(weak.clone(), db_ev.clone());
                        set_banner_async(weak.clone(), format!("Imported: {}", item.title));
                    }
                    AndroidEvent::DownloadAction { action, download_id } => match action.as_str() {
                        "pause" => {
                            let _ = eng_ev.pause(&download_id);
                        }
                        "resume" => {
                            let _ = eng_ev.resume(&download_id).await;
                        }
                        "cancel" => {
                            let _ = eng_ev.cancel(&download_id);
                        }
                        _ => {}
                    },
                    AndroidEvent::PlaybackAction(action) => {
                        handle_playback_action(&action, &player_ev, &bridge_ev, &db_ev, &weak);
                    }
                    AndroidEvent::PlaybackProgress {
                        position_ms,
                        duration_ms,
                        is_playing,
                    } => {
                        let (progress, time_label) = {
                            let mut ctrl = player_ev.lock().unwrap_or_else(|e| e.into_inner());
                            let current_track_id = ctrl.state().current_track.as_ref().map(|t| t.id.clone());
                            let effective_dur = if duration_ms > 0 {
                                duration_ms
                            } else {
                                ctrl.state().duration_ms
                            };
                            ctrl.sync_progress(position_ms, effective_dur, is_playing);
                            let ratio = if effective_dur > 0 {
                                (position_ms as f32 / effective_dur as f32).clamp(0.0, 1.0)
                            } else {
                                0.0
                            };
                            let label = format!(
                                "{} / {}",
                                formatters::format_duration_ms(position_ms),
                                formatters::format_duration_ms(effective_dur)
                            );
                            if let Some(track_id) = current_track_id {
                                if position_ms % 5000 < 600 {
                                    let _ = db_ev.update_playback_position(&track_id, position_ms);
                                }
                            }
                            (ratio, label)
                        };
                        let w = weak.clone();
                        let _ = slint::invoke_from_event_loop(move || {
                            if let Some(win) = w.upgrade() {
                                win.set_mini_is_playing(is_playing);
                                win.set_player_progress(progress);
                                win.set_player_time_label(time_label.into());
                            }
                        });
                    }
                    AndroidEvent::PipModeChanged(is_in_pip) => {
                        let w = weak.clone();
                        let _ = slint::invoke_from_event_loop(move || {
                            if let Some(win) = w.upgrade() {
                                win.set_is_in_pip(is_in_pip);
                            }
                        });
                    }
                    AndroidEvent::LifecycleChanged(state) => {
                        if state == "pause" || state == "stop" {
                            let maybe_track = player_ev
                                .lock()
                                .unwrap_or_else(|e| e.into_inner())
                                .state()
                                .current_track
                                .clone();
                            if let Some(track) = maybe_track {
                                let pos = player_ev
                                    .lock()
                                    .unwrap_or_else(|e| e.into_inner())
                                    .state()
                                    .position_ms;
                                let _ = db_ev.update_playback_position(&track.id, pos);
                            }
                        } else if state == "resume" {
                            if let Some(clip) = bridge_ev.read_clipboard_text() {
                                if let Some(url) = formatters::extract_first_url(&clip) {
                                    let w = weak.clone();
                                    let _ = slint::invoke_from_event_loop(move || {
                                        if let Some(win) = w.upgrade() {
                                            win.set_clipboard_url(url.into());
                                        }
                                    });
                                }
                            }
                        }
                    }
                    AndroidEvent::ConversionProgress {
                        job_id: _,
                        progress,
                        status_text,
                    } => {
                        set_banner_async(
                            weak.clone(),
                            format!("{status_text} ({:.0}%)", progress * 100.0),
                        );
                    }
                    AndroidEvent::NetworkStateChanged { available, is_wifi } => {
                        if let Some(ref updater) = net_updater {
                            updater(available, is_wifi);
                        }
                    }
                }
            }
        });
    }

    // Initial trending videos load
    load_catalog_async(
        runtime.clone(),
        providers.clone(),
        cached_catalog.clone(),
        window.as_weak(),
        MediaKind::Video,
        None,
    );

    // Search & URL callbacks
    {
        let prov = providers.clone();
        let eng = engine.clone();
        let rt = runtime.clone();
        let weak = window.as_weak();
        let db_cb = db.clone();
        let cache = cached_catalog.clone();
        window.on_search_submitted(move |raw_query| {
            let q = raw_query.to_string();
            let prov = prov.clone();
            let eng = eng.clone();
            let weak = weak.clone();
            let db_cb = db_cb.clone();
            let cache = cache.clone();
            rt.spawn(async move {
                let normalized = formatters::normalize_url(&q);
                if formatters::is_valid_media_url(&normalized, false) {
                    resolve_and_enqueue(&prov, &eng, &weak, &normalized).await;
                    return;
                }
                let _ = db_cb.record_search(&q);
                match prov.internet_archive.search(&q, None, 20).await {
                    Ok(items) => {
                        let cards = map_catalog_cards(&items);
                        if let Ok(mut guard) = cache.lock() {
                            *guard = items;
                        }
                        let _ = slint::invoke_from_event_loop(move || {
                            if let Some(win) = weak.upgrade() {
                                win.set_status_banner("".into());
                                win.set_catalog_items(ModelRc::from(Rc::new(VecModel::from(cards))));
                            }
                        });
                    }
                    Err(e) => set_banner_async(weak, format!("Search failed: {e}")),
                }
            });
        });
    }

    {
        let bridge_cb = bridge.clone();
        let prov = providers.clone();
        let eng = engine.clone();
        let rt = runtime.clone();
        let weak = window.as_weak();
        window.on_paste_and_inspect(move || {
            let Some(win) = weak.upgrade() else { return };
            let candidate = {
                let cur = win.get_search_query().to_string();
                if !cur.trim().is_empty() {
                    cur
                } else {
                    bridge_cb.read_clipboard_text().unwrap_or_default()
                }
            };
            let Some(url) = formatters::extract_first_url(&candidate).or_else(|| {
                let norm = formatters::normalize_url(&candidate);
                if formatters::is_valid_media_url(&norm, false) { Some(norm) } else { None }
            }) else {
                win.set_status_banner("No valid HTTPS media URL found in input or clipboard.".into());
                return;
            };
            win.set_search_query(url.clone().into());
            let prov = prov.clone();
            let eng = eng.clone();
            let weak = weak.clone();
            rt.spawn(async move {
                resolve_and_enqueue(&prov, &eng, &weak, &url).await;
            });
        });
    }

    {
        let rt = runtime.clone();
        let prov = providers.clone();
        let cache = cached_catalog.clone();
        let weak = window.as_weak();
        let dstate = discover_state.clone();
        window.on_select_discover_category(move |cat| {
            let cat_str = cat.to_string();
            let kind = {
                let mut st = dstate.lock().unwrap_or_else(|e| e.into_inner());
                st.1 = cat_str.clone();
                st.0
            };
            if let Some(win) = weak.upgrade() {
                win.set_discover_category(cat);
            }
            let cat_opt = if cat_str == "All" { None } else { Some(cat_str) };
            load_catalog_async(rt.clone(), prov.clone(), cache.clone(), weak.clone(), kind, cat_opt);
        });
    }

    {
        let rt = runtime.clone();
        let prov = providers.clone();
        let cache = cached_catalog.clone();
        let weak = window.as_weak();
        let dstate = discover_state.clone();
        window.on_set_discover_kind(move |kind_idx| {
            let kind = if kind_idx == 1 { MediaKind::Audio } else { MediaKind::Video };
            let cat_str = {
                let mut st = dstate.lock().unwrap_or_else(|e| e.into_inner());
                st.0 = kind;
                st.1.clone()
            };
            if let Some(win) = weak.upgrade() {
                win.set_discover_kind(kind_idx);
            }
            let cat_opt = if cat_str == "All" { None } else { Some(cat_str) };
            load_catalog_async(rt.clone(), prov.clone(), cache.clone(), weak.clone(), kind, cat_opt);
        });
    }

    // Catalog item inspect & clipboard banner
    {
        let prov = providers.clone();
        let eng = engine.clone();
        let rt = runtime.clone();
        let weak = window.as_weak();
        let cache = cached_catalog.clone();
        window.on_inspect_item(move |item_id| {
            let id = item_id.to_string();
            let maybe_item = cache
                .lock()
                .ok()
                .and_then(|list| list.iter().find(|i| i.id == id).cloned());
            let Some(item) = maybe_item else {
                set_banner_async(weak.clone(), "Item is no longer in current catalog view.".into());
                return;
            };
            let prov = prov.clone();
            let eng = eng.clone();
            let weak = weak.clone();
            rt.spawn(async move {
                match prov.hydrate_item(&item, false).await {
                    Ok(hydrated) => match hydrated.formats.first() {
                        Some(fmt) => match eng.enqueue(&hydrated, fmt).await {
                            Ok(task) => set_banner_async(weak, format!("Queued: {}", task.title)),
                            Err(e) => set_banner_async(weak, format!("Could not queue: {e}")),
                        },
                        None => set_banner_async(weak, "No downloadable formats found.".into()),
                    },
                    Err(e) => set_banner_async(weak, format!("Inspect failed: {e}")),
                }
            });
        });
    }

    {
        let prov = providers.clone();
        let eng = engine.clone();
        let rt = runtime.clone();
        let weak = window.as_weak();
        window.on_inspect_clipboard_url(move || {
            let Some(win) = weak.upgrade() else { return };
            let raw = win.get_clipboard_url().to_string();
            win.set_clipboard_url("".into());
            let normalized = formatters::normalize_url(&raw);
            if !formatters::is_valid_media_url(&normalized, false) {
                win.set_status_banner("Clipboard URL is not a supported HTTPS link.".into());
                return;
            }
            let prov = prov.clone();
            let eng = eng.clone();
            let weak = weak.clone();
            rt.spawn(async move { resolve_and_enqueue(&prov, &eng, &weak, &normalized).await });
        });
    }

    {
        let weak = window.as_weak();
        window.on_dismiss_clipboard_url(move || {
            if let Some(win) = weak.upgrade() {
                win.set_clipboard_url("".into());
            }
        });
    }

    // Download controls
    {
        let eng = engine.clone();
        let weak = window.as_weak();
        window.on_pause_download(move |id| {
            if let Err(e) = eng.pause(id.as_str()) {
                set_banner_async(weak.clone(), format!("Pause failed: {e}"));
            }
        });
    }
    {
        let eng = engine.clone();
        let rt = runtime.clone();
        let weak = window.as_weak();
        window.on_resume_download(move |id| {
            let eng = eng.clone();
            let id = id.to_string();
            let weak = weak.clone();
            rt.spawn(async move {
                if let Err(e) = eng.resume(&id).await {
                    set_banner_async(weak, format!("Resume failed: {e}"));
                }
            });
        });
    }
    {
        let eng = engine.clone();
        let weak = window.as_weak();
        window.on_cancel_download(move |id| {
            if let Err(e) = eng.cancel(id.as_str()) {
                set_banner_async(weak.clone(), format!("Cancel failed: {e}"));
            }
        });
    }
    {
        let eng = engine.clone();
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_delete_download(move |id| {
            if let Err(e) = eng.delete(id.as_str()) {
                set_banner_async(weak.clone(), format!("Delete failed: {e}"));
            } else if let Some(win) = weak.upgrade() {
                refresh_downloads_ui(&win, &db_cb);
            }
        });
    }

    // Library, Music, Playlists & FFmpeg extraction
    {
        let db_cb = db.clone();
        let player_cb = player_ctrl.clone();
        let bridge_cb = bridge.clone();
        let weak = window.as_weak();
        window.on_play_library_item(move |id| {
            let Ok(items) = db_cb.list_library_items() else { return };
            let Some(item) = items.iter().find(|i| i.id == id.as_str()).cloned() else { return };
            let queue = if item.kind == MediaKind::Audio {
                items.into_iter().filter(|i| i.kind == MediaKind::Audio).collect()
            } else {
                vec![item.clone()]
            };
            let is_video = item.kind == MediaKind::Video;
            let path_or_uri = item.content_uri.clone().unwrap_or_else(|| item.file_path.clone());
            let speed = {
                let mut ctrl = player_cb.lock().unwrap_or_else(|e| e.into_inner());
                ctrl.start(item.clone(), queue);
                ctrl.state().speed
            };
            if let Err(e) = bridge_cb.start_or_update_playback(
                &item.id,
                &path_or_uri,
                &item.title,
                &item.artist,
                item.playback_position_ms,
                speed,
                is_video,
            ) {
                set_banner_async(weak.clone(), format!("Playback unavailable: {e}"));
            }
            if let Some(win) = weak.upgrade() {
                win.set_mini_player_visible(true);
                win.set_mini_track_title(item.title.into());
                win.set_mini_track_artist(item.artist.into());
                win.set_mini_is_playing(true);
                win.set_mini_is_video(is_video);
                if is_video {
                    win.set_active_tab(6);
                }
            }
        });
    }

    {
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_toggle_favorite(move |id| {
            if let Ok(items) = db_cb.list_library_items() {
                if let Some(item) = items.iter().find(|i| i.id == id.as_str()) {
                    let _ = db_cb.set_favorite(&item.id, !item.is_favorite);
                }
            }
            if let Some(win) = weak.upgrade() {
                refresh_library_and_music_ui(&win, &db_cb, win.get_library_filter());
            }
        });
    }

    {
        let db_cb = db.clone();
        let storage_cb = storage.clone();
        let bridge_cb = bridge.clone();
        let rt = runtime.clone();
        let weak = window.as_weak();
        window.on_extract_audio(move |id, fmt| {
            let Ok(items) = db_cb.list_library_items() else { return };
            let Some(source) = items.into_iter().find(|i| i.id == id.as_str()) else { return };
            if source.file_path.starts_with("content://")
                || (source.content_uri.is_some() && !std::path::Path::new(&source.file_path).is_file())
            {
                set_banner_async(
                    weak.clone(),
                    "Audio extraction currently requires a downloaded local file (content:// URIs are not yet supported by the native FFmpeg bridge).".into(),
                );
                return;
            }
            let output_format = if fmt.as_str() == "mp3" {
                OutputAudioFormat::Mp3
            } else {
                OutputAudioFormat::M4a
            };
            let preserve = output_format == OutputAudioFormat::M4a;
            let req = ConversionRequest {
                source,
                output_format,
                bitrate_kbps: 192,
                preserve_original_stream: preserve,
            };
            let db_bg = db_cb.clone();
            let storage_bg = storage_cb.clone();
            let invoker: Arc<dyn NativeFfmpegInvoker> = Arc::new(BridgeFfmpegInvoker(bridge_cb.clone()));
            let weak_bg = weak.clone();
            set_banner_async(weak.clone(), format!("Extracting {}...", fmt.to_uppercase()));
            rt.spawn(async move {
                let job_id = uuid::Uuid::new_v4().to_string();
                match FfmpegMediaEngine::extract_audio_via_bridge(
                    &storage_bg, &db_bg, invoker, req, job_id,
                )
                .await
                {
                    Ok(out) => {
                        refresh_library_async(weak_bg.clone(), db_bg);
                        set_banner_async(weak_bg, format!("Extracted audio: {}", out.title));
                    }
                    Err(e) => set_banner_async(weak_bg, format!("Extraction failed: {e}")),
                }
            });
        });
    }

    {
        let db_cb = db.clone();
        let bridge_cb = bridge.clone();
        let weak = window.as_weak();
        window.on_share_library_item(move |id| {
            if let Ok(items) = db_cb.list_library_items() {
                if let Some(item) = items.iter().find(|i| i.id == id.as_str()) {
                    if let Err(e) = bridge_cb.share_file(&item.file_path, &item.mime_type, &item.title) {
                        set_banner_async(weak.clone(), format!("Share failed: {e}"));
                    }
                }
            }
        });
    }

    {
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_delete_library_item(move |id| {
            if let Ok(items) = db_cb.list_library_items() {
                if let Some(item) = items.iter().find(|i| i.id == id.as_str()) {
                    if item.content_uri.is_none() {
                        let _ = std::fs::remove_file(&item.file_path);
                    }
                    let _ = db_cb.delete_library_item(&item.id);
                }
            }
            if let Some(win) = weak.upgrade() {
                refresh_library_and_music_ui(&win, &db_cb, win.get_library_filter());
            }
        });
    }

    {
        let bridge_cb = bridge.clone();
        let weak = window.as_weak();
        window.on_import_saf_file(move || {
            if let Err(e) = bridge_cb.launch_saf_import() {
                set_banner_async(weak.clone(), format!("Import unavailable: {e}"));
            }
        });
    }

    {
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_set_library_filter(move |filter_idx| {
            if let Some(win) = weak.upgrade() {
                win.set_library_filter(filter_idx);
                refresh_library_and_music_ui(&win, &db_cb, filter_idx);
            }
        });
    }

    {
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_create_playlist(move |name| {
            match db_cb.create_playlist(name.as_str()) {
                Ok(_) => {
                    if let Some(win) = weak.upgrade() {
                        win.set_playlist_input("".into());
                        refresh_playlists_ui(&win, &db_cb);
                    }
                }
                Err(e) => set_banner_async(weak.clone(), format!("Playlist error: {e}")),
            }
        });
    }

    {
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_delete_playlist(move |id| {
            let _ = db_cb.delete_playlist(id as i64);
            if let Some(win) = weak.upgrade() {
                refresh_playlists_ui(&win, &db_cb);
            }
        });
    }

    // Player & PiP controls
    {
        let player_cb = player_ctrl.clone();
        let bridge_cb = bridge.clone();
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_toggle_mini_play(move || {
            handle_playback_action("toggle", &player_cb, &bridge_cb, &db_cb, &weak);
        });
    }
    {
        let player_cb = player_ctrl.clone();
        let bridge_cb = bridge.clone();
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_player_next(move || {
            handle_playback_action("next", &player_cb, &bridge_cb, &db_cb, &weak);
        });
    }
    {
        let player_cb = player_ctrl.clone();
        let bridge_cb = bridge.clone();
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_player_prev(move || {
            handle_playback_action("previous", &player_cb, &bridge_cb, &db_cb, &weak);
        });
    }
    {
        let player_cb = player_ctrl.clone();
        let bridge_cb = bridge.clone();
        window.on_player_seek_delta(move |delta_ms| {
            let target = {
                let ctrl = player_cb.lock().unwrap_or_else(|e| e.into_inner());
                let cur = ctrl.state().position_ms as i64;
                (cur + delta_ms as i64).max(0)
            };
            bridge_cb.control_playback("seek", target);
        });
    }
    {
        let player_cb = player_ctrl.clone();
        let weak = window.as_weak();
        window.on_player_toggle_shuffle(move || {
            let on = {
                let mut ctrl = player_cb.lock().unwrap_or_else(|e| e.into_inner());
                ctrl.toggle_shuffle();
                ctrl.state().is_shuffle
            };
            if let Some(win) = weak.upgrade() {
                win.set_player_shuffle(on);
            }
        });
    }
    {
        let player_cb = player_ctrl.clone();
        let weak = window.as_weak();
        window.on_player_cycle_repeat(move || {
            let label = {
                let mut ctrl = player_cb.lock().unwrap_or_else(|e| e.into_inner());
                ctrl.cycle_repeat();
                match ctrl.state().repeat_mode {
                    RepeatMode::Off => "Off",
                    RepeatMode::All => "All",
                    RepeatMode::One => "One",
                }
            };
            if let Some(win) = weak.upgrade() {
                win.set_player_repeat_label(label.into());
            }
        });
    }
    {
        let player_cb = player_ctrl.clone();
        let bridge_cb = bridge.clone();
        let weak = window.as_weak();
        window.on_player_set_speed(move |speed| {
            let clamped = {
                let mut ctrl = player_cb.lock().unwrap_or_else(|e| e.into_inner());
                ctrl.set_speed(speed);
                ctrl.state().speed
            };
            bridge_cb.control_playback("speed", (clamped * 100.0) as i64);
            if let Some(win) = weak.upgrade() {
                win.set_player_speed(clamped);
            }
        });
    }
    {
        let bridge_cb = bridge.clone();
        let weak = window.as_weak();
        window.on_player_enter_pip(move || {
            if let Err(e) = bridge_cb.enter_pip_mode() {
                set_banner_async(weak.clone(), format!("PiP failed: {e}"));
            }
        });
    }
    {
        let bridge_cb = bridge.clone();
        window.on_player_set_orientation(move |mode| {
            bridge_cb.set_requested_orientation(mode.as_str());
        });
    }
    {
        let bridge_cb = bridge.clone();
        let weak = window.as_weak();
        window.on_player_close(move || {
            bridge_cb.control_playback("stop", 0);
            if let Some(win) = weak.upgrade() {
                win.set_mini_is_playing(false);
                win.set_active_tab(4);
            }
        });
    }

    // Settings callbacks
    {
        let loc = localizer.clone();
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_toggle_language(move || {
            if let Some(win) = weak.upgrade() {
                let next = if win.get_is_rtl() {
                    LanguageOption::English
                } else {
                    LanguageOption::Arabic
                };
                let _ = db_cb.set_pref("language", next.code());
                apply_localization(&win, &loc, next);
            }
        });
    }
    {
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_set_theme_dark(move |dark| {
            let _ = db_cb.set_pref("theme_mode", if dark { "dark" } else { "light" });
            if let Some(win) = weak.upgrade() {
                win.set_dark_mode(dark);
            }
        });
    }
    {
        let db_cb = db.clone();
        let weak = window.as_weak();
        window.on_set_accent(move |idx| {
            let name = match idx {
                1 => "teal",
                2 => "amber",
                3 => "violet",
                _ => "coral",
            };
            let _ = db_cb.set_pref("accent", name);
            if let Some(win) = weak.upgrade() {
                win.set_accent_index(idx);
            }
        });
    }
    {
        let db_cb = db.clone();
        let settings_cb = settings.clone();
        let eng = engine.clone();
        let rt = runtime.clone();
        let weak = window.as_weak();
        window.on_toggle_wifi_only(move || {
            let updated = {
                let mut s = settings_cb.lock().unwrap_or_else(|e| e.into_inner());
                s.wifi_only_downloads = !s.wifi_only_downloads;
                s.clone()
            };
            let _ = db_cb.set_pref("wifi_only", &updated.wifi_only_downloads.to_string());
            if let Some(win) = weak.upgrade() {
                win.set_wifi_only_enabled(updated.wifi_only_downloads);
            }
            let eng = eng.clone();
            rt.spawn(async move { eng.update_settings(updated).await });
        });
    }
    {
        let db_cb = db.clone();
        let settings_cb = settings.clone();
        let eng = engine.clone();
        let rt = runtime.clone();
        let weak = window.as_weak();
        window.on_set_max_concurrent(move |n| {
            let clamped = n.clamp(1, 4) as u32;
            let updated = {
                let mut s = settings_cb.lock().unwrap_or_else(|e| e.into_inner());
                s.max_concurrent_downloads = clamped;
                s.clone()
            };
            let _ = db_cb.set_pref("max_concurrent", &clamped.to_string());
            if let Some(win) = weak.upgrade() {
                win.set_max_concurrent(clamped as i32);
            }
            let eng = eng.clone();
            rt.spawn(async move { eng.update_settings(updated).await });
        });
    }
    {
        let db_cb = db.clone();
        let settings_cb = settings.clone();
        let weak = window.as_weak();
        window.on_set_default_format(move |fmt| {
            let fmt_str = fmt.to_string();
            {
                let mut s = settings_cb.lock().unwrap_or_else(|e| e.into_inner());
                s.default_format = fmt_str.clone();
            }
            let _ = db_cb.set_pref("default_format", &fmt_str);
            if let Some(win) = weak.upgrade() {
                win.set_default_format(fmt_str.into());
            }
        });
    }
    {
        let storage_cb = storage.clone();
        let bridge_cb = bridge.clone();
        let weak = window.as_weak();
        window.on_clear_temp_cache(move || {
            let freed = storage_cb.clear_temp_cache();
            if let Some(win) = weak.upgrade() {
                refresh_storage_banner(&win, &storage_cb, &bridge_cb);
                win.set_status_banner(format!("Cleared {} of temp files.", formatters::format_bytes(freed)).into());
            }
        });
    }
    {
        let storage_cb = storage.clone();
        let bridge_cb = bridge.clone();
        let weak = window.as_weak();
        window.on_refresh_storage_info(move || {
            if let Some(win) = weak.upgrade() {
                refresh_storage_banner(&win, &storage_cb, &bridge_cb);
            }
        });
    }
    {
        let weak = window.as_weak();
        window.on_open_settings(move || {
            if let Some(win) = weak.upgrade() {
                let cur = win.get_active_tab();
                if cur != 5 && cur != 6 {
                    win.set_previous_tab(cur);
                }
                win.set_active_tab(5);
            }
        });
    }
    {
        let weak = window.as_weak();
        window.on_close_settings(move || {
            if let Some(win) = weak.upgrade() {
                let prev = win.get_previous_tab();
                win.set_active_tab(if prev == 5 || prev == 6 { 0 } else { prev });
            }
        });
    }

    if let Some(text) = bridge.read_clipboard_text() {
        if let Some(url) = formatters::extract_first_url(&text) {
            window.set_clipboard_url(url.into());
        }
    }

    window.run()?;
    Ok(())
}

fn load_catalog_async(
    rt: Arc<Runtime>,
    prov: Arc<ProviderRegistry>,
    cache: Arc<Mutex<Vec<MediaItem>>>,
    weak: slint::Weak<MainWindow>,
    kind: MediaKind,
    category: Option<String>,
) {
    rt.spawn(async move {
        match prov
            .internet_archive
            .fetch_trending(kind, category.as_deref(), 15)
            .await
        {
            Ok(items) => {
                let cards = map_catalog_cards(&items);
                if let Ok(mut guard) = cache.lock() {
                    *guard = items;
                }
                let _ = slint::invoke_from_event_loop(move || {
                    if let Some(win) = weak.upgrade() {
                        win.set_catalog_items(ModelRc::from(Rc::new(VecModel::from(cards))));
                    }
                });
            }
            Err(e) => set_banner_async(weak, format!("Catalog load error: {e}")),
        }
    });
}

fn handle_playback_action(
    action: &str,
    player_ctrl: &Arc<Mutex<PlaybackQueueController>>,
    bridge: &Arc<dyn PlatformBridge + Send + Sync>,
    _db: &Database,
    weak: &slint::Weak<MainWindow>,
) {
    match action {
        "toggle" => {
            let is_playing = weak
                .upgrade()
                .map(|w| w.get_mini_is_playing())
                .unwrap_or(false);
            if is_playing {
                bridge.control_playback("pause", 0);
            } else {
                bridge.control_playback("resume", 0);
            }
            let next_playing = !is_playing;
            let w = weak.clone();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(win) = w.upgrade() {
                    win.set_mini_is_playing(next_playing);
                }
            });
        }
        "pause" => {
            bridge.control_playback("pause", 0);
            let w = weak.clone();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(win) = w.upgrade() {
                    win.set_mini_is_playing(false);
                }
            });
        }
        "play" => {
            bridge.control_playback("resume", 0);
            let w = weak.clone();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(win) = w.upgrade() {
                    win.set_mini_is_playing(true);
                }
            });
        }
        "stop" => {
            bridge.control_playback("stop", 0);
            let w = weak.clone();
            let _ = slint::invoke_from_event_loop(move || {
                if let Some(win) = w.upgrade() {
                    win.set_mini_is_playing(false);
                    win.set_mini_player_visible(false);
                }
            });
        }
        "next" | "previous" => {
            let maybe = {
                let mut ctrl = player_ctrl.lock().unwrap_or_else(|e| e.into_inner());
                let track = if action == "next" { ctrl.next() } else { ctrl.previous() };
                track.map(|t| (t, ctrl.state().speed))
            };
            if let Some((track, speed)) = maybe {
                let is_video = track.kind == MediaKind::Video;
                let path = track.content_uri.clone().unwrap_or_else(|| track.file_path.clone());
                let _ = bridge.start_or_update_playback(
                    &track.id, &path, &track.title, &track.artist, 0, speed, is_video,
                );
                let w = weak.clone();
                let _ = slint::invoke_from_event_loop(move || {
                    if let Some(win) = w.upgrade() {
                        win.set_mini_track_title(track.title.into());
                        win.set_mini_track_artist(track.artist.into());
                        win.set_mini_is_playing(true);
                        win.set_mini_is_video(is_video);
                    }
                });
            }
        }
        _ => {}
    }
}

async fn resolve_and_enqueue(
    prov: &ProviderRegistry,
    eng: &DownloadEngine,
    weak: &slint::Weak<MainWindow>,
    normalized_url: &str,
) {
    match prov.resolve_any_url(normalized_url, false).await {
        Ok(item) => match item.formats.first() {
            Some(fmt) => match eng.enqueue(&item, fmt).await {
                Ok(task) => set_banner_async(weak.clone(), format!("Queued: {}", task.title)),
                Err(e) => set_banner_async(weak.clone(), format!("Could not queue: {e}")),
            },
            None => set_banner_async(weak.clone(), "No downloadable formats found.".into()),
        },
        Err(e) => set_banner_async(weak.clone(), format!("URL inspection failed: {e}")),
    }
}

fn map_catalog_cards(items: &[MediaItem]) -> Vec<MediaCardData> {
    items
        .iter()
        .map(|m| MediaCardData {
            id: m.id.clone().into(),
            title: m.title.clone().into(),
            source_name: m.source_name.clone().into(),
            quality_badge: m.quality_label.clone().unwrap_or_else(|| "OPEN".into()).into(),
            is_audio: m.kind == MediaKind::Audio,
        })
        .collect()
}

fn map_download_rows(list: Vec<app_core::DownloadTask>) -> Vec<DownloadRowData> {
    list.into_iter()
        .map(|t| {
            let meta = format!(
                "{} / {} • {}",
                formatters::format_bytes(t.downloaded_bytes),
                formatters::format_bytes(t.total_bytes),
                formatters::format_speed(t.speed_bytes_per_sec)
            );
            let can_pause = matches!(t.status, DownloadStatus::Downloading | DownloadStatus::Queued);
            let can_resume = matches!(t.status, DownloadStatus::Paused | DownloadStatus::Failed);
            DownloadRowData {
                id: t.id.into(),
                title: t.title.into(),
                status_label: t.status.as_str().into(),
                meta_label: meta.into(),
                progress: t.progress(),
                can_pause,
                can_resume,
            }
        })
        .collect()
}

fn map_library_rows(items: &[LocalMediaItem]) -> Vec<LibraryRowData> {
    items
        .iter()
        .map(|m| LibraryRowData {
            id: m.id.clone().into(),
            title: m.title.clone().into(),
            meta_label: format!(
                "{} • {} • {}",
                m.format,
                formatters::format_bytes(m.size_bytes),
                formatters::format_duration_ms(m.duration_ms)
            )
            .into(),
            is_video: m.kind == MediaKind::Video,
            is_favorite: m.is_favorite,
        })
        .collect()
}

fn refresh_downloads_ui(win: &MainWindow, db: &Database) {
    if let Ok(list) = db.list_downloads() {
        win.set_download_items(ModelRc::from(Rc::new(VecModel::from(map_download_rows(list)))));
    }
}

fn refresh_library_and_music_ui(win: &MainWindow, db: &Database, filter_idx: i32) {
    let Ok(all) = db.list_library_items() else { return };
    let audio: Vec<_> = all.iter().filter(|i| i.kind == MediaKind::Audio).cloned().collect();
    let filtered: Vec<_> = match filter_idx {
        1 => all.iter().filter(|i| i.kind == MediaKind::Video).cloned().collect(),
        2 => audio.clone(),
        3 => all.iter().filter(|i| i.is_favorite).cloned().collect(),
        _ => all,
    };
    win.set_music_items(ModelRc::from(Rc::new(VecModel::from(map_library_rows(&audio)))));
    win.set_library_items(ModelRc::from(Rc::new(VecModel::from(map_library_rows(&filtered)))));
}

fn refresh_library_async(weak: slint::Weak<MainWindow>, db: Database) {
    let Ok(all) = db.list_library_items() else { return };
    let _ = slint::invoke_from_event_loop(move || {
        if let Some(win) = weak.upgrade() {
            let filter_idx = win.get_library_filter();
            let audio: Vec<_> = all.iter().filter(|i| i.kind == MediaKind::Audio).cloned().collect();
            let filtered: Vec<_> = match filter_idx {
                1 => all.iter().filter(|i| i.kind == MediaKind::Video).cloned().collect(),
                2 => audio.clone(),
                3 => all.iter().filter(|i| i.is_favorite).cloned().collect(),
                _ => all,
            };
            win.set_music_items(ModelRc::from(Rc::new(VecModel::from(map_library_rows(&audio)))));
            win.set_library_items(ModelRc::from(Rc::new(VecModel::from(map_library_rows(&filtered)))));
        }
    });
}

fn refresh_playlists_ui(win: &MainWindow, db: &Database) {
    if let Ok(list) = db.list_playlists() {
        let rows: Vec<PlaylistRowData> = list
            .into_iter()
            .map(|p| PlaylistRowData {
                id: p.id as i32,
                name: p.name.into(),
                count_label: format!("{} tracks", p.track_count).into(),
            })
            .collect();
        win.set_playlist_items(ModelRc::from(Rc::new(VecModel::from(rows))));
    }
}

fn refresh_storage_banner(win: &MainWindow, storage: &StorageManager, bridge: &Arc<dyn PlatformBridge + Send + Sync>) {
    let (avail, total) = bridge.stat_device_storage();
    let info = storage.storage_info(avail, total);
    let msg = format!(
        "App media: {} • Temp cache: {} • Device free: {}",
        formatters::format_bytes(info.used_app_bytes),
        formatters::format_bytes(info.cache_temp_bytes),
        formatters::format_bytes(info.available_device_bytes)
    );
    win.set_storage_summary(msg.into());
}

fn apply_settings_to_ui(win: &MainWindow, settings: &AppSettings) {
    win.set_dark_mode(settings.theme_mode != app_core::ThemeMode::Light);
    win.set_wifi_only_enabled(settings.wifi_only_downloads);
    win.set_max_concurrent(settings.max_concurrent_downloads as i32);
    win.set_default_format(settings.default_format.clone().into());
    win.set_accent_index(match settings.accent_option {
        app_core::AccentOption::Coral => 0,
        app_core::AccentOption::Teal => 1,
        app_core::AccentOption::Amber => 2,
        app_core::AccentOption::Violet => 3,
    });
}

fn set_banner_async(weak: slint::Weak<MainWindow>, message: String) {
    let _ = slint::invoke_from_event_loop(move || {
        if let Some(win) = weak.upgrade() {
            win.set_status_banner(SharedString::from(message));
        }
    });
}

fn apply_localization(win: &MainWindow, loc: &Localizer, lang: LanguageOption) {
    win.set_is_rtl(loc.is_rtl(lang));
    win.set_lbl_home(loc.text(lang, "nav_home").into());
    win.set_lbl_discover(loc.text(lang, "nav_discover").into());
    win.set_lbl_music(loc.text(lang, "nav_music").into());
    win.set_lbl_downloads(loc.text(lang, "nav_downloads").into());
    win.set_lbl_library(loc.text(lang, "nav_library").into());
    win.set_lbl_settings(loc.text(lang, "settings").into());
    win.set_lbl_search_hint(loc.text(lang, "search_placeholder").into());
    win.set_lbl_trending(loc.text(lang, "trending_videos").into());
    win.set_lbl_empty_downloads(loc.text(lang, "empty_downloads").into());
    win.set_lbl_empty_music(loc.text(lang, "empty_music").into());
    win.set_lbl_empty_library(loc.text(lang, "empty_library").into());
    win.set_lbl_paste_url(loc.text(lang, "paste_url").into());
    win.set_lbl_wifi_only(loc.text(lang, "wifi_only").into());
    win.set_lbl_inspect(loc.text(lang, "inspect").into());
    win.set_lbl_download_action(loc.text(lang, "start_download").into());
    win.set_lbl_pause(loc.text(lang, "pause").into());
    win.set_lbl_resume(loc.text(lang, "resume").into());
    win.set_lbl_cancel(loc.text(lang, "cancel").into());
    win.set_lbl_delete(loc.text(lang, "delete").into());
    win.set_lbl_share(loc.text(lang, "share").into());
    win.set_lbl_extract_audio(loc.text(lang, "extract_audio").into());
    win.set_lbl_playlists(loc.text(lang, "playlists").into());
    win.set_lbl_favorites(loc.text(lang, "favorites").into());
    win.set_lbl_clear_cache(loc.text(lang, "clear_cache").into());
    win.set_lbl_theme_dark(loc.text(lang, "theme_dark").into());
    win.set_lbl_theme_light(loc.text(lang, "theme_light").into());
}

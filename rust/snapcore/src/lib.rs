//! Snap's download core.
//!
//! This crate owns the parts of the downloader that are pure logic: the queue state
//! machine, its JSON persistence, and the file naming rules. Running yt-dlp itself stays
//! on the Kotlin side because youtubedl-android is a JVM library that ships its own
//! python payload; Rust decides *what* the queue is doing, Kotlin executes it.

use std::path::Path;
use std::sync::Mutex;

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jstring, JNI_TRUE};
use jni::JNIEnv;
use serde::{Deserialize, Serialize};

#[derive(Serialize, Deserialize, Clone, Copy, Debug, PartialEq, Eq)]
#[serde(rename_all = "UPPERCASE")]
pub enum ItemState {
    Queued,
    Running,
    Paused,
    Done,
    Failed,
    Canceled,
}

/// Mirrors the JSON the Kotlin side already writes, so the core can read and rewrite an
/// existing queue file without a migration step.
#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(rename_all = "camelCase")]
pub struct QueueItem {
    pub id: String,
    pub url: String,
    pub title: String,
    #[serde(default)]
    pub thumbnail: Option<String>,
    #[serde(default)]
    pub format_label: String,
    #[serde(default)]
    pub format_selector: String,
    #[serde(default)]
    pub audio_only: bool,
    pub state: ItemState,
    #[serde(default)]
    pub progress: f32,
    #[serde(default)]
    pub eta_seconds: i64,
    #[serde(default)]
    pub file_path: Option<String>,
    #[serde(default)]
    pub error: Option<String>,
    #[serde(default)]
    pub created_at: i64,
}

/// First item that is waiting to run, in queue order.
pub fn next_queued(items: &[QueueItem]) -> Option<&QueueItem> {
    items.iter().find(|item| item.state == ItemState::Queued)
}

/// Applies a state change, refusing moves that make no sense (a finished item cannot go
/// back to running, a canceled item cannot resume itself).
pub fn transition(items: &mut [QueueItem], id: &str, state: ItemState, progress: f32) -> bool {
    let Some(item) = items.iter_mut().find(|item| item.id == id) else {
        return false;
    };
    let allowed = match item.state {
        ItemState::Done => false,
        ItemState::Canceled => matches!(state, ItemState::Queued | ItemState::Canceled),
        ItemState::Failed => matches!(state, ItemState::Queued | ItemState::Failed | ItemState::Canceled),
        _ => true,
    };
    if !allowed {
        return false;
    }
    item.state = state;
    item.progress = progress.clamp(0.0, 1.0);
    true
}

/// Filesystem-safe name for a finished download, keeping non-ASCII titles intact.
pub fn file_name(title: &str, extension: &str) -> String {
    let mut cleaned = String::with_capacity(title.len());
    for character in title.chars() {
        let keep = !matches!(character, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' | '\0');
        if keep {
            cleaned.push(if character.is_control() { ' ' } else { character });
        } else {
            cleaned.push('_');
        }
    }
    let trimmed = cleaned.trim().trim_matches('.').to_string();
    let base = if trimmed.is_empty() {
        "snap-download".to_string()
    } else {
        trimmed.chars().take(120).collect::<String>()
    };
    let ext = extension.trim_start_matches('.').to_lowercase();
    if ext.is_empty() {
        base
    } else {
        format!("{base}.{ext}")
    }
}

struct CoreState {
    path: String,
    items: Vec<QueueItem>,
}

static STATE: Mutex<Option<CoreState>> = Mutex::new(None);

fn persist(state: &CoreState) -> bool {
    let json = match serde_json::to_string(&state.items) {
        Ok(json) => json,
        Err(_) => return false,
    };
    let target = Path::new(&state.path);
    if let Some(parent) = target.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    std::fs::write(target, json).is_ok()
}

fn with_env_string<F: FnOnce(&str) -> String>(env: &mut JNIEnv, value: JString, action: F) -> jstring {
    let text = match env.get_string(&value) {
        Ok(text) => String::from(text),
        Err(_) => return std::ptr::null_mut(),
    };
    match env.new_string(action(&text)) {
        Ok(output) => output.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_snap_downloader_core_NativeCore_ping(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    match env.new_string("snap-core ok") {
        Ok(output) => output.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_snap_downloader_core_NativeCore_version(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let label = format!("snapcore {}", env!("CARGO_PKG_VERSION"));
    match env.new_string(label) {
        Ok(output) => output.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_snap_downloader_core_NativeCore_init(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jboolean {
    let Ok(raw) = env.get_string(&path) else {
        return 0;
    };
    let path_string = String::from(raw);
    let items = std::fs::read_to_string(&path_string)
        .ok()
        .and_then(|body| serde_json::from_str::<Vec<QueueItem>>(&body).ok())
        .unwrap_or_default();
    let mut guard = match STATE.lock() {
        Ok(guard) => guard,
        Err(_) => return 0,
    };
    *guard = Some(CoreState {
        path: path_string,
        items,
    });
    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_snap_downloader_core_NativeCore_loadQueue(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let json = {
        let guard = match STATE.lock() {
            Ok(guard) => guard,
            Err(_) => return std::ptr::null_mut(),
        };
        match guard.as_ref() {
            Some(state) => serde_json::to_string(&state.items).unwrap_or_else(|_| "[]".to_string()),
            None => "[]".to_string(),
        }
    };
    match env.new_string(json) {
        Ok(output) => output.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_snap_downloader_core_NativeCore_saveQueue(
    mut env: JNIEnv,
    _class: JClass,
    json: JString,
) -> jboolean {
    let Ok(raw) = env.get_string(&json) else {
        return 0;
    };
    let body = String::from(raw);
    let parsed: Vec<QueueItem> = match serde_json::from_str(&body) {
        Ok(items) => items,
        Err(_) => return 0,
    };
    let mut guard = match STATE.lock() {
        Ok(guard) => guard,
        Err(_) => return 0,
    };
    let Some(state) = guard.as_mut() else {
        return 0;
    };
    state.items = parsed;
    if persist(state) {
        JNI_TRUE
    } else {
        0
    }
}

#[no_mangle]
pub extern "system" fn Java_com_snap_downloader_core_NativeCore_nextQueuedId(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let id = {
        let guard = match STATE.lock() {
            Ok(guard) => guard,
            Err(_) => return std::ptr::null_mut(),
        };
        guard
            .as_ref()
            .and_then(|state| next_queued(&state.items).map(|item| item.id.clone()))
            .unwrap_or_default()
    };
    match env.new_string(id) {
        Ok(output) => output.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_snap_downloader_core_NativeCore_fileName(
    mut env: JNIEnv,
    _class: JClass,
    title: JString,
    extension: JString,
) -> jstring {
    let Ok(title_raw) = env.get_string(&title) else {
        return std::ptr::null_mut();
    };
    let Ok(extension_raw) = env.get_string(&extension) else {
        return std::ptr::null_mut();
    };
    let name = file_name(&String::from(title_raw), &String::from(extension_raw));
    match env.new_string(name) {
        Ok(output) => output.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn item(id: &str, state: ItemState) -> QueueItem {
        QueueItem {
            id: id.to_string(),
            url: "https://example.com/v".to_string(),
            title: "t".to_string(),
            thumbnail: None,
            format_label: "720p".to_string(),
            format_selector: "bv*+ba/b".to_string(),
            audio_only: false,
            state,
            progress: 0.0,
            eta_seconds: 0,
            file_path: None,
            error: None,
            created_at: 0,
        }
    }

    #[test]
    fn next_queued_picks_the_first_waiting_item() {
        let items = vec![
            item("a", ItemState::Done),
            item("b", ItemState::Queued),
            item("c", ItemState::Queued),
        ];
        assert_eq!(next_queued(&items).map(|i| i.id.as_str()), Some("b"));
    }

    #[test]
    fn finished_items_do_not_restart() {
        let mut items = vec![item("a", ItemState::Done)];
        assert!(!transition(&mut items, "a", ItemState::Running, 0.0));
        assert_eq!(items[0].state, ItemState::Done);
    }

    #[test]
    fn paused_items_resume() {
        let mut items = vec![item("a", ItemState::Paused)];
        assert!(transition(&mut items, "a", ItemState::Queued, 0.0));
        assert_eq!(items[0].state, ItemState::Queued);
    }

    #[test]
    fn progress_is_clamped() {
        let mut items = vec![item("a", ItemState::Running)];
        transition(&mut items, "a", ItemState::Running, 4.2);
        assert_eq!(items[0].progress, 1.0);
    }

    #[test]
    fn file_names_are_safe_and_keep_arabic() {
        assert_eq!(file_name("a/b:c*d", "mp4"), "a_b_c_d.mp4");
        assert_eq!(file_name("  فيديو عربي  ", ".M4A"), "فيديو عربي.m4a");
        assert_eq!(file_name("   ", "mp4"), "snap-download.mp4");
    }
}

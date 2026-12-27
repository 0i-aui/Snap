use app_core::{AppResult, AspectRatioMode, LocalMediaItem, RepeatMode};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlaybackState {
    pub current_track: Option<LocalMediaItem>,
    pub queue: Vec<LocalMediaItem>,
    pub queue_index: Option<usize>,
    pub is_playing: bool,
    pub position_ms: u64,
    pub duration_ms: u64,
    pub speed: f32,
    pub is_shuffle: bool,
    pub repeat_mode: RepeatMode,
    pub aspect_ratio: AspectRatioMode,
}

impl Default for PlaybackState {
    fn default() -> Self {
        Self {
            current_track: None,
            queue: Vec::new(),
            queue_index: None,
            is_playing: false,
            position_ms: 0,
            duration_ms: 0,
            speed: 1.0,
            is_shuffle: false,
            repeat_mode: RepeatMode::Off,
            aspect_ratio: AspectRatioMode::Fit,
        }
    }
}

/// Platform audio/video playback backend implemented via Android MediaPlayer/ExoPlayer JNI.
pub trait NativeMediaBackend: Send + Sync {
    fn load_and_play(&self, item: &LocalMediaItem, resume_ms: u64, speed: f32) -> AppResult<()>;
    fn pause(&self) -> AppResult<()>;
    fn resume(&self) -> AppResult<()>;
    fn seek_to(&self, position_ms: u64) -> AppResult<()>;
    fn set_speed(&self, speed: f32) -> AppResult<()>;
    fn set_aspect_ratio(&self, mode: AspectRatioMode) -> AppResult<()>;
    fn stop(&self) -> AppResult<()>;
    fn enter_pip_mode(&self) -> AppResult<()>;
}

/// Pure-Rust queue & playback state controller (testable without Android).
pub struct PlaybackQueueController {
    state: PlaybackState,
    shuffle_state: u64,
}

impl PlaybackQueueController {
    pub fn new() -> Self {
        Self {
            state: PlaybackState::default(),
            shuffle_state: 0x9E37_79B9_7F4A_7C15,
        }
    }

    pub fn state(&self) -> &PlaybackState {
        &self.state
    }

    pub fn start(&mut self, track: LocalMediaItem, queue: Vec<LocalMediaItem>) {
        let mut q = queue;
        if !q.iter().any(|t| t.id == track.id) {
            q.insert(0, track.clone());
        }
        let idx = q.iter().position(|t| t.id == track.id).unwrap_or(0);
        self.state.duration_ms = track.duration_ms;
        self.state.current_track = Some(track);
        self.state.queue = q;
        self.state.queue_index = Some(idx);
        self.state.is_playing = true;
        self.state.position_ms = 0;
    }

    fn next_shuffle_index(&mut self, cur: usize, len: usize) -> usize {
        if len <= 1 {
            return 0;
        }
        // Lightweight deterministic xorshift64 so media-player stays dependency-free.
        let mut x = self.shuffle_state ^ ((cur as u64).wrapping_add(1));
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.shuffle_state = x;
        let offset = 1 + (x as usize % (len - 1));
        (cur + offset) % len
    }

    pub fn next(&mut self) -> Option<LocalMediaItem> {
        let len = self.state.queue.len();
        if len == 0 {
            return None;
        }
        let cur = self.state.queue_index.unwrap_or(0);
        let next_idx = if self.state.repeat_mode == RepeatMode::One {
            cur
        } else if self.state.is_shuffle && len > 1 {
            self.next_shuffle_index(cur, len)
        } else if cur + 1 < len {
            cur + 1
        } else if self.state.repeat_mode == RepeatMode::All {
            0
        } else {
            self.state.is_playing = false;
            return None;
        };
        let track = self.state.queue[next_idx].clone();
        self.state.queue_index = Some(next_idx);
        self.state.current_track = Some(track.clone());
        self.state.position_ms = 0;
        self.state.duration_ms = track.duration_ms;
        self.state.is_playing = true;
        Some(track)
    }

    pub fn previous(&mut self) -> Option<LocalMediaItem> {
        if self.state.position_ms > 4_000 {
            self.state.position_ms = 0;
            return self.state.current_track.clone();
        }
        let len = self.state.queue.len();
        if len == 0 {
            return None;
        }
        let cur = self.state.queue_index.unwrap_or(0);
        let prev_idx = if cur > 0 {
            cur - 1
        } else if self.state.repeat_mode == RepeatMode::All {
            len - 1
        } else {
            0
        };
        let track = self.state.queue[prev_idx].clone();
        self.state.queue_index = Some(prev_idx);
        self.state.current_track = Some(track.clone());
        self.state.position_ms = 0;
        self.state.duration_ms = track.duration_ms;
        Some(track)
    }

    pub fn set_speed(&mut self, speed: f32) {
        self.state.speed = if speed.is_finite() {
            speed.clamp(0.5, 2.0)
        } else {
            1.0
        };
    }

    pub fn sync_progress(&mut self, position_ms: u64, duration_ms: u64, is_playing: bool) {
        self.state.position_ms = position_ms;
        if duration_ms > 0 {
            self.state.duration_ms = duration_ms;
        }
        self.state.is_playing = is_playing;
    }

    pub fn cycle_repeat(&mut self) {
        self.state.repeat_mode = match self.state.repeat_mode {
            RepeatMode::Off => RepeatMode::All,
            RepeatMode::All => RepeatMode::One,
            RepeatMode::One => RepeatMode::Off,
        };
    }

    pub fn toggle_shuffle(&mut self) {
        self.state.is_shuffle = !self.state.is_shuffle;
    }

    pub fn cycle_aspect_ratio(&mut self) -> AspectRatioMode {
        self.state.aspect_ratio = match self.state.aspect_ratio {
            AspectRatioMode::Fit => AspectRatioMode::Fill,
            AspectRatioMode::Fill => AspectRatioMode::Ratio16x9,
            AspectRatioMode::Ratio16x9 => AspectRatioMode::Ratio4x3,
            AspectRatioMode::Ratio4x3 => AspectRatioMode::Fit,
        };
        self.state.aspect_ratio
    }
}

impl Default for PlaybackQueueController {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use app_core::MediaKind;

    fn sample(id: &str) -> LocalMediaItem {
        LocalMediaItem {
            id: id.into(),
            title: id.into(),
            artist: "".into(),
            album: "".into(),
            file_path: "".into(),
            content_uri: None,
            thumbnail_url: None,
            source_name: "".into(),
            mime_type: "audio/mp4".into(),
            format: "M4A".into(),
            resolution: None,
            size_bytes: 0,
            duration_ms: 120_000,
            kind: MediaKind::Audio,
            is_favorite: false,
            last_played_at: 0,
            playback_position_ms: 0,
            added_at: 0,
            sha256_checksum: None,
        }
    }

    #[test]
    fn cycles_queue_and_repeat_modes() {
        let mut ctrl = PlaybackQueueController::new();
        ctrl.start(sample("a"), vec![sample("a"), sample("b"), sample("c")]);
        // RepeatMode::Off stops after last track
        assert_eq!(ctrl.previous().unwrap().id, "a");
        assert_eq!(ctrl.next().unwrap().id, "b");
        assert_eq!(ctrl.next().unwrap().id, "c");
        assert!(ctrl.next().is_none());
        assert!(!ctrl.state().is_playing);

        // RepeatMode::All wraps
        ctrl.cycle_repeat();
        assert_eq!(ctrl.next().unwrap().id, "a");
        assert_eq!(ctrl.previous().unwrap().id, "c");

        // RepeatMode::One repeats current
        ctrl.cycle_repeat();
        assert_eq!(ctrl.next().unwrap().id, "c");

        // Shuffle avoids repeating current index when len > 1
        ctrl.cycle_repeat(); // Off
        ctrl.toggle_shuffle();
        let next_shuffled = ctrl.next().unwrap().id;
        assert_ne!(next_shuffled, "c");

        ctrl.set_speed(3.5);
        assert_eq!(ctrl.state().speed, 2.0);
        ctrl.set_speed(f32::NAN);
        assert_eq!(ctrl.state().speed, 1.0);

        ctrl.sync_progress(15_000, 180_000, true);
        assert_eq!(ctrl.state().position_ms, 15_000);
        assert_eq!(ctrl.state().duration_ms, 180_000);
        assert!(ctrl.state().is_playing);
    }
}

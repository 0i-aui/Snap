use app_core::{AppError, AppResult, StorageInfo};
use std::fs;
use std::path::{Path, PathBuf};

/// Manages app-scoped media directories, path traversal checks, and cache cleanup.
#[derive(Debug, Clone)]
pub struct StorageManager {
    pub downloads_dir: PathBuf,
    pub extracted_dir: PathBuf,
    pub temp_dir: PathBuf,
}

impl StorageManager {
    pub fn new(app_files_dir: impl AsRef<Path>, app_cache_dir: impl AsRef<Path>) -> AppResult<Self> {
        let downloads_dir = app_files_dir.as_ref().join("downloads");
        let extracted_dir = app_files_dir.as_ref().join("extracted");
        let temp_dir = app_cache_dir.as_ref().join("dl_parts");
        for dir in [&downloads_dir, &extracted_dir, &temp_dir] {
            fs::create_dir_all(dir)
                .map_err(|e| AppError::Storage(format!("Cannot create {}: {e}", dir.display())))?;
        }
        Ok(Self {
            downloads_dir,
            extracted_dir,
            temp_dir,
        })
    }

    /// Guards against path traversal by verifying `candidate` resolves inside `base_dir`.
    pub fn ensure_inside_dir(&self, base_dir: &Path, candidate: &Path) -> AppResult<PathBuf> {
        let canonical_base = base_dir
            .canonicalize()
            .map_err(|e| AppError::Storage(format!("Invalid base dir: {e}")))?;
        let parent = candidate
            .parent()
            .ok_or_else(|| AppError::SecurityViolation("Path has no parent directory".into()))?;
        let file_name = candidate
            .file_name()
            .ok_or_else(|| AppError::SecurityViolation("Path has no file name".into()))?;
        let canonical_parent = parent
            .canonicalize()
            .map_err(|e| AppError::Storage(format!("Invalid target parent dir: {e}")))?;
        let resolved = canonical_parent.join(file_name);
        if !resolved.starts_with(&canonical_base) {
            return Err(AppError::SecurityViolation(
                "Output path escapes app storage directory".into(),
            ));
        }
        Ok(resolved)
    }

    pub fn unique_file_in(&self, dir: &Path, file_name: &str) -> PathBuf {
        let candidate = dir.join(file_name);
        if !candidate.exists() {
            return candidate;
        }
        let path = Path::new(file_name);
        let stem = path.file_stem().and_then(|s| s.to_str()).unwrap_or("media");
        let ext = path.extension().and_then(|s| s.to_str()).unwrap_or("");
        for idx in 1..10_000 {
            let next_name = if ext.is_empty() {
                format!("{stem}_{idx}")
            } else {
                format!("{stem}_{idx}.{ext}")
            };
            let next = dir.join(next_name);
            if !next.exists() {
                return next;
            }
        }
        dir.join(format!("{stem}_{}", std::process::id()))
    }

    pub fn dir_size(dir: &Path) -> u64 {
        let Ok(entries) = fs::read_dir(dir) else {
            return 0;
        };
        entries
            .flatten()
            .map(|entry| {
                let path = entry.path();
                if path.is_dir() {
                    Self::dir_size(&path)
                } else {
                    entry.metadata().map(|m| m.len()).unwrap_or(0)
                }
            })
            .sum()
    }

    pub fn storage_info(&self, available_device_bytes: u64, total_device_bytes: u64) -> StorageInfo {
        let used = Self::dir_size(&self.downloads_dir) + Self::dir_size(&self.extracted_dir);
        let cache = Self::dir_size(&self.temp_dir);
        StorageInfo {
            used_app_bytes: used,
            cache_temp_bytes: cache,
            available_device_bytes,
            total_device_bytes,
            download_dir_label: "App Scoped Storage / PulseMedia".to_string(),
        }
    }

    pub fn clear_temp_cache(&self) -> u64 {
        let mut freed = 0u64;
        if let Ok(entries) = fs::read_dir(&self.temp_dir) {
            for entry in entries.flatten() {
                let path = entry.path();
                let entry_size = if path.is_dir() {
                    Self::dir_size(&path)
                } else {
                    entry.metadata().map(|m| m.len()).unwrap_or(0)
                };
                let removed = if path.is_dir() {
                    fs::remove_dir_all(&path).is_ok()
                } else {
                    fs::remove_file(&path).is_ok()
                };
                if removed {
                    freed += entry_size;
                }
            }
        }
        freed
    }

    pub fn finalize_part_file(&self, part_file: &Path, target_file: &Path) -> AppResult<u64> {
        let safe_target = self.ensure_inside_dir(&self.downloads_dir, target_file)?;
        if fs::rename(part_file, &safe_target).is_err() {
            // Cross-device move (e.g., cache_dir -> files_dir on Android): stage into a
            // sibling file in downloads_dir, fsync, and atomically rename over target so
            // an interrupted copy never destroys an existing completed file.
            let staging_name = format!(
                ".{}.staging",
                safe_target
                    .file_name()
                    .and_then(|s| s.to_str())
                    .unwrap_or("pulsemedia")
            );
            let staging_path = self.downloads_dir.join(staging_name);
            let copy_res = (|| -> std::io::Result<()> {
                let mut src = fs::File::open(part_file)?;
                let mut dst = fs::File::create(&staging_path)?;
                std::io::copy(&mut src, &mut dst)?;
                dst.sync_all()?;
                drop(dst);
                fs::rename(&staging_path, &safe_target)?;
                Ok(())
            })();
            if let Err(e) = copy_res {
                let _ = fs::remove_file(&staging_path);
                return Err(AppError::Storage(format!("Failed moving temp file: {e}")));
            }
            let _ = fs::remove_file(part_file);
        }
        fs::metadata(&safe_target)
            .map(|m| m.len())
            .map_err(|e| AppError::Storage(format!("Failed reading finalized file size: {e}")))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prevents_escape_outside_downloads_dir() {
        let files = tempfile::tempdir().unwrap();
        let cache = tempfile::tempdir().unwrap();
        let mgr = StorageManager::new(files.path(), cache.path()).unwrap();
        let outside = files.path().join("evil.mp4");
        assert!(mgr.ensure_inside_dir(&mgr.downloads_dir, &outside).is_err());
        let inside = mgr.downloads_dir.join("ok.mp4");
        assert!(mgr.ensure_inside_dir(&mgr.downloads_dir, &inside).is_ok());
    }
}

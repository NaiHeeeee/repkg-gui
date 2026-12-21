use repkg_core::{
    pack::{self, EntryReplacement, PackPackageOptions, PackTexOptions, RepackRequest},
    tex_types::TexFormat,
};
use serde::Deserialize;
use std::{
    collections::{HashMap, VecDeque},
    path::{Path, PathBuf},
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc, Mutex,
    },
};
use tauri::{Emitter, Manager, State};

#[derive(Default)]
pub(crate) struct PackTasks(Mutex<PackTaskState>);

#[derive(Default)]
struct PackTaskState {
    active: HashMap<String, Arc<AtomicBool>>,
    early: VecDeque<String>,
}

impl PackTaskState {
    fn register(&mut self, job_id: &str) -> Result<Arc<AtomicBool>, String> {
        if self.active.contains_key(job_id) {
            return Err("Duplicate job".into());
        }
        let early = self.early.iter().position(|id| id == job_id)
            .and_then(|pos| self.early.remove(pos)).is_some();
        let flag = Arc::new(AtomicBool::new(early));
        self.active.insert(job_id.to_owned(), flag.clone());
        Ok(flag)
    }

    fn cancel(&mut self, job_id: String) {
        if let Some(flag) = self.active.get(&job_id) {
            flag.store(true, Ordering::Relaxed);
        } else if !self.early.contains(&job_id) {
            if self.early.len() == 64 {
                self.early.pop_front();
            }
            self.early.push_back(job_id);
        }
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct TexOptions {
    format: i32,
    lz4: bool,
    no_gif: bool,
}
impl TexOptions {
    fn convert(&self) -> Result<PackTexOptions, String> {
        if ![0, 1, 8, 9].contains(&self.format) {
            return Err("Unsupported format".into());
        }
        Ok(PackTexOptions {
            format: TexFormat::try_from(self.format).map_err(|e| e.to_string())?,
            lz4: self.lz4,
            no_gif: self.no_gif,
            ..Default::default()
        })
    }
}

async fn run<T: Send + 'static>(
    app: tauri::AppHandle,
    job_id: String,
    action: impl FnOnce(&AtomicBool, &mut dyn FnMut(pack::PackProgress<'_>)) -> Result<T, String>
        + Send
        + 'static,
) -> Result<T, String> {
    let guard = app.state::<super::ActiveTasks>().start()?;
    let tasks = app.state::<PackTasks>();
    let cancel = tasks.0.lock().map_err(|e| e.to_string())?.register(&job_id)?;
    let progress_app = app.clone();
    let id = job_id.clone();
    let result = tauri::async_runtime::spawn_blocking(move || {
        let _guard = guard;
        action(&cancel, &mut |progress| {
            let _ = progress_app.emit("pack-progress", serde_json::json!({"jobId":id,"current":progress.current,"total":progress.total,"entryPath":progress.entry_path}));
        })
    }).await;
    if let Ok(mut jobs) = tasks.0.lock() {
        jobs.active.remove(&job_id);
    }
    result.map_err(|e| e.to_string())?
}

#[tauri::command]
pub(crate) async fn inspect_pack_directory(
    path: String,
) -> Result<pack::PackDirectoryInfo, String> {
    tauri::async_runtime::spawn_blocking(move || {
        pack::inspect_directory(Path::new(&path)).map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}
#[tauri::command]
pub(crate) async fn verify_package(path: String) -> Result<pack::PackageVerification, String> {
    tauri::async_runtime::spawn_blocking(move || pack::verify_package(Path::new(&path)).map_err(|error| error.to_string()))
        .await.map_err(|error| error.to_string())?
}
#[tauri::command]
pub(crate) async fn analyze_package(path: String) -> Result<repkg_core::analyze::PackageAnalysis, String> {
    tauri::async_runtime::spawn_blocking(move || {
        repkg_core::analyze::analyze_package(Path::new(&path)).map_err(|error| error.to_string())
    })
    .await
    .map_err(|error| error.to_string())?
}
#[tauri::command]
pub(crate) fn cancel_pack(tasks: State<'_, PackTasks>, job_id: String) {
    if let Ok(mut jobs) = tasks.0.lock() {
        jobs.cancel(job_id);
    }
}
#[tauri::command]
pub(crate) async fn pack_tex_files(
    app: tauri::AppHandle,
    inputs: Vec<PathBuf>,
    output_dir: PathBuf,
    options: TexOptions,
    overwrite: bool,
    conflict: Option<pack::ConflictPolicy>,
    job_id: String,
) -> Result<serde_json::Value, String> {
    let options = options.convert()?;
    let conflict = conflict.unwrap_or(if overwrite { pack::ConflictPolicy::Overwrite } else { pack::ConflictPolicy::Skip });
    run(app, job_id, move |cancel, progress| {
        let report = pack::pack_media_batch(&inputs, &output_dir, &options, conflict, Some(cancel), progress).map_err(|e| e.to_string())?;
        serde_json::to_value(report).map_err(|e| e.to_string())
    }).await
}
#[tauri::command]
pub(crate) async fn pack_package_directory(
    app: tauri::AppHandle,
    input_dir: PathBuf,
    output_path: PathBuf,
    format: String,
    job_id: String,
) -> Result<pack::PackPackageReport, String> {
    if !matches!(format.as_str(), "pkg" | "mpkg") {
        return Err("Invalid format".into());
    }
    run(app, job_id, move |cancel, progress| {
        pack::pack_directory_with_hooks(
            &input_dir,
            &output_path,
            &PackPackageOptions {
                magic: Some(
                    if format == "mpkg" {
                        pack::MPKG_MAGIC
                    } else {
                        pack::PKG_MAGIC
                    }
                    .into(),
                ),
                mpkg: format == "mpkg",
            },
            Some(cancel),
            progress,
        )
        .map_err(|e| e.to_string())
    })
    .await
}
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Replacement {
    index: usize,
    source: PathBuf,
    encode: bool,
    options: TexOptions,
}
#[tauri::command]
pub(crate) async fn repack_package(
    app: tauri::AppHandle,
    source_path: PathBuf,
    version: String,
    output_path: PathBuf,
    replacements: Vec<Replacement>,
    job_id: String,
) -> Result<pack::PackPackageReport, String> {
    let replacements = replacements
        .into_iter()
        .map(|entry| {
            Ok::<_, String>((
                entry.index,
                if entry.encode {
                    EntryReplacement::EncodeTex {
                        source: entry.source,
                        options: entry.options.convert()?,
                    }
                } else {
                    EntryReplacement::RawFile(entry.source)
                },
            ))
        })
        .collect::<Result<Vec<_>, _>>()?;
    run(app, job_id, move |cancel, progress| {
        pack::repack_with_replacements(
            &RepackRequest {
                source_package: source_path,
                expected_version: version,
                output_path,
                staging_dir: None,
                replacements,
            },
            Some(cancel),
            progress,
        )
        .map_err(|e| e.to_string())
    })
    .await
}

#[derive(serde::Serialize)]
pub(crate) struct MediaFile {
    path: String,
    size: u64,
}
#[tauri::command]
pub(crate) async fn collect_pack_media(paths: Vec<PathBuf>) -> Result<Vec<MediaFile>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let mut files = Vec::new();
        let mut todo = paths;
        let mut seen = std::collections::HashSet::new();
        while let Some(path) = todo.pop() {
            let Ok(meta) = std::fs::symlink_metadata(&path) else {
                continue;
            };
            if super::repkg::is_reparse_point(&meta) {
                continue;
            }
            if meta.is_dir() {
                for entry in std::fs::read_dir(&path).map_err(|e| e.to_string())? {
                    todo.push(entry.map_err(|e| e.to_string())?.path());
                }
            } else if meta.is_file()
                && path.extension().and_then(|e| e.to_str()).is_some_and(|e| {
                    matches!(
                        e.to_lowercase().as_str(),
                        "png" | "jpg" | "jpeg" | "webp" | "bmp" | "gif" | "mp4"
                    )
                })
            {
                let path = path.canonicalize().map_err(|e| e.to_string())?;
                if seen.insert(path.clone()) {
                    files.push(MediaFile {
                        path: super::workshop_preview::clean_windows_path(&path),
                        size: meta.len(),
                    });
                }
            }
        }
        files.sort_by(|a, b| a.path.cmp(&b.path));
        Ok(files)
    })
    .await
    .map_err(|e| e.to_string())?
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cancellation_before_pack_registration_is_scoped_to_the_job() {
        let mut state = PackTaskState::default();
        state.cancel("first".into());
        state.cancel("first".into());
        let second = state.register("second").unwrap();
        assert!(!second.load(Ordering::Relaxed));
        let first = state.register("first").unwrap();
        assert!(first.load(Ordering::Relaxed));
        assert!(state.early.is_empty());
        assert!(state.register("first").is_err());
        state.cancel("second".into());
        assert!(second.load(Ordering::Relaxed));
    }
}

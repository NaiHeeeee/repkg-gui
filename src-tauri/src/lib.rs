use fs2::FileExt;
use serde::Serialize;
use sha2::{Digest, Sha256};
use std::fs;
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::Arc;
use tauri::Manager;
use tauri_plugin_opener::OpenerExt;

// 引入 RePKG 模块
mod repkg;
mod core_engine;
mod extract_preview;
use repkg::{
    cancel_extraction, collect_extract_files, extract_pkg, get_file_info, retry_extract_recovery,
    set_extraction_taskbar_progress,
};

// 引入壁纸编辑器模块
mod wallpaper_editor;
use wallpaper_editor::{find_wallpaper_engine_steamapps, import_to_wallpaper_editor};
mod window_backdrop;
mod wallpaper_background;
mod scene_host;
mod web_background;
mod pack_host;
mod extracted_index;
mod workshop_preview;
mod workshop_author;
use workshop_preview::{
    discover_workshop_paths, read_workshop_directories, resolve_workshop_preview, WorkshopLibrary,
};
mod updates;
use updates::check_latest_release;

// 使用Tauri v2的dialog插件
use tauri_plugin_dialog::DialogExt;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct BackgroundFileInfo {
    file_path: String,
    file_name: String,
    file_size: u64,
}

const LEGACY_BACKGROUND_STEM_LEN: usize = 160;

#[tauri::command]
fn get_home_dir() -> Result<String, String> {
    let home_dir = dirs::home_dir()
        .ok_or("无法获取用户主目录")?
        .to_string_lossy()
        .to_string();
    Ok(home_dir)
}

#[tauri::command]
async fn select_folder(app: tauri::AppHandle) -> Result<Option<String>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        Ok(app.dialog().file().blocking_pick_folder().map(|p| p.to_string()))
    })
    .await
    .map_err(|error| error.to_string())?
}

#[cfg(test)]
mod workshop_tests {
    use super::*;

    #[test]
    fn shell_accepts_only_known_workshop_and_release_urls() {
        for url in [
            "steam://url/CommunityFilePage/123",
            "https://steamcommunity.com/sharedfiles/filedetails/?id=123",
            "https://github.com/naiheeeee/repkg-gui/releases/latest",
            "https://github.com/naiheeeee/repkg-gui/releases/tag/v0.8.2",
        ] {
            assert!(is_allowed_shell_url(url), "{url}");
        }
        for url in [
            "file:///C:/wallpaper.png",
            r"\\server\wallpaper.png",
            "steam://run/123",
            "steam://url/CommunityFilePage/123?x=1",
            "https://steamcommunity.com.example/sharedfiles/filedetails/?id=123",
            "https://github.com/naiheeeee/repkg-gui/releases/tag/..",
        ] {
            assert!(!is_allowed_shell_url(url), "{url}");
        }
    }
}

#[tauri::command]
fn check_file_exists(path: String) -> Result<bool, String> {
    Ok(Path::new(&path).exists())
}

fn stage_settings_file(path: &Path, contents: &[u8]) -> Result<tempfile::NamedTempFile, String> {
    let directory = path.parent().ok_or("文件路径没有父目录")?;
    let mut temporary = tempfile::NamedTempFile::new_in(directory)
        .map_err(|e| format!("无法创建临时文件: {e}"))?;
    temporary
        .write_all(contents)
        .and_then(|()| temporary.as_file().sync_all())
        .map_err(|e| format!("无法写入文件: {e}"))?;
    Ok(temporary)
}

fn replace_text_file(path: &Path, contents: &str) -> Result<(), String> {
    stage_settings_file(path, contents.as_bytes())?
        .persist(path)
        .map_err(|e| format!("无法替换文件: {}", e.error))?;
    Ok(())
}

#[derive(Serialize)]
#[serde(tag = "status", rename_all = "lowercase")]
enum SettingsFile {
    Missing,
    Ready { value: serde_json::Value },
    Invalid { revision: String },
    #[serde(rename = "migration_blocked")]
    MigrationBlocked { path: PathBuf, message: String },
}

fn settings_bytes(path: &Path) -> io::Result<Option<Vec<u8>>> {
    match fs::symlink_metadata(path) {
        Ok(metadata) if metadata.is_file() => fs::read(path).map(Some),
        Ok(_) => Err(io::Error::new(io::ErrorKind::InvalidInput, "设置路径不是普通文件")),
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(None),
        Err(error) => Err(error),
    }
}

fn read_settings(path: &Path) -> io::Result<SettingsFile> {
    let Some(bytes) = settings_bytes(path)? else {
        return Ok(SettingsFile::Missing);
    };
    match serde_json::from_slice::<serde_json::Value>(&bytes) {
        Ok(value) if value.is_object() => Ok(SettingsFile::Ready { value }),
        _ => Ok(SettingsFile::Invalid { revision: format!("{:x}", Sha256::digest(bytes)) }),
    }
}

fn settings_path() -> Result<PathBuf, String> {
    Ok(application_data_dir()?.join("settings.json"))
}

fn migrate_legacy_settings(path: &Path, legacy: &Path) -> Result<(), String> {
    match fs::symlink_metadata(path) {
        Ok(_) => return Ok(()),
        Err(error) if error.kind() == io::ErrorKind::NotFound => (),
        Err(error) => return Err(format!("无法检查设置目录: {error}")),
    }
    let contents = match settings_bytes(legacy) {
        Ok(Some(contents)) => contents,
        Ok(None) => return Ok(()),
        Err(error) if error.kind() == io::ErrorKind::InvalidInput => return Ok(()),
        Err(error) => return Err(format!("无法读取旧设置: {error}")),
    };
    create_initial_settings(path, &contents)
}

fn create_initial_settings(path: &Path, contents: &[u8]) -> Result<(), String> {
    let directory = path.parent().ok_or("设置文件没有父目录")?;
    fs::create_dir_all(directory).map_err(|error| format!("无法创建设置目录: {error}"))?;
    match stage_settings_file(path, contents)?.persist_noclobber(path) {
        Ok(_) => Ok(()),
        Err(error) if error.error.kind() == io::ErrorKind::AlreadyExists => Ok(()),
        Err(error) => Err(format!("无法建立设置文件: {}", error.error)),
    }
}

fn read_settings_with_migration(
    path: &Path,
    legacy: Option<&Path>,
    use_new_settings: bool,
) -> Result<SettingsFile, String> {
    let read = || read_settings(path).map_err(|error| format!("无法读取设置: {error}"));
    let current = read()?;
    if !matches!(current, SettingsFile::Missing) {
        return Ok(current);
    }
    if use_new_settings {
        create_initial_settings(path, b"{}")?;
    } else if let Some(legacy) = legacy {
        if let Err(message) = migrate_legacy_settings(path, legacy) {
            return Ok(SettingsFile::MigrationBlocked { path: legacy.to_path_buf(), message });
        }
    }
    read()
}

#[tauri::command]
async fn read_settings_file(use_new_settings: Option<bool>) -> Result<SettingsFile, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let legacy = std::env::current_exe().ok().map(|exe| exe.with_file_name("settings.json"));
        read_settings_with_migration(&settings_path()?, legacy.as_deref(), use_new_settings.unwrap_or(false))
    }).await.map_err(|e| e.to_string())?
}

#[tauri::command]
async fn write_settings_file(
    revision: Option<String>,
    changes: serde_json::Map<String, serde_json::Value>,
    background_preferences_only: Option<bool>,
) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || {
        let path = settings_path()?;
        merge_settings(
            &path,
            revision.as_deref(),
            changes,
            background_preferences_only.unwrap_or(false),
        )
    })
    .await
    .map_err(|e| e.to_string())?
}

struct ExclusiveFileLock(fs::File);

impl ExclusiveFileLock {
    fn acquire(path: &Path) -> Result<Self, String> {
        let file = fs::OpenOptions::new()
            .create(true)
            .truncate(false)
            .read(true)
            .write(true)
            .open(path)
            .map_err(|e| format!("无法打开设置锁文件: {e}"))?;
        file.lock_exclusive()
            .map_err(|e| format!("无法锁定设置文件: {e}"))?;
        Ok(Self(file))
    }
}

impl Drop for ExclusiveFileLock {
    fn drop(&mut self) {
        let _ = FileExt::unlock(&self.0);
    }
}

fn merge_settings(
    path: &Path,
    revision: Option<&str>,
    changes: serde_json::Map<String, serde_json::Value>,
    background_preferences_only: bool,
) -> Result<(), String> {
    static SETTINGS_WRITE: std::sync::Mutex<()> = std::sync::Mutex::new(());
    let _thread_lock = SETTINGS_WRITE.lock().map_err(|e| e.to_string())?;

    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("无法创建设置目录: {e}"))?;
    }
    let _file_lock = ExclusiveFileLock::acquire(&path.with_extension("json.lock"))?;

    let mut merged = if revision.is_some() {
        serde_json::Map::new()
    } else {
        match settings_bytes(path).map_err(|e| format!("无法读取原设置: {e}"))? {
            Some(bytes) => match serde_json::from_slice::<serde_json::Value>(&bytes) {
                Ok(serde_json::Value::Object(object)) => object,
                _ => return Err(format!("SETTINGS_CORRUPT:{:x}", Sha256::digest(&bytes))),
            },
            None => serde_json::Map::new(),
        }
    };

    let replace_background = !background_preferences_only && changes.contains_key("custom-background");
    for (key, value) in changes {
        if key == "custom-background" && background_preferences_only {
            if let (
                Some(serde_json::Value::Object(existing)),
                serde_json::Value::Object(incoming),
            ) = (merged.get_mut("custom-background"), &value)
            {
                for key in ["enabled", "opacity", "soundEnabled", "volume"] {
                    if let Some(preference) = incoming.get(key) {
                        existing.insert(key.into(), preference.clone());
                    }
                }
                continue;
            }
        }
        merged.insert(key, value);
    }

    if merged
        .get("workshop-paths")
        .and_then(serde_json::Value::as_array)
        .is_some_and(|paths| paths.iter().all(serde_json::Value::is_string))
    {
        merged.remove("workshop-path");
    }

    let contents = serde_json::to_string_pretty(&merged)
        .map_err(|e| format!("无法序列化设置: {e}"))?;
    if let Some(revision) = revision {
        recover_settings(path, revision, &contents)
    } else {
        replace_text_file(path, &contents)
    }?;
    if replace_background {
        if let Some(parent) = path.parent() {
            let directory = parent.join("backgrounds");
            let keep = merged.get("custom-background").and_then(|bg| {
                let path = Path::new(bg.get("filePath")?.as_str()?);
                if path.parent() == Some(directory.as_path()) && path.is_file() {
                    return Some(path.to_owned());
                }
                let name = Path::new(bg.get("fileName")?.as_str()?);
                let size = bg.get("fileSize")?.as_u64()?;
                find_cached_background(&directory, path, name, size).ok().flatten()
            });
            wallpaper_background::cleanup(&directory, keep.as_deref());
        }
    }
    Ok(())
}

fn recover_settings(path: &Path, revision: &str, contents: &str) -> Result<(), String> {
    let check = || {
        let current = settings_bytes(path).map_err(|e| format!("无法读取原设置: {e}"))?
            .ok_or("原设置文件已移除，请重试")?;
        if format!("{:x}", Sha256::digest(&current)) != revision
            || serde_json::from_slice::<serde_json::Value>(&current).is_ok_and(|value| value.is_object()) {
            return Err("原设置文件已改变，请重试".to_string());
        }
        Ok(current)
    };
    let previous = check()?;
    let directory = path.parent().ok_or("设置文件没有父目录")?;
    let mut backup = tempfile::Builder::new().prefix("settings.json.").suffix(".bak")
        .tempfile_in(directory).map_err(|e| format!("无法创建设置备份: {e}"))?;
    backup.write_all(&previous).and_then(|()| backup.as_file().sync_all())
        .map_err(|e| format!("无法写入设置备份: {e}"))?;
    backup.keep().map_err(|e| format!("无法保留设置备份: {e}"))?;
    check()?;
    replace_text_file(path, contents)
}

#[tauri::command]
fn open_folder(path: String) -> Result<(), String> {
    #[cfg(target_os = "windows")]
    let path = path.replace('/', "\\");
    if !Path::new(&path).is_dir() {
        return Err(format!("路径不存在: {path}"));
    }

    #[cfg(target_os = "windows")]
    let mut cmd = Command::new("explorer");
    #[cfg(target_os = "macos")]
    let mut cmd = Command::new("open");
    #[cfg(target_os = "linux")]
    let mut cmd = Command::new("xdg-open");

    cmd.arg(&path)
        .spawn()
        .map_err(|e| format!("无法打开文件夹: {e}"))?;
    Ok(())
}

#[tauri::command]
fn minimize_window(window: tauri::Window) -> Result<(), String> {
    window.minimize().map_err(|e| e.to_string())
}

#[tauri::command]
fn maximize_window(window: tauri::Window) -> Result<(), String> {
    window.maximize().map_err(|e| e.to_string())
}

#[tauri::command]
fn unmaximize_window(window: tauri::Window) -> Result<(), String> {
    window.unmaximize().map_err(|e| e.to_string())
}

#[tauri::command]
async fn refresh_background_webview(window: tauri::WebviewWindow) -> Result<bool, String> {
    #[cfg(windows)]
    {
        let (sender, mut result) = tauri::async_runtime::channel(1);
        let host = window.clone();
        window
            .with_webview(move |webview| {
                let refresh = || -> Result<bool, String> {
                    if host.is_minimized().map_err(|e| e.to_string())?
                        || !host.is_visible().map_err(|e| e.to_string())?
                    {
                        return Ok(false);
                    }
                    let controller = webview.controller();
                    // Both visibility changes run on the WebView2 UI thread.
                    unsafe {
                        controller.SetIsVisible(false).map_err(|e| e.to_string())?;
                        controller.SetIsVisible(true).map_err(|e| e.to_string())?;
                    }
                    Ok(true)
                };
                let _ = sender.try_send(refresh());
            })
            .map_err(|e| e.to_string())?;
        result
            .recv()
            .await
            .ok_or_else(|| "WebView closed".to_string())?
    }
    #[cfg(not(windows))]
    {
        let _ = window;
        Ok(false)
    }
}

#[derive(Default)]
pub(crate) struct ActiveTasks(Arc<AtomicUsize>);

pub(crate) struct TaskGuard(Arc<AtomicUsize>);

impl ActiveTasks {
    pub(crate) fn start(&self) -> Result<TaskGuard, String> {
        self.0.fetch_update(Ordering::SeqCst, Ordering::SeqCst, |count| {
            (count != usize::MAX).then(|| count + 1)
        }).map_err(|_| "update_installing".to_owned())?;
        Ok(TaskGuard(Arc::clone(&self.0)))
    }

    #[cfg(windows)]
    fn begin_update(&self) -> Result<UpdateTaskGuard, String> {
        self.0.compare_exchange(0, usize::MAX, Ordering::SeqCst, Ordering::SeqCst)
            .map_err(|_| "update_active_tasks".to_owned())?;
        Ok(UpdateTaskGuard(Arc::clone(&self.0)))
    }

    pub(crate) fn is_busy(&self) -> bool {
        self.0.load(Ordering::SeqCst) > 0
    }
}

#[cfg(windows)]
struct UpdateTaskGuard(Arc<AtomicUsize>);

#[cfg(windows)]
impl Drop for UpdateTaskGuard {
    fn drop(&mut self) {
        self.0.store(0, Ordering::SeqCst);
    }
}

impl Drop for TaskGuard {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::SeqCst);
    }
}

#[tauri::command]
fn has_active_tasks(tasks: tauri::State<'_, ActiveTasks>) -> bool {
    tasks.is_busy()
}

#[tauri::command]
fn close_window(window: tauri::Window) -> Result<(), String> {
    window.close().map_err(|e| e.to_string())
}

#[tauri::command]
fn open_shell(app: tauri::AppHandle, path: String) -> Result<(), String> {
    if !is_allowed_shell_url(&path) {
        return Err("不支持的链接".into());
    }
    app.opener()
        .open_url(&path, None::<&str>)
        .map_err(|e| format!("无法打开链接: {e}"))
}

#[tauri::command]
fn open_release_notes_link(app: tauri::AppHandle, path: String) -> Result<(), String> {
    let url = reqwest::Url::parse(&path).map_err(|_| "不支持的链接".to_owned())?;
    if url.scheme() != "https" || url.host_str().is_none()
        || !url.username().is_empty() || url.password().is_some()
    {
        return Err("不支持的链接".into());
    }
    app.opener()
        .open_url(url.as_str(), None::<&str>)
        .map_err(|error| format!("无法打开链接: {error}"))
}

fn is_allowed_shell_url(path: &str) -> bool {
    const STEAM: &str = "steam://url/CommunityFilePage/";
    const COMMUNITY: &str = "https://steamcommunity.com/sharedfiles/filedetails/?id=";
    const RELEASE: &str = "https://github.com/naiheeeee/repkg-gui/releases/";
    if let Some(id) = path.strip_prefix(STEAM).or_else(|| path.strip_prefix(COMMUNITY)) {
        return !id.is_empty() && id.bytes().all(|byte| byte.is_ascii_digit());
    }
    let Some(release) = path.strip_prefix(RELEASE) else { return false };
    release == "latest" || release.strip_prefix("tag/").is_some_and(|tag| {
        !tag.is_empty() && tag != "." && tag != ".."
            && tag.bytes().all(|byte| byte.is_ascii_alphanumeric() || b"-_.~".contains(&byte))
    })
}

#[tauri::command]
fn is_window_maximized(window: tauri::Window) -> Result<bool, String> {
    window.is_maximized().map_err(|e| e.to_string())
}

fn application_data_dir() -> Result<PathBuf, String> {
    Ok(dirs::data_dir().ok_or("无法获取数据目录")?.join("repkg-gui"))
}

fn background_dir() -> Result<PathBuf, String> {
    Ok(application_data_dir()?.join("backgrounds"))
}

const BACKGROUND_IMAGES: [&str; 5] = ["jpg", "jpeg", "png", "gif", "webp"];
const BACKGROUND_VIDEOS: [&str; 4] = ["mp4", "webm", "mov", "avi"];
const BACKGROUND_IMAGE_LIMIT: u64 = repkg_core::background::LIMIT;

#[tauri::command]
async fn select_background_file(
    app: tauri::AppHandle,
) -> Result<Option<BackgroundFileInfo>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let extensions: Vec<_> = BACKGROUND_IMAGES
            .into_iter()
            .chain(BACKGROUND_VIDEOS)
            .chain(["pkg", "mpkg", "tex"])
            .collect();
        let Some(selected) = app
            .dialog()
            .file()
            .add_filter("Backgrounds", &extensions)
            .blocking_pick_file()
        else {
            return Ok(None);
        };
        let source = selected.into_path().map_err(|error| error.to_string())?;
        let ext = source
            .extension()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        if matches!(ext.as_str(), "pkg" | "mpkg") {
            let a =
                repkg_core::scene::SceneArchive::open(&source, None).map_err(|e| e.to_string())?;
            if !a.has_dynamic_features() {
                return Err("Missing scene layers".into());
            }
            return Ok(Some(scene_host::info(&a.source)));
        }
        let directory = background_dir()?;
        fs::create_dir_all(&directory).map_err(|error| format!("无法创建背景目录: {error}"))?;
        if ext == "tex" {
            if let Some(mut video) = repkg_core::browser::open_tex_video(&source).map_err(|e| e.to_string())? {
                let name = source.with_extension("mp4");
                return video.read(|input| cache_background_stream(input, &directory, &name.file_name().unwrap_or_default().to_string_lossy(), "mp4"))
                    .map_err(|e| e.to_string())?.map(Some).map_err(|e| e.to_string());
            }
            let mut input =
                std::io::BufReader::new(fs::File::open(&source).map_err(|e| e.to_string())?);
            let (extension, bytes) =
                repkg_core::browser::standalone_background_texture(&mut input).map_err(|e| e.to_string())?;
            return cache_background_stream(
                bytes.as_slice(),
                &directory,
                &format!("background.{extension}"),
                extension,
            )
            .map(Some)
            .map_err(|e| e.to_string());
        }
        cache_background_file(&source, &directory)
            .map(Some)
            .map_err(|error| format!("无法复制背景文件: {error}"))
    })
    .await
    .map_err(|error| error.to_string())?
}

fn background_file_stem(path: &Path) -> String {
    path.file_stem()
        .unwrap_or_default()
        .to_string_lossy()
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '-' || c == '_' {
                c
            } else {
                '_'
            }
        })
        .collect()
}

fn cache_background_file(source: &Path, directory: &Path) -> io::Result<BackgroundFileInfo> {
    let name = source.file_name().ok_or_else(|| {
        io::Error::new(io::ErrorKind::InvalidInput, "背景文件缺少文件名")
    })?;
    let extension = source
        .extension()
        .unwrap_or_default()
        .to_string_lossy()
        .to_ascii_lowercase();
    let image = BACKGROUND_IMAGES.contains(&extension.as_str());
    if !image && !BACKGROUND_VIDEOS.contains(&extension.as_str()) {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "不支持的背景格式"));
    }
    let input = fs::File::open(source)?;
    let metadata = input.metadata()?;
    if !metadata.is_file() || image && metadata.len() > BACKGROUND_IMAGE_LIMIT {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "背景图片文件无效或超过 64 MiB"));
    }
    cache_background_stream(input, directory, &name.to_string_lossy(), &extension)
}

fn cache_background_stream(mut input: impl Read, directory: &Path, name: &str, extension: &str) -> io::Result<BackgroundFileInfo> {
    let image = BACKGROUND_IMAGES.contains(&extension);
    if !image && !BACKGROUND_VIDEOS.contains(&extension) {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "Unsupported background format"));
    }
    let mut temporary = tempfile::NamedTempFile::new_in(directory)?;
    let mut hash = Sha256::new();
    let mut buffer = vec![0; 1024 * 1024];
    let mut file_size = 0;
    loop {
        let count = input.read(&mut buffer)?;
        if count == 0 {
            break;
        }
        file_size += count as u64;
        if image && file_size > BACKGROUND_IMAGE_LIMIT {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "背景图片超过 64 MiB"));
        }
        temporary.write_all(&buffer[..count])?;
        hash.update(&buffer[..count]);
    }

    let target_path = directory.join(format!("{:x}.{extension}", hash.finalize()));
    let already_cached = || is_background_copy(&target_path, file_size);
    if !already_cached() {
        temporary.as_file().sync_all()?;
        if let Err(error) = temporary.persist_noclobber(&target_path) {
            if error.error.kind() != io::ErrorKind::AlreadyExists || !already_cached() {
                return Err(error.error);
            }
        }
    }

    Ok(BackgroundFileInfo {
        file_path: target_path.to_string_lossy().into_owned(),
        file_name: name.to_owned(),
        file_size,
    })
}

fn is_background_copy(path: &Path, file_size: u64) -> bool {
    fs::symlink_metadata(path)
        .is_ok_and(|metadata| metadata.is_file() && metadata.len() == file_size)
}

fn background_digest(path: &Path) -> Option<&str> {
    path.file_stem()?
        .to_str()?
        .rsplit('_')
        .next()
        .filter(|digest| digest.len() == 64 && digest.bytes().all(|b| b.is_ascii_hexdigit()))
}

#[tauri::command]
async fn resolve_background_file(
    file_path: String,
    file_name: String,
    file_size: Option<u64>,
) -> Result<Option<String>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let path = Path::new(&file_path);
        let directory = background_dir()?;
        if fs::symlink_metadata(path).is_ok_and(|meta| meta.is_file())
            && directory.canonicalize().is_ok_and(|root| {
                path.canonicalize().is_ok_and(|file| file.parent() == Some(root.as_path()))
            })
        {
            return Ok(Some(file_path));
        }
        let Some(file_size) = file_size else { return Ok(None) };
        find_cached_background(&directory, path, Path::new(&file_name), file_size)
            .map(|path| path.map(|path| path.to_string_lossy().into_owned()))
            .map_err(|error| format!("无法查找背景文件: {error}"))
    }).await.map_err(|error| error.to_string())?
}

fn find_cached_background(
    directory: &Path,
    previous_path: &Path,
    original_name: &Path,
    file_size: u64,
) -> io::Result<Option<PathBuf>> {
    let Some(extension) = original_name.extension().and_then(|ext| ext.to_str()) else {
        return Ok(None);
    };
    let stem = background_file_stem(original_name);
    let short_stem = &stem[..stem.len().min(LEGACY_BACKGROUND_STEM_LEN)];
    let previous_digest = background_digest(previous_path);
    if let Some(digest) = previous_digest {
        let cached = directory.join(format!("{digest}.{}", extension.to_ascii_lowercase()));
        if is_background_copy(&cached, file_size) {
            return Ok(Some(cached));
        }
    }
    let entries = match fs::read_dir(directory) {
        Ok(entries) => entries,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(None),
        Err(error) => return Err(error),
    };
    let mut found = None;
    for entry in entries {
        let entry = entry?;
        let path = entry.path();
        if !path.extension().and_then(|ext| ext.to_str())
            .is_some_and(|ext| ext.eq_ignore_ascii_case(extension))
        {
            continue;
        }
        let matches_name = if let Some(digest) = previous_digest {
            background_digest(&path) == Some(digest)
        } else {
            let filename = path.file_stem().unwrap_or_default().to_string_lossy();
            filename.rsplit_once('_').is_some_and(|(prefix, suffix)| {
                if background_digest(&path).is_some() {
                    prefix == short_stem
                } else {
                    prefix == stem && suffix.len() == 13 && suffix.bytes().all(|b| b.is_ascii_digit())
                }
            })
        };
        if matches_name && is_background_copy(&path, file_size) {
            if previous_digest.is_some() {
                return Ok(Some(path));
            }
            if found.is_some() {
                return Ok(None);
            }
            found = Some(path);
        }
    }
    Ok(found)
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .manage(WorkshopLibrary::default())
        .manage(scene_host::SceneHost::default())
        .manage(ActiveTasks::default())
        .manage(web_background::WebBackground::default())
        .manage(pack_host::PackTasks::default())
        .setup(|app| {
            #[cfg(windows)]
            if let Some(window) = app.get_webview_window("main") {
                window_backdrop::install_resize_paint_guard(&window);
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                if window.state::<ActiveTasks>().is_busy() {
                    api.prevent_close();
                }
            }
        })
        .register_asynchronous_uri_scheme_protocol("workshop-preview", |context, request, responder| {
            let library = context.app_handle().state::<WorkshopLibrary>();
            if context.webview_label() == "main" {
                if request.uri().path().starts_with("/scene-") {
                    let host = context.app_handle().state::<scene_host::SceneHost>().inner().clone();
                    tauri::async_runtime::spawn_blocking(move || responder.respond(scene_host::serve(&host, request)));
                    return;
                }
                if request.uri().path().starts_with("/resource-") || request.uri().path().starts_with("/tex-preview-") {
                    tauri::async_runtime::spawn_blocking(move || {
                        responder.respond(extract_preview::serve_media(request));
                    });
                    return;
                }
                if let Some(item) = library.backgrounds.video(&library, request.uri().path()) {
                    tauri::async_runtime::spawn_blocking(move || {
                        responder.respond(wallpaper_background::serve(item, request));
                    });
                    return;
                }
            }
            let preview = (context.webview_label() == "main")
                .then(|| request.uri().path().strip_prefix('/').and_then(|key| library.lookup(key)))
                .flatten();
            tauri::async_runtime::spawn_blocking(move || {
                responder.respond(workshop_preview::serve(preview, request));
            });
        })
        .register_asynchronous_uri_scheme_protocol("web-background", |context, request, responder| {
            let host = context.app_handle().state::<web_background::WebBackground>().inner().clone();
            if context.webview_label() == "main" {
                tauri::async_runtime::spawn_blocking(move || responder.respond(web_background::serve(&host, request)));
            } else {
                responder.respond(tauri::http::Response::builder().status(404).body(Vec::new()).unwrap());
            }
        })
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_dialog::init())
        .invoke_handler(tauri::generate_handler![
            get_home_dir,
            read_settings_file,
            write_settings_file,
            select_folder,
            discover_workshop_paths,
            read_workshop_directories,
            extracted_index::read_extracted_index,
            extracted_index::record_extracted_wallpaper,
            resolve_workshop_preview,
            workshop_author::resolve_workshop_author,
            check_file_exists,
            open_folder,
            open_shell,
            open_release_notes_link,
            check_latest_release,
            updates::package::download_update_package,
            updates::package::cancel_update_download,
            updates::package::install_downloaded_update,
            minimize_window,
            maximize_window,
            unmaximize_window,
            refresh_background_webview,
            window_backdrop::set_window_backdrop,
            window_backdrop::get_system_theme_dark,
            has_active_tasks,
            close_window,
            is_window_maximized,
            extract_pkg,
            cancel_extraction,
            set_extraction_taskbar_progress,
            retry_extract_recovery,
            collect_extract_files,
            extract_preview::render_extract_preview,
            extract_preview::open_tex_preview,
            extract_preview::close_tex_preview,
            extract_preview::list_resources,
            extract_preview::open_resource_media,
            extract_preview::close_resource_media,
            extract_preview::preview_resource,
            get_file_info,
            import_to_wallpaper_editor,
            find_wallpaper_engine_steamapps,
            resolve_background_file,
            scene_host::open_dynamic_scene,
            scene_host::close_dynamic_scene,
            web_background::open_web_background,
            web_background::close_web_background,
            wallpaper_background::inspect_background,
            wallpaper_background::cache_wallpaper_background,
            wallpaper_background::cache_resource_background,
            select_background_file,
            pack_host::inspect_pack_directory,
            pack_host::verify_package,
            pack_host::analyze_package,
            pack_host::collect_pack_media,
            pack_host::pack_tex_files,
            pack_host::pack_package_directory,
            pack_host::repack_package,
            pack_host::cancel_pack,
        ])
        .run(tauri::generate_context!())
        .expect("error while running tauri application");
}

#[cfg(test)]
mod settings_tests {
    use super::*;

    #[cfg(windows)]
    #[test]
    fn locked_legacy_settings_can_be_retried_or_bypassed_explicitly() {
        use std::os::windows::fs::OpenOptionsExt;

        let temporary = tempfile::tempdir().unwrap();
        let legacy = temporary.path().join("settings.json");
        let path = temporary.path().join("fresh/settings.json");
        let retry = temporary.path().join("retry/settings.json");
        let original = r#"{"theme":"dark"}"#;
        fs::write(&legacy, original).unwrap();
        let lock = fs::OpenOptions::new().read(true).share_mode(0).open(&legacy).unwrap();
        let read = |path, use_new| read_settings_with_migration(path, Some(&legacy), use_new).unwrap();
        assert!(matches!(read(&path, false), SettingsFile::MigrationBlocked { .. }));
        assert!(matches!(read(&retry, false), SettingsFile::MigrationBlocked { .. }));
        assert!(!path.exists());
        assert!(matches!(read(&path, true), SettingsFile::Ready { .. }));
        let changes = serde_json::json!({ "theme": "light" });
        merge_settings(&path, None, changes.as_object().unwrap().clone(), false).unwrap();
        assert!(matches!(read(&path, false), SettingsFile::Ready { value } if value == changes));
        drop(lock);
        assert!(matches!(read(&retry, false), SettingsFile::Ready { value } if value["theme"] == "dark"));
        assert_eq!(fs::read_to_string(legacy).unwrap(), original);
    }

    #[test]
    fn merge_settings_removes_legacy_workshop_path_only_with_a_string_array() {
        use serde_json::json;

        let temporary = tempfile::tempdir().unwrap();
        let path = temporary.path().join("settings.json");
        for (paths, remove_legacy) in [
            (None, false),
            (Some(json!(["D:/new-library"])), true),
            (Some(json!([])), true),
            (Some(json!(["D:/new-library", 42])), false),
            (Some(json!("D:/new-library")), false),
        ] {
            let mut expected = json!({
                "workshop-path": "D:/old-library",
                "other-version-setting": {"enabled": true},
            });
            if let Some(paths) = paths {
                expected["workshop-paths"] = paths;
            }
            fs::write(&path, expected.to_string()).unwrap();

            let change = json!({"theme": "dark"});
            merge_settings(&path, None, change.as_object().unwrap().clone(), false).unwrap();
            expected["theme"] = json!("dark");
            if remove_legacy {
                expected.as_object_mut().unwrap().remove("workshop-path");
            }
            let SettingsFile::Ready { value } = read_settings(&path).unwrap() else {
                panic!("merged settings could not be read");
            };
            assert_eq!(value, expected);
        }

        fs::write(&path, r#"{"workshop-path":"D:/old-library","other-version-setting":true}"#).unwrap();
        let change = json!({"workshop-paths": []});
        merge_settings(&path, None, change.as_object().unwrap().clone(), false).unwrap();
        let SettingsFile::Ready { value } = read_settings(&path).unwrap() else {
            panic!("merged settings could not be read");
        };
        assert_eq!(value, json!({"workshop-paths": [], "other-version-setting": true}));
    }

    #[test]
    fn legacy_settings_are_copied_once_and_recovered_in_the_fixed_directory() {
        let temporary = tempfile::tempdir().unwrap();
        let legacy = temporary.path().join("settings.json");
        let directory = temporary.path().join("data");
        let path = directory.join("settings.json");
        let broken = b"{\"theme\":\"\xff\"}";
        fs::write(&legacy, broken).unwrap();
        migrate_legacy_settings(&path, &legacy).unwrap();
        let SettingsFile::Invalid { revision } = read_settings(&path).unwrap() else {
            panic!("legacy settings were not copied verbatim");
        };

        let changes = serde_json::json!({ "theme": "dark" });
        merge_settings(&path, Some(&revision), changes.as_object().unwrap().clone(), false).unwrap();
        migrate_legacy_settings(&path, &legacy).unwrap();
        let SettingsFile::Ready { value } = read_settings(&path).unwrap() else {
            panic!("migration replaced the repaired settings");
        };
        assert_eq!(value, changes);
        assert_eq!(fs::read(legacy).unwrap(), broken);
        assert!(directory.join("settings.json.lock").is_file());
        let backup = fs::read_dir(directory).unwrap().flatten()
            .find(|entry| entry.path().extension().is_some_and(|ext| ext == "bak"))
            .unwrap();
        assert_eq!(fs::read(backup.path()).unwrap(), broken);
    }

    #[test]
    fn recovery_preserves_corrupt_settings_and_refuses_to_replace_changed_content() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("settings.json");
        let broken = b"{\"theme\":\"\xff\"}";
        fs::write(&path, broken).unwrap();
        let SettingsFile::Invalid { revision } = read_settings(&path).unwrap() else {
            panic!("invalid UTF-8 settings were accepted");
        };
        let repaired = r#"{"theme":"dark"}"#;
        assert!(recover_settings(&path, "stale contents", repaired).is_err());
        assert_eq!(fs::read_dir(dir.path()).unwrap().count(), 1);

        recover_settings(&path, &revision, repaired).unwrap();
        assert_eq!(fs::read_to_string(&path).unwrap(), repaired);
        let backup = fs::read_dir(dir.path()).unwrap().flatten()
            .find(|entry| entry.path().extension().is_some_and(|ext| ext == "bak"))
            .unwrap();
        assert_eq!(fs::read(backup.path()).unwrap(), broken);
        assert!(recover_settings(&path, &revision, "{}").is_err());
        assert_eq!(fs::read_to_string(path).unwrap(), repaired);
    }

    #[test]
    fn settings_file_can_be_replaced_without_leaving_temporary_files() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("settings.json");
        let contents = r#"{"overwrite-files":true}"#;
        fs::write(&path, r#"{"overwrite-files":false,"only-images":false}"#).unwrap();

        replace_text_file(&path, contents).unwrap();

        assert_eq!(fs::read_to_string(&path).unwrap(), contents);
        assert_eq!(fs::read_dir(directory.path()).unwrap().count(), 1);
    }

    #[test]
    fn incremental_settings_write_merges_and_reads_back_cleanly() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("settings.json");
        let initial = serde_json::json!({
            "theme": "light",
            "custom-background": { "enabled": true, "url": "https://example.com/bg.jpg", "opacity": 0.4 }
        });
        merge_settings(
            &path,
            None,
            initial.as_object().unwrap().clone(),
            false,
        )
        .unwrap();

        let partial = serde_json::json!({
            "language": "en-US",
            "custom-background": { "enabled": false, "url": null, "opacity": 0.9, "soundEnabled": true, "volume": 0.35 }
        });
        merge_settings(
            &path,
            None,
            partial.as_object().unwrap().clone(),
            true,
        )
        .unwrap();

        let SettingsFile::Ready { value } = read_settings(&path).unwrap() else {
            panic!("expected ready settings file");
        };
        assert_eq!(value["theme"], "light");
        assert_eq!(value["language"], "en-US");
        assert_eq!(value["custom-background"]["enabled"], false);
        assert_eq!(value["custom-background"]["opacity"], 0.9);
        assert_eq!(value["custom-background"]["soundEnabled"], true);
        assert_eq!(value["custom-background"]["volume"], 0.35);
        assert_eq!(value["custom-background"]["url"], "https://example.com/bg.jpg");
    }

    #[test]
    fn independent_writers_merge_fields_under_the_file_lock() {
        let temp = tempfile::tempdir().unwrap();
        let path = temp.path().join("settings.json");
        fs::write(&path, br#"{"custom-background":{"url":"new.jpg","opacity":0.1}}"#).unwrap();
        let start = std::sync::Barrier::new(2);
        std::thread::scope(|scope| {
            for change in [
                serde_json::json!({"theme":"dark"}),
                serde_json::json!({"custom-background":{"url":"stale.jpg","opacity":0.8}}),
            ] {
                let (path, start) = (&path, &start);
                scope.spawn(move || {
                    start.wait();
                    merge_settings(path, None, change.as_object().unwrap().clone(), true).unwrap();
                });
            }
        });
        let SettingsFile::Ready { value } = read_settings(&path).unwrap() else {
            panic!("expected ready settings file");
        };
        assert_eq!(value["theme"], "dark");
        assert_eq!(value["custom-background"]["url"], "new.jpg");
        assert_eq!(value["custom-background"]["opacity"], 0.8);
    }

    #[test]
    fn opacity_patch_preserves_enabled_state_set_by_another_instance() {
        let temp = tempfile::tempdir().unwrap();
        let path = temp.path().join("settings.json");
        fs::write(
            &path,
            br#"{"custom-background":{"enabled":false,"opacity":0.3,"url":"https://example.com/bg.jpg"}}"#,
        )
        .unwrap();

        let opacity_patch = serde_json::json!({
            "custom-background": { "opacity": 0.85 }
        });
        merge_settings(&path, None, opacity_patch.as_object().unwrap().clone(), true).unwrap();

        let SettingsFile::Ready { value } = read_settings(&path).unwrap() else {
            panic!("expected ready settings file");
        };
        assert_eq!(value["custom-background"]["enabled"], false);
        assert_eq!(value["custom-background"]["opacity"], 0.85);
        assert_eq!(value["custom-background"]["url"], "https://example.com/bg.jpg");
    }

    #[test]
    fn missing_legacy_background_recovers_only_a_unique_matching_copy() {
        let temporary = tempfile::tempdir().unwrap();
        let directory = temporary.path();
        let previous = directory.join("__-5K_1795238025744.mp4");
        let original_name = Path::new("春日-5K.mp4");
        let matching = directory.join("__-5K_1795242946300.mp4");
        fs::write(&matching, b"media").unwrap();
        fs::write(directory.join("__-5K_1795252946300.mp4"), b"wrong size").unwrap();
        fs::write(directory.join("unrelated_1795262946300.mp4"), b"media").unwrap();
        fs::write(directory.join("__-5K_1795242946300.webm"), b"media").unwrap();

        assert_eq!(
            find_cached_background(directory, &previous, original_name, 5).unwrap(),
            Some(matching)
        );

        fs::write(directory.join("__-5K_1795272946300.mp4"), b"other").unwrap();
        assert!(find_cached_background(directory, &previous, original_name, 5).unwrap().is_none());
    }

    #[test]
    fn caching_reuses_identical_files_and_keeps_previous_versions() {
        let temporary = tempfile::tempdir().unwrap();
        let source = temporary.path().join("春日-5K.mp4");
        let directory = temporary.path().join("backgrounds");
        fs::create_dir(&directory).unwrap();
        fs::write(&source, b"first").unwrap();
        let first = cache_background_file(&source, &directory).unwrap();
        let renamed = temporary.path().join("renamed.MP4");
        fs::copy(&source, &renamed).unwrap();
        let repeated = cache_background_file(&renamed, &directory).unwrap();
        assert_eq!(first.file_path, repeated.file_path);
        assert_eq!(repeated.file_name, "renamed.MP4");
        let filename = Path::new(&first.file_path).file_name().unwrap().to_str().unwrap();
        assert_eq!(filename, format!("{:x}.mp4", Sha256::digest(b"first")));

        fs::write(&source, b"other").unwrap();
        let edited = cache_background_file(&source, &directory).unwrap();
        assert_ne!(first.file_path, edited.file_path);
        assert_eq!(fs::read(&first.file_path).unwrap(), b"first");
        assert_eq!(fs::read(&edited.file_path).unwrap(), b"other");
        assert_eq!(fs::read_dir(&directory).unwrap().count(), 2);

        let missing = temporary.path().join(format!("__-5K_{filename}"));
        assert_eq!(
            find_cached_background(&directory, &missing, &source, 5).unwrap(),
            Some(PathBuf::from(first.file_path))
        );
    }

    #[test]
    fn background_cache_checks_supported_formats_and_image_size() {
        let directory = tempfile::tempdir().unwrap();
        let cache = directory.path().join("cache");
        fs::create_dir(&cache).unwrap();
        let unsupported = directory.path().join("not-a-background.txt");
        fs::write(&unsupported, b"fixture").unwrap();
        assert!(cache_background_file(&unsupported, &cache).is_err());
        assert!(cache_background_stream(b"fixture".as_slice(), &cache, "unknown.tga", "tga").is_err());
        let too_large = std::io::repeat(0).take(BACKGROUND_IMAGE_LIMIT + 1);
        assert!(cache_background_stream(too_large, &cache, "large.gif", "gif").is_err());
        let image = directory.path().join("large.png");
        fs::File::create(&image).unwrap().set_len(BACKGROUND_IMAGE_LIMIT + 1).unwrap();
        assert!(cache_background_file(&image, &cache).is_err());
        assert_eq!(fs::read_dir(&cache).unwrap().count(), 0);
        fs::write(&image, b"small fixture").unwrap();
        let cached = cache_background_file(&image, &cache).unwrap();
        assert_eq!(fs::read(cached.file_path).unwrap(), b"small fixture");
    }

    #[test]
    fn active_tasks_tracks_concurrent_guards_and_resets_on_drop() {
        let tasks = ActiveTasks::default();
        assert!(!tasks.is_busy());
        {
            let _first = tasks.start().unwrap();
            assert!(tasks.is_busy());
            #[cfg(windows)]
            assert!(tasks.begin_update().is_err());
            {
                let _second = tasks.start().unwrap();
                assert!(tasks.is_busy());
            }
            assert!(tasks.is_busy());
        }
        assert!(!tasks.is_busy());
    }

    #[cfg(windows)]
    #[test]
    fn update_install_gate_blocks_new_extraction_until_released() {
        let tasks = ActiveTasks::default();
        let update = tasks.begin_update().unwrap();
        assert!(tasks.start().is_err());
        assert!(tasks.begin_update().is_err());
        drop(update);
        assert!(tasks.start().is_ok());
    }
}

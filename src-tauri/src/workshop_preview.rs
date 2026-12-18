use serde::Serialize;
use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use tauri::http::{header, Method, Request, Response, StatusCode};

#[derive(Serialize)]
struct WorkshopFolder {
    key: String,
    name: String,
    path: String,
    #[serde(rename = "workshopId")]
    workshop_id: Option<String>,
    modified: Option<chrono::DateTime<chrono::Utc>>,
    project: Option<WorkshopProject>,
}

#[derive(Serialize)]
struct WorkshopProject {
    title: Option<String>,
    contentrating: Option<String>,
}

#[derive(Default)]
pub(crate) struct WorkshopLibrary {
    pub(crate) backgrounds: crate::wallpaper_background::Selection,
    next_request: AtomicU64,
    scan: Mutex<WorkshopScan>,
}

#[derive(Default)]
struct WorkshopScan {
    generation: u64,
    request: u64,
    entries: Vec<Arc<PreviewEntry>>,
}

pub(crate) struct PreviewEntry {
    pub(crate) folder: PathBuf,
    media: OnceLock<Option<PreviewFile>>,
}

#[cfg(test)]
impl PreviewEntry {
    pub(super) fn fixture(folder: PathBuf) -> Self {
        Self { folder, media: OnceLock::new() }
    }
}

struct PreviewFile {
    path: PathBuf,
    mime: &'static str,
}

#[derive(Serialize)]
pub(crate) struct WorkshopListing {
    generation: u64,
    folders: Vec<WorkshopFolder>,
    errors: Vec<WorkshopPathError>,
}

#[derive(Serialize)]
struct WorkshopPathError {
    path: String,
    message: String,
}

struct WorkshopScanResult {
    folders: Vec<WorkshopFolder>,
    entries: Vec<Arc<PreviewEntry>>,
    errors: Vec<WorkshopPathError>,
}

impl WorkshopLibrary {
    pub(crate) fn lookup(&self, key: &str) -> Option<Arc<PreviewEntry>> {
        let (generation, index) = key.split_once('-')?;
        let scan = self.scan.lock().unwrap_or_else(|error| error.into_inner());
        if generation.parse::<u64>().ok()? != scan.generation {
            return None;
        }
        scan.entries.get(index.parse::<usize>().ok()?).cloned()
    }

    pub(super) fn publish(&self, request: u64, entries: Vec<Arc<PreviewEntry>>) -> Result<u64, String> {
        let mut scan = self.scan.lock().map_err(|error| error.to_string())?;
        if request < scan.request {
            return Err("壁纸目录扫描已更新".into());
        }
        scan.request = request;
        scan.generation += 1;
        scan.entries = entries;
        Ok(scan.generation)
    }
}

pub(crate) fn clean_windows_path(path: &Path) -> String {
    let raw = path.to_string_lossy();
    #[cfg(windows)]
    let cleaned = if let Some(rest) = raw.strip_prefix(r"\\?\UNC\") {
        format!(r"\\{rest}")
    } else if let Some(rest) = raw.strip_prefix(r"\\?\") {
        rest.to_string()
    } else {
        raw.into_owned()
    };
    #[cfg(not(windows))]
    let cleaned = raw.into_owned();
    #[cfg(windows)]
    let cleaned = cleaned.replace('/', r"\");
    cleaned
}

fn path_dedupe_key(path: &Path) -> String {
    let cleaned = clean_windows_path(path);
    #[cfg(windows)]
    {
        cleaned.to_lowercase()
    }
    #[cfg(not(windows))]
    {
        cleaned
    }
}

pub(crate) fn parse_libraryfolders_vdf(contents: &str) -> Vec<PathBuf> {
    let mut paths = Vec::new();
    for line in contents.lines() {
        let trimmed = line.trim();
        let mut tokens = Vec::new();
        let mut chars = trimmed.chars();
        while let Some(ch) = chars.next() {
            if ch != '"' {
                continue;
            }
            let mut token = String::new();
            while let Some(inner) = chars.next() {
                if inner == '\\' {
                    if let Some(escaped) = chars.next() {
                        token.push(escaped);
                    }
                } else if inner == '"' {
                    break;
                } else {
                    token.push(inner);
                }
            }
            tokens.push(token);
            if tokens.len() >= 2 {
                break;
            }
        }
        if tokens.len() == 2 && tokens[0].eq_ignore_ascii_case("path") {
            let value = tokens[1].trim();
            if !value.is_empty() {
                paths.push(PathBuf::from(value));
            }
        }
    }
    paths
}

fn steam_root_from_candidate(candidate: &Path) -> PathBuf {
    let mut current = candidate.to_path_buf();
    for ancestor in candidate.ancestors() {
        if ancestor
            .file_name()
            .and_then(|n| n.to_str())
            .is_some_and(|n| n.eq_ignore_ascii_case("steamapps"))
        {
            if let Some(parent) = ancestor.parent() {
                current = parent.to_path_buf();
            }
            break;
        }
    }
    current
}

#[cfg(windows)]
fn local_steam_drives() -> Vec<u8> {
    use windows_sys::Win32::Storage::FileSystem::{GetDriveTypeW, GetLogicalDrives};
    use windows_sys::Win32::System::WindowsProgramming::{DRIVE_FIXED, DRIVE_REMOVABLE};

    let mounted = unsafe { GetLogicalDrives() };
    (b'A'..=b'Z').filter(|&letter| {
        if mounted & (1 << (letter - b'A')) == 0 {
            return false;
        }
        let root = [u16::from(letter), b':' as u16, b'\\' as u16, 0];
        matches!(unsafe { GetDriveTypeW(root.as_ptr()) }, DRIVE_FIXED | DRIVE_REMOVABLE)
    }).collect()
}

#[cfg(windows)]
fn on_local_drive(path: &Path, drives: &[u8]) -> bool {
    use std::path::{Component, Prefix};
    matches!(path.components().next(), Some(Component::Prefix(prefix))
        if matches!(prefix.kind(), Prefix::Disk(letter) | Prefix::VerbatimDisk(letter)
            if drives.contains(&letter.to_ascii_uppercase())))
}

#[cfg(all(test, windows))]
#[test]
fn automatic_discovery_uses_only_selected_local_drives() {
    let drives = b"CE";
    assert!(on_local_drive(Path::new(r"\\?\C:\Games\Steam"), drives));
    assert!(on_local_drive(Path::new(r"e:\SteamLibrary"), drives));
    assert!(!on_local_drive(Path::new(r"Z:\SteamLibrary"), drives));
    assert!(!on_local_drive(Path::new(r"\\nas\SteamLibrary"), drives));
    let roots = common_steam_roots(drives);
    assert!(roots.contains(&PathBuf::from(r"E:\SteamLibrary")));
    assert!(roots.iter().all(|path| on_local_drive(path, drives)));
}

#[cfg(windows)]
fn common_steam_roots(drives: &[u8]) -> Vec<PathBuf> {
    let mut roots = Vec::new();
    let subdirs = [
        r"Program Files (x86)\Steam",
        r"Program Files\Steam",
        "Steam",
        "SteamLibrary",
        r"Games\Steam",
        r"Game\Steam",
        r"Games\SteamLibrary",
        r"Game\SteamLibrary",
    ];
    for drive in drives.iter().copied().map(char::from) {
        let root = PathBuf::from(format!(r"{drive}:\"));
        for sub in subdirs {
            roots.push(root.join(sub));
        }
    }
    roots
}

#[cfg(test)]
#[test]
fn custom_steam_root_is_used_before_common_paths_and_resolves_its_vdf_library() {
    let root = tempfile::tempdir().unwrap();
    let registered = root.path().join("custom/install");
    let library = root.path().join("another-library");
    let fallback = root.path().join("Steam");
    let workshop = library.join("steamapps/workshop/content/431960");
    fs::create_dir_all(registered.join("steamapps")).unwrap();
    fs::create_dir_all(&workshop).unwrap();
    fs::create_dir_all(&fallback).unwrap();
    let escaped = library.to_string_lossy().replace('\\', "\\\\");
    fs::write(registered.join("steamapps/libraryfolders.vdf"), format!("\"path\" \"{escaped}\"")).unwrap();

    let roots = discover_steam_libraries_at_roots([registered.clone(), fallback.clone()], |_| true);
    assert_eq!(
        roots,
        [registered, library, fallback].map(|path| path.canonicalize().unwrap())
    );
    assert_eq!(resolve_workshop_dir(&roots[1]), Some(workshop.canonicalize().unwrap()));
}

#[cfg(windows)]
fn registered_steam_roots() -> Vec<PathBuf> {
    use std::ffi::OsString;
    use std::os::windows::ffi::OsStringExt;
    use std::ptr::null_mut;
    use windows_sys::Win32::System::Registry::{
        RegGetValueW, HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE, RRF_RT_REG_EXPAND_SZ,
        RRF_RT_REG_SZ, RRF_SUBKEY_WOW6432KEY, RRF_SUBKEY_WOW6464KEY,
    };

    let wide = |value: &str| value.encode_utf16().chain([0]).collect::<Vec<_>>();
    let key = wide(r"Software\Valve\Steam");
    [
        (HKEY_CURRENT_USER, "SteamPath", 0),
        (HKEY_LOCAL_MACHINE, "InstallPath", RRF_SUBKEY_WOW6432KEY),
        (HKEY_LOCAL_MACHINE, "InstallPath", RRF_SUBKEY_WOW6464KEY),
    ]
    .into_iter()
    .filter_map(|(hive, name, view)| {
        let name = wide(name);
        let flags = RRF_RT_REG_SZ | RRF_RT_REG_EXPAND_SZ | view;
        let mut byte_count = 0;
        if unsafe {
            RegGetValueW(hive, key.as_ptr(), name.as_ptr(), flags, null_mut(), null_mut(), &mut byte_count)
        } != 0 || byte_count == 0 || byte_count > 65_536 || byte_count % 2 != 0
        {
            return None;
        }
        let mut buffer = vec![0u16; (byte_count / 2) as usize];
        if unsafe {
            RegGetValueW(hive, key.as_ptr(), name.as_ptr(), flags, null_mut(), buffer.as_mut_ptr().cast(), &mut byte_count)
        } != 0 {
            return None;
        }
        let end = buffer.iter().position(|&unit| unit == 0)?;
        let path = PathBuf::from(OsString::from_wide(&buffer[..end]));
        path.is_absolute().then_some(path)
    })
    .collect()
}

pub(crate) fn discover_steam_libraries(candidates: &[String]) -> Vec<PathBuf> {
    let manual = candidates
        .iter()
        .map(|s| s.trim())
        .filter(|s| !s.is_empty())
        .map(|s| steam_root_from_candidate(Path::new(s)));
    #[cfg(windows)]
    {
        let drives = local_steam_drives();
        let registered = registered_steam_roots().into_iter().filter(|path| on_local_drive(path, &drives));
        discover_steam_libraries_at_roots(registered.chain(manual).chain(common_steam_roots(&drives)),
            |path| on_local_drive(path, &drives))
    }
    #[cfg(not(windows))]
    discover_steam_libraries_at_roots(manual, |_| true)
}

fn discover_steam_libraries_at_roots(
    roots: impl IntoIterator<Item = PathBuf>,
    allow_vdf_library: impl Fn(&Path) -> bool,
) -> Vec<PathBuf> {
    let mut seen = HashSet::new();
    let mut seen_roots = HashSet::new();
    let mut libraries = Vec::new();
    let mut push_library = |candidate: PathBuf| {
        if let Ok(canonical) = candidate.canonicalize() {
            if canonical.is_dir() && seen.insert(path_dedupe_key(&canonical)) {
                libraries.push(canonical);
            }
        }
    };

    for root in roots {
        if !seen_roots.insert(path_dedupe_key(&root)) {
            continue;
        }
        push_library(root.clone());
        for rel in [
            Path::new("steamapps").join("libraryfolders.vdf"),
            Path::new("config").join("libraryfolders.vdf"),
        ] {
            if let Ok(contents) = fs::read_to_string(root.join(rel)) {
                for lib in parse_libraryfolders_vdf(&contents) {
                    if allow_vdf_library(&lib) {
                        push_library(lib);
                    }
                }
            }
        }
    }
    libraries
}

const WORKSHOP_CONTENT_SUFFIX: &str = "workshop/content/431960";

pub(crate) fn resolve_workshop_dir(candidate: &Path) -> Option<PathBuf> {
    let suffix = Path::new(WORKSHOP_CONTENT_SUFFIX);
    if Path::new(&path_dedupe_key(candidate)).ends_with(suffix) && candidate.is_dir() {
        return candidate.canonicalize().ok();
    }
    for joined in [
        candidate.join("steamapps").join(suffix),
        candidate.join(suffix),
    ] {
        if joined.is_dir() {
            return joined.canonicalize().ok();
        }
    }
    None
}

#[tauri::command]
pub(crate) async fn discover_workshop_paths(
    candidates: Vec<String>,
) -> Result<Vec<String>, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let mut seen = HashSet::new();
        let mut result = Vec::new();
        let mut push_if_valid = |dir: PathBuf| {
            if let Some(resolved) = resolve_workshop_dir(&dir) {
                if seen.insert(path_dedupe_key(&resolved)) {
                    result.push(clean_windows_path(&resolved));
                }
            }
        };
        for raw in &candidates {
            let trimmed = raw.trim();
            if !trimmed.is_empty() {
                push_if_valid(PathBuf::from(trimmed));
            }
        }
        for lib in discover_steam_libraries(&candidates) {
            push_if_valid(lib);
        }
        Ok(result)
    })
    .await
    .map_err(|error| error.to_string())?
}

fn parse_workshop_id(value: &str) -> Option<String> {
    let value = value.trim().trim_start_matches('0');
    (!value.is_empty() && value.bytes().all(|byte| byte.is_ascii_digit())).then(|| value.to_owned())
}

fn workshop_id_from_url(value: &str) -> Option<String> {
    let url = tauri::Url::parse(value.trim()).ok()?;
    let path = url.path().trim_end_matches('/');
    match (url.scheme(), url.host_str()) {
        ("steam", Some(host))
            if host.eq_ignore_ascii_case("url") && url.query().is_none() && url.fragment().is_none() =>
        {
            let (page, id) = path.rsplit_once('/')?;
            page.eq_ignore_ascii_case("/CommunityFilePage")
                .then(|| parse_workshop_id(id))
                .flatten()
        }
        ("http" | "https", Some("steamcommunity.com"))
            if path.eq_ignore_ascii_case("/sharedfiles/filedetails") =>
        {
            url.query_pairs()
                .find(|(key, _)| key.eq_ignore_ascii_case("id"))
                .and_then(|(_, id)| parse_workshop_id(&id))
        }
        _ => None,
    }
}

const MAX_PROJECT_BYTES: u64 = 4 * 1024 * 1024;

fn read_project_metadata(path: &Path) -> Option<serde_json::Value> {
    let file = File::open(path).ok()?;
    let metadata = file.metadata().ok()?;
    if !metadata.is_file() || metadata.len() > MAX_PROJECT_BYTES {
        return None;
    }
    let mut bytes = Vec::new();
    file.take(MAX_PROJECT_BYTES + 1).read_to_end(&mut bytes).ok()?;
    if bytes.len() as u64 > MAX_PROJECT_BYTES {
        return None;
    }
    serde_json::from_slice(&bytes).ok()
}

fn scan_workshop(path: &Path) -> Result<Vec<(WorkshopFolder, PathBuf)>, String> {
    let mut folders = Vec::new();
    let entries = fs::read_dir(path).map_err(|error| error.to_string())?;
    let steam_workshop = Path::new(&path_dedupe_key(path))
        .ends_with(Path::new("steamapps").join(WORKSHOP_CONTENT_SUFFIX));
    for entry in entries.flatten() {
        let Ok(metadata) = entry.metadata() else {
            continue;
        };
        if !metadata.is_dir() || !entry.path().join("scene.pkg").is_file() {
            continue;
        }
        let Ok(folder) = entry.path().canonicalize() else {
            continue;
        };
        if folder.parent() != Some(path) {
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        let data = read_project_metadata(&folder.join("project.json"));
        let field = |key: &str| data.as_ref()?.get(key)?.as_str();
        let workshop_id = (if steam_workshop {
            parse_workshop_id(&name)
        } else {
            None
        })
        .or_else(|| field("workshopurl").and_then(workshop_id_from_url))
        .or_else(|| {
            let id = data.as_ref()?.get("workshopid")?;
            if let Some(value) = id.as_str() {
                parse_workshop_id(value)
            } else {
                id.as_u64().filter(|id| *id != 0).map(|id| id.to_string())
            }
        });
        let path = clean_windows_path(&folder);
        let key = match &workshop_id {
            Some(id) if steam_workshop => format!("workshop:{id}"),
            _ => format!("path:{path}"),
        };
        folders.push((
            WorkshopFolder {
                key,
                name,
                path,
                workshop_id,
                modified: metadata.modified().ok().map(chrono::DateTime::from),
                project: data.as_ref().map(|_| WorkshopProject {
                    title: field("title").map(str::to_owned),
                    contentrating: field("contentrating").map(str::to_owned),
                }),
            },
            folder,
        ));
    }
    Ok(folders)
}

fn is_steam_workshop_ancestor(path: &Path) -> bool {
    let normalized = path_dedupe_key(path);
    let normalized_path = Path::new(&normalized);
    if [
        PathBuf::from("steamapps"),
        Path::new("steamapps").join("workshop"),
        Path::new("steamapps").join("workshop").join("content"),
        Path::new("steamapps").join(WORKSHOP_CONTENT_SUFFIX),
    ]
    .iter()
    .any(|suffix| normalized_path.ends_with(suffix))
    {
        return true;
    }
    path.join("steamapps").is_dir() || path.join("libraryfolders.vdf").is_file()
}

fn scan_multiple_workshops(paths: &[String]) -> WorkshopScanResult {
    let mut seen_roots = HashSet::new();
    let mut by_key: HashMap<String, (WorkshopFolder, PathBuf)> = HashMap::new();
    let mut errors = Vec::new();

    for raw in paths {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            continue;
        }
        let mut report_error = |message| errors.push(WorkshopPathError {
            path: trimmed.to_owned(),
            message,
        });
        let candidate = Path::new(trimmed);
        let target = match resolve_workshop_dir(candidate) {
            Some(resolved) => resolved,
            None if is_steam_workshop_ancestor(candidate) => {
                report_error("未找到创意工坊目录".into());
                continue;
            }
            None => PathBuf::from(trimmed),
        };
        let root = match target.canonicalize() {
            Ok(root) if root.is_dir() => root,
            Ok(_) => {
                report_error("路径不是目录".into());
                continue;
            }
            Err(error) => {
                report_error(error.to_string());
                continue;
            }
        };
        if !seen_roots.insert(path_dedupe_key(&root)) {
            continue;
        }
        match scan_workshop(&root) {
            Ok(folders) => {
                for (folder, full) in folders {
                    let replace = match by_key.get(&folder.key) {
                        None => true,
                        Some((existing, _)) => folder.modified > existing.modified,
                    };
                    if replace {
                        by_key.insert(folder.key.clone(), (folder, full));
                    }
                }
            }
            Err(error) => report_error(error),
        }
    }

    let mut folders = Vec::with_capacity(by_key.len());
    let mut entries = Vec::with_capacity(by_key.len());
    for (folder, full) in by_key.into_values() {
        folders.push(folder);
        entries.push(Arc::new(PreviewEntry {
            folder: full,
            media: OnceLock::new(),
        }));
    }
    WorkshopScanResult { folders, entries, errors }
}

#[tauri::command]
pub(crate) async fn read_workshop_directories(
    app: tauri::AppHandle,
    paths: Vec<String>,
) -> Result<WorkshopListing, String> {
    use tauri::Manager;
    let library = app.state::<WorkshopLibrary>();
    let request = library.next_request.fetch_add(1, Ordering::Relaxed) + 1;
    let WorkshopScanResult { folders, entries, errors } = tauri::async_runtime::spawn_blocking(move || {
        scan_multiple_workshops(&paths)
    })
    .await
    .map_err(|error| error.to_string())?;

    let generation = library.publish(request, entries)?;
    Ok(WorkshopListing {
        generation,
        folders,
        errors,
    })
}

const MAX_PREVIEW_CHUNK_BYTES: u64 = 1024 * 1024;
const MAX_FULL_PREVIEW_BYTES: u64 = 8 * 1024 * 1024;

const PREVIEW_TYPES: [(&str, &str); 6] = [
    ("jpg", "image/jpeg"),
    ("jpeg", "image/jpeg"),
    ("png", "image/png"),
    ("gif", "image/gif"),
    ("mp4", "video/mp4"),
    ("webm", "video/webm"),
];

fn find_workshop_preview(folder: &Path) -> Option<PreviewFile> {
    if folder.canonicalize().ok()? != folder || !folder.join("scene.pkg").is_file() {
        return None;
    }
    let preview = |candidate: PathBuf| {
        let ext = candidate.extension()?.to_str()?;
        let (_, mime) = PREVIEW_TYPES
            .iter()
            .find(|(valid, _)| ext.eq_ignore_ascii_case(valid))?;
        let path = candidate.canonicalize().ok()?;
        let metadata = fs::metadata(&path).ok()?;
        if !path.starts_with(folder) || !metadata.is_file() {
            return None;
        }
        if !mime.starts_with("video/") && metadata.len() > MAX_FULL_PREVIEW_BYTES {
            return None;
        }
        Some(PreviewFile { path, mime })
    };
    PREVIEW_TYPES
        .iter()
        .map(|(ext, _)| folder.join(format!("preview.{ext}")))
        .find_map(preview)
        .or_else(|| {
            [folder.to_path_buf(), folder.join("assets")]
                .into_iter()
                .filter_map(|directory| fs::read_dir(directory).ok())
                .flatten()
                .filter_map(Result::ok)
                .map(|entry| entry.path())
                .find_map(preview)
        })
}

#[tauri::command]
pub(crate) async fn resolve_workshop_preview(
    library: tauri::State<'_, WorkshopLibrary>,
    key: String,
) -> Result<Option<bool>, String> {
    let Some(entry) = library.lookup(&key) else {
        return Ok(None);
    };
    tauri::async_runtime::spawn_blocking(move || {
        entry
            .media
            .get_or_init(|| find_workshop_preview(&entry.folder))
            .as_ref()
            .map(|media| media.mime.starts_with("video/"))
    })
    .await
    .map_err(|error| error.to_string())
}

pub(crate) fn serve(
    entry: Option<Arc<PreviewEntry>>,
    request: Request<Vec<u8>>,
) -> Response<Vec<u8>> {
    let respond = |status| Response::builder().status(status).body(Vec::new()).unwrap();
    if request.method() != Method::GET && request.method() != Method::HEAD {
        return respond(StatusCode::METHOD_NOT_ALLOWED);
    }
    let Some(entry) = entry else {
        return respond(StatusCode::NOT_FOUND);
    };
    let Some(media) = entry.media.get().and_then(Option::as_ref) else {
        return respond(StatusCode::NOT_FOUND);
    };
    if !media
        .path
        .canonicalize()
        .is_ok_and(|path| path == media.path)
    {
        return respond(StatusCode::NOT_FOUND);
    }
    let Ok(file) = File::open(&media.path) else {
        return respond(StatusCode::NOT_FOUND);
    };
    let Ok(metadata) = file.metadata() else {
        return respond(StatusCode::NOT_FOUND);
    };
    if !metadata.is_file() {
        return respond(StatusCode::NOT_FOUND);
    }
    let size = metadata.len();
    serve_media(request, file, size, media.mime)
}

pub(crate) fn serve_media(request: Request<Vec<u8>>, mut file: impl Read + Seek, size: u64, mime: &str) -> Response<Vec<u8>> {
    let respond = |status| Response::builder().status(status).body(Vec::new()).unwrap();
    if request.method() != Method::GET && request.method() != Method::HEAD {
        return respond(StatusCode::METHOD_NOT_ALLOWED);
    }
    let mut response = Response::builder()
        .header(header::CONTENT_TYPE, mime)
        .header(header::ACCEPT_RANGES, "bytes")
        .header(header::CACHE_CONTROL, "no-store")
        .header("X-Content-Type-Options", "nosniff");
    let mut length = size;
    let head = request.method() == Method::HEAD;
    if !head {
        if let Some(range) = request.headers().get(header::RANGE) {
            let ranges = range
                .to_str()
                .ok()
                .and_then(|range| http_range::HttpRange::parse(range, size).ok());
            let Some([range]) = ranges
                .as_deref()
                .filter(|ranges| ranges.iter().all(|range| range.length > 0))
            else {
                return response
                    .status(StatusCode::RANGE_NOT_SATISFIABLE)
                    .header(header::CONTENT_RANGE, format!("bytes */{size}"))
                    .body(Vec::new())
                    .unwrap();
            };
            length = range.length.min(MAX_PREVIEW_CHUNK_BYTES);
            if file.seek(SeekFrom::Start(range.start)).is_err() {
                return respond(StatusCode::INTERNAL_SERVER_ERROR);
            }
            response = response.status(StatusCode::PARTIAL_CONTENT).header(
                header::CONTENT_RANGE,
                format!("bytes {}-{}/{size}", range.start, range.start + length - 1),
            );
        } else if size > MAX_FULL_PREVIEW_BYTES {
            return respond(StatusCode::PAYLOAD_TOO_LARGE);
        }
    }
    let mut body = Vec::new();
    if !head && (file.take(length).read_to_end(&mut body).is_err() || body.len() as u64 != length) {
        return respond(StatusCode::INTERNAL_SERVER_ERROR);
    }
    response
        .header(header::CONTENT_LENGTH, length)
        .body(body)
        .unwrap()
}

#[cfg(test)]
#[test]
fn scan_keeps_scene_metadata_and_preview_requires_a_media_file() {
    let root = tempfile::tempdir().unwrap();
    let wallpaper = root.path().join("123");
    let assets = wallpaper.join("assets");
    fs::create_dir_all(assets.join("nested.webm")).unwrap();
    fs::create_dir(wallpaper.join("preview.png")).unwrap();
    fs::create_dir(root.path().join("other")).unwrap();
    fs::write(wallpaper.join("scene.pkg"), b"scene").unwrap();
    fs::write(wallpaper.join("mp4"), b"not a preview").unwrap();
    fs::write(
        wallpaper.join("project.json"),
        br#"{"title":"Scene","contentrating":7}"#,
    )
    .unwrap();

    let canonical = root.path().canonicalize().unwrap();
    let wallpaper = canonical.join("123");
    let mut results = scan_workshop(&canonical).unwrap();
    assert_eq!(results.len(), 1);
    let (result, _) = results.pop().unwrap();
    assert_eq!(result.name, "123");
    assert!(result.workshop_id.is_none());
    assert!(result.modified.is_some());
    let project = result.project.unwrap();
    assert_eq!(project.title.as_deref(), Some("Scene"));
    assert!(project.contentrating.is_none());
    assert!(find_workshop_preview(&wallpaper).is_none());

    let preview = wallpaper.join("assets").join("wallpaper.WEBM");
    fs::write(&preview, b"preview").unwrap();
    assert_eq!(find_workshop_preview(&wallpaper).unwrap().path, preview);
}

#[cfg(test)]
#[test]
fn preview_keys_expire_and_registered_media_supports_byte_ranges() {
    let root = tempfile::tempdir().unwrap();
    let folder = root.path().canonicalize().unwrap();
    fs::write(folder.join("scene.pkg"), b"scene").unwrap();
    fs::write(folder.join("preview.webm"), b"0123456789").unwrap();
    let entry = Arc::new(PreviewEntry {
        folder,
        media: OnceLock::new(),
    });
    entry
        .media
        .get_or_init(|| find_workshop_preview(&entry.folder));
    let library = WorkshopLibrary::default();
    assert_eq!(library.publish(1, Vec::new()).unwrap(), 1);
    assert_eq!(library.publish(3, vec![entry]).unwrap(), 2);
    assert!(library.publish(2, Vec::new()).is_err());
    assert!(library.lookup("1-0").is_none());
    assert!(library.lookup("2-1").is_none());
    assert!(library.lookup("../preview.webm").is_none());
    let response = serve(
        library.lookup("2-0"),
        Request::builder()
            .header(header::RANGE, "bytes=2-5")
            .body(Vec::new())
            .unwrap(),
    );
    assert_eq!(response.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(response.headers()[header::CONTENT_RANGE], "bytes 2-5/10");
    assert_eq!(response.body(), b"2345");
    assert_eq!(library.publish(4, Vec::new()).unwrap(), 3);
    assert!(library.lookup("2-0").is_none());
}

#[cfg(test)]
#[test]
fn parses_libraryfolders_vdf_and_scans_multiple_workshop_directories() {
    let vdf = r#"
"libraryfolders"
{
	"0"
	{
		"path"		"C:\\Program Files (x86)\\Steam"
	}
	"1"
	{
		"path"		"E:\\Game\\Steam"
	}
}
"#;
    let parsed = parse_libraryfolders_vdf(vdf);
    assert_eq!(
        parsed,
        vec![
            PathBuf::from(r"C:\Program Files (x86)\Steam"),
            PathBuf::from(r"E:\Game\Steam"),
        ]
    );

    let root = tempfile::tempdir().unwrap();
    let lib_a = root.path().join("lib-a").join("steamapps/workshop/content/431960");
    let lib_b = root.path().join("lib-b").join("steamapps/workshop/content/431960");
    fs::create_dir_all(lib_a.join("100")).unwrap();
    fs::create_dir_all(lib_b.join("200")).unwrap();
    fs::write(lib_a.join("100").join("scene.pkg"), b"a").unwrap();
    fs::write(lib_b.join("200").join("scene.pkg"), b"b").unwrap();

    let WorkshopScanResult { folders, entries, errors } = scan_multiple_workshops(&[
        lib_a.to_string_lossy().into_owned(),
        root.path().join("lib-b").to_string_lossy().into_owned(),
    ]);
    assert!(errors.is_empty());
    assert_eq!(folders.len(), 2);
    assert_eq!(entries.len(), 2);
    for folder in &folders {
        assert!(!folder.path.starts_with(r"\\?\"));
        #[cfg(windows)]
        assert!(!folder.path.contains('/'));
    }
}

#[cfg(test)]
#[test]
fn merges_confirmed_workshop_copies_and_keeps_same_named_local_wallpapers() {
    let root = tempfile::tempdir().unwrap();
    let steam = root.path().join("steamapps/workshop/content/431960");
    let steam_dup = root.path().join("other-lib/steamapps/workshop/content/431960");
    let local_a = root.path().join("local-a");
    let local_b = root.path().join("local-b");
    let copy_a = local_a.join("variant-a");
    let copy_b = local_b.join("variant-b");
    for folder in [
        steam.join("123"),
        steam_dup.join("123"),
        local_a.join("scene"),
        local_b.join("scene"),
        local_a.join("123"),
        copy_a.clone(),
        copy_b.clone(),
    ] {
        fs::create_dir_all(&folder).unwrap();
        fs::write(folder.join("scene.pkg"), b"scene").unwrap();
    }
    fs::write(copy_b.join("scene.pkg"), b"modified-local-scene").unwrap();
    for copy in [&copy_a, &copy_b] {
        fs::write(
            copy.join("project.json"),
            br#"{"workshopurl":"https://steamcommunity.com/sharedfiles/filedetails/?id=123"}"#,
        )
        .unwrap();
    }
    assert_eq!(
        workshop_id_from_url("steam://url/CommunityFilePage/123").as_deref(),
        Some("123")
    );

    let paths = [&steam, &steam_dup, &local_a, &local_b].map(|path| path.to_string_lossy().into_owned());
    let WorkshopScanResult { folders, entries, errors } = scan_multiple_workshops(&paths);
    assert!(errors.is_empty());
    assert_eq!(folders.len(), 6);
    for (folder, entry) in folders.iter().zip(&entries) {
        assert_eq!(folder.path, clean_windows_path(&entry.folder));
    }
    let namesakes: HashSet<_> = folders
        .iter()
        .filter(|folder| folder.name == "scene")
        .map(|folder| &folder.key)
        .collect();
    assert_eq!(namesakes.len(), 2);
    assert!(folders
        .iter()
        .any(|folder| folder.name == "123" && folder.workshop_id.is_none()));
    let workshop: Vec<_> = folders
        .iter()
        .filter(|folder| folder.workshop_id.as_deref() == Some("123"))
        .collect();
    assert_eq!(workshop.len(), 3);
    assert_eq!(
        workshop.iter().filter(|folder| folder.key == "workshop:123").count(),
        1
    );
    assert!(workshop.iter().any(|folder| folder.name == "variant-a" && folder.key.starts_with("path:")));
    assert!(workshop.iter().any(|folder| folder.name == "variant-b" && folder.key.starts_with("path:")));
}

#[cfg(test)]
#[test]
fn oversized_project_keeps_the_wallpaper_and_other_metadata() {
    let root = tempfile::tempdir().unwrap();
    for name in ["large", "normal"] {
        let dir = root.path().join(name);
        fs::create_dir(&dir).unwrap();
        fs::write(dir.join("scene.pkg"), []).unwrap();
        let mut json = br#"{"title":"Scene"}"#.to_vec();
        if name == "large" {
            json.resize(MAX_PROJECT_BYTES as usize + 1, b' ');
        }
        fs::write(dir.join("project.json"), json).unwrap();
    }
    let folders = scan_workshop(&root.path().canonicalize().unwrap()).unwrap();
    assert_eq!(folders.len(), 2);
    for (folder, _) in folders {
        assert_eq!(folder.project.and_then(|p| p.title).as_deref(),
            if folder.name == "normal" { Some("Scene") } else { None });
    }
}

#[cfg(test)]
#[test]
fn empty_steam_root_without_workshop_dir_errors_while_empty_custom_dir_succeeds() {
    let root = tempfile::tempdir().unwrap();
    let steam_root = root.path().join("Steam");
    fs::create_dir_all(steam_root.join("steamapps")).unwrap();
    let result = scan_multiple_workshops(&[steam_root.to_string_lossy().into_owned()]);
    assert_eq!(result.errors.len(), 1);
    assert_eq!(result.errors[0].message, "未找到创意工坊目录");

    let custom_dir = root
        .path()
        .join("steamapps/common/wallpaper_engine/projects/myprojects");
    fs::create_dir_all(&custom_dir).unwrap();
    let result = scan_multiple_workshops(&[custom_dir.to_string_lossy().into_owned()]);
    assert!(result.folders.is_empty());
    assert!(result.errors.is_empty());
}

#[cfg(test)]
#[test]
fn batch_scan_returns_failed_paths_alongside_empty_or_populated_libraries() {
    let root = tempfile::tempdir().unwrap();
    let available = root.path().join("available");
    let offline = root.path().join("offline");
    fs::create_dir(&available).unwrap();
    let paths = [&available, &offline].map(|path| path.to_string_lossy().into_owned());
    let empty = scan_multiple_workshops(&paths);
    assert!(empty.folders.is_empty());
    assert_eq!(empty.errors.len(), 1);
    assert_eq!(empty.errors[0].path, paths[1]);

    let scene = available.join("scene");
    fs::create_dir(&scene).unwrap();
    fs::write(scene.join("scene.pkg"), b"scene").unwrap();
    let partial = scan_multiple_workshops(&paths);
    assert_eq!(partial.folders.len(), 1);
    assert_eq!(partial.entries.len(), 1);
    assert_eq!(partial.errors.len(), 1);
    assert_eq!(partial.errors[0].path, paths[1]);
}

#[cfg(all(test, windows))]
#[test]
fn scans_workshop_directory_with_windows_case_variants() {
    let root = tempfile::tempdir().unwrap();
    let actual = root.path().join("steamapps/workshop/content/431960");
    let wallpaper = actual.join("42");
    fs::create_dir_all(&wallpaper).unwrap();
    fs::write(wallpaper.join("scene.pkg"), b"scene").unwrap();

    let alternate = root.path().join("SteamApps/WORKSHOP/CONTENT/431960");
    assert_eq!(
        resolve_workshop_dir(&alternate),
        Some(actual.canonicalize().unwrap())
    );
    let candidates = [&alternate, &actual].map(|path| path.to_string_lossy().into_owned());
    let WorkshopScanResult { folders, entries, errors } = scan_multiple_workshops(&candidates);
    assert!(errors.is_empty());
    assert_eq!(folders.len(), 1);
    assert_eq!(entries.len(), 1);
    assert_eq!(folders[0].key, "workshop:42");
}

#[cfg(test)]
#[test]
fn oversized_image_is_skipped_and_large_video_requires_range_requests() {
    let root = tempfile::tempdir().unwrap();
    let folder = root.path().canonicalize().unwrap();
    fs::write(folder.join("scene.pkg"), b"scene").unwrap();

    let big_image = folder.join("preview.png");
    let file = File::create(&big_image).unwrap();
    file.set_len(MAX_FULL_PREVIEW_BYTES + 1).unwrap();
    assert!(find_workshop_preview(&folder).is_none());
    fs::remove_file(&big_image).unwrap();

    let big_video = folder.join("preview.mp4");
    let video_file = File::create(&big_video).unwrap();
    let video_size = MAX_FULL_PREVIEW_BYTES + 16;
    video_file.set_len(video_size).unwrap();
    let entry = Arc::new(PreviewEntry {
        folder: folder.clone(),
        media: OnceLock::new(),
    });
    assert!(entry
        .media
        .get_or_init(|| find_workshop_preview(&entry.folder))
        .is_some());

    let library = WorkshopLibrary::default();
    let gen_id = library.publish(1, vec![entry]).unwrap();
    let key = format!("{gen_id}-0");

    let full_get = serve(library.lookup(&key), Request::builder().body(Vec::new()).unwrap());
    assert_eq!(full_get.status(), StatusCode::PAYLOAD_TOO_LARGE);

    let head = serve(
        library.lookup(&key),
        Request::builder()
            .method(Method::HEAD)
            .body(Vec::new())
            .unwrap(),
    );
    assert_eq!(head.status(), StatusCode::OK);
    assert_eq!(
        head.headers()[header::CONTENT_LENGTH],
        video_size.to_string()
    );

    let ranged = serve(
        library.lookup(&key),
        Request::builder()
            .header(header::RANGE, "bytes=0-")
            .body(Vec::new())
            .unwrap(),
    );
    assert_eq!(ranged.status(), StatusCode::PARTIAL_CONTENT);
    assert_eq!(ranged.body().len() as u64, MAX_PREVIEW_CHUNK_BYTES);
}

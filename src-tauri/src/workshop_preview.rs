use serde::{Deserialize, Serialize};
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
    #[serde(rename = "pkgSize")]
    pkg_size: Option<u64>,
    #[serde(rename = "sizeBytes")]
    size_bytes: Option<u64>,
}

#[derive(Serialize)]
struct WorkshopProject {
    title: Option<String>,
    contentrating: Option<String>,
    #[serde(rename = "type")]
    wallpaper_type: Option<String>,
    tags: Vec<String>,
    author: Option<String>,
    category: Option<String>,
    description: Option<String>,
    file: Option<String>,
    version: Option<String>,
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
    thumbnail: Option<Vec<u8>>,
}

#[derive(Serialize)]
pub(crate) struct WorkshopListing {
    #[serde(rename = "myProjectPaths")]
    my_project_paths: Vec<String>,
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
            if let Some(resolved) = resolve_workshop_dir(&dir).or_else(|| {
                (dir.file_name().is_some_and(|name| name.eq_ignore_ascii_case("myprojects")) && dir.is_dir()).then(|| dir.canonicalize().ok()).flatten()
            }) {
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
            let projects = lib.join("steamapps/common/wallpaper_engine/projects/myprojects");
            push_if_valid(lib);
            if projects.is_dir() { push_if_valid(projects); }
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

#[derive(Clone, Debug, PartialEq, Eq, Deserialize, Serialize)]
struct FileStamp {
    size: u64,
    modified: std::time::SystemTime,
}

impl FileStamp {
    fn read(path: &Path) -> Option<Self> {
        let metadata = fs::metadata(path).ok()?;
        if !metadata.is_file() { return None; }
        Some(Self { size: metadata.len(), modified: metadata.modified().ok()? })
    }
}

#[derive(Deserialize, Serialize)]
struct CachedProject {
    stamp: FileStamp,
    data: serde_json::Value,
}

#[derive(Default)]
struct ProjectCache {
    previous: HashMap<PathBuf, CachedProject>,
    current: HashMap<PathBuf, CachedProject>,
    dirty: bool,
}

impl ProjectCache {
    fn load(path: &Path) -> Self {
        let previous = File::open(path).ok().and_then(|file| {
            let mut bytes = Vec::new();
            file.take(64 * 1024 * 1024 + 1).read_to_end(&mut bytes).ok()?;
            if bytes.len() > 64 * 1024 * 1024 { return None; }
            serde_json::from_slice(&bytes).ok()
        }).unwrap_or_default();
        Self { previous, current: HashMap::new(), dirty: false }
    }

    fn read(&mut self, path: &Path) -> Option<serde_json::Value> {
        let stamp = FileStamp::read(path)?;
        if stamp.size > MAX_PROJECT_BYTES { return None; }
        if let Some(entry) = self.current.get(path) {
            if entry.stamp == stamp { return Some(entry.data.clone()); }
        }
        let entry = match self.previous.remove(path) {
            Some(entry) if entry.stamp == stamp => entry,
            _ => {
                self.dirty = true;
                let source = read_project_metadata(path)?;
                if FileStamp::read(path).as_ref() != Some(&stamp) { return None; }
                // The library only needs these fields; omit large custom-property trees.
                let mut data = serde_json::Map::new();
                for key in ["title", "contentrating", "type", "tags", "author", "creator", "category", "description", "file", "version", "workshopurl", "workshopid"] {
                    if let Some(value) = source.get(key) { data.insert(key.to_owned(), value.clone()); }
                }
                if !source.is_object() { return None; }
                CachedProject { stamp, data: data.into() }
            }
        };
        let data = entry.data.clone();
        self.current.insert(path.to_path_buf(), entry);
        Some(data)
    }

    fn save(&self, path: &Path) {
        if !self.dirty && self.previous.is_empty() { return; }
        if path.parent().is_none_or(|parent| fs::create_dir_all(parent).is_err()) { return; }
        if let Ok(contents) = serde_json::to_string(&self.current) {
            if contents.len() <= 64 * 1024 * 1024 {
                let _ = crate::replace_text_file(path, &contents);
            }
        }
    }
}

#[test]
fn project_cache_round_trips_and_invalidates_changed_metadata() {
    let directory = tempfile::tempdir().unwrap();
    let project = directory.path().join("project.json");
    let cache_file = directory.path().join("cache.json");
    fs::write(&project, br#"{"title":"first","type":"scene","general":{"large":"discard"}}"#).unwrap();
    let mut cache = ProjectCache::load(&cache_file);
    assert_eq!(cache.read(&project).unwrap()["title"], "first");
    assert!(cache.current[&project].data.get("general").is_none());
    cache.save(&cache_file);
    let mut cache = ProjectCache::load(&cache_file);
    assert_eq!(cache.read(&project).unwrap()["title"], "first");
    assert!(!cache.dirty);
    fs::write(&project, br#"{"title":"second and changed","type":"video"}"#).unwrap();
    assert_eq!(cache.read(&project).unwrap()["title"], "second and changed");
    assert!(cache.dirty);
    cache.save(&cache_file);
    fs::write(&cache_file, b"broken").unwrap();
    assert_eq!(ProjectCache::load(&cache_file).read(&project).unwrap()["type"], "video");
}

#[test]
fn real_library_cache_regression() {
    let Some(root) = std::env::var_os("REPKG_TEST_WORKSHOP_ROOT") else { return; };
    let root = PathBuf::from(root).canonicalize().unwrap();
    let temp = tempfile::tempdir().unwrap();
    let path = temp.path().join("cache.json");
    let start = std::time::Instant::now();
    let mut first = ProjectCache::default();
    let cold = scan_workshop_cached(&root, &mut first).unwrap();
    first.save(&path);
    let cold_time = start.elapsed();
    let start = std::time::Instant::now();
    let mut second = ProjectCache::load(&path);
    let warm = scan_workshop_cached(&root, &mut second).unwrap();
    let warm_time = start.elapsed();
    let public_metadata = |rows: Vec<(WorkshopFolder, PathBuf)>| {
        let mut entries: Vec<_> = rows.into_iter().map(|(item, _)| (item.key.clone(), serde_json::to_value(item).unwrap())).collect();
        entries.sort_by(|a, b| a.0.cmp(&b.0));
        entries
    };
    assert!(!second.dirty);
    let count = cold.len();
    assert_eq!(public_metadata(cold), public_metadata(warm));
    eprintln!("workshop entries={count} cold_ms={} warm_ms={}", cold_time.as_millis(), warm_time.as_millis());
}

pub(crate) fn read_project_metadata(path: &Path) -> Option<serde_json::Value> {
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
    serde_json::from_slice(bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes)).ok()
}

fn folder_size(root: &Path) -> Option<u64> {
    let mut total = 0u64;
    let mut directories = vec![root.to_path_buf()];
    while let Some(directory) = directories.pop() {
        for entry in fs::read_dir(directory).ok()? {
            let entry = entry.ok()?;
            let metadata = fs::symlink_metadata(entry.path()).ok()?;
            if crate::repkg::is_reparse_point(&metadata) { continue; }
            if metadata.is_dir() { directories.push(entry.path()); }
            else if metadata.is_file() { total = total.checked_add(metadata.len())?; }
        }
    }
    Some(total)
}

#[cfg(test)]
fn scan_workshop(path: &Path) -> Result<Vec<(WorkshopFolder, PathBuf)>, String> {
    scan_workshop_cached(path, &mut ProjectCache::default())
}

fn scan_workshop_cached(path: &Path, cache: &mut ProjectCache) -> Result<Vec<(WorkshopFolder, PathBuf)>, String> {
    let mut folders = Vec::new();
    let entries = fs::read_dir(path).map_err(|error| error.to_string())?;
    let steam_workshop = Path::new(&path_dedupe_key(path))
        .ends_with(Path::new("steamapps").join(WORKSHOP_CONTENT_SUFFIX));
    for entry in entries.flatten() {
        let Ok(metadata) = entry.metadata() else {
            continue;
        };
        if !metadata.is_dir() {
            continue;
        }
        let Ok(folder) = entry.path().canonicalize() else {
            continue;
        };
        if folder.parent() != Some(path) {
            continue;
        }
        let name = entry.file_name().to_string_lossy().into_owned();
        let data = cache.read(&folder.join("project.json"));
        let pkg_size = fs::metadata(folder.join("scene.pkg")).ok()
            .filter(|metadata| metadata.is_file()).map(|metadata| metadata.len());
        if pkg_size.is_none() && data.as_ref().is_none_or(|value| !value.is_object()) {
            continue;
        }
        let field = |key: &str| data.as_ref()?.get(key)?.as_str();
        // Assets have category metadata instead of a wallpaper type.
        if field("type").is_some_and(|kind| kind.eq_ignore_ascii_case("asset") || kind.eq_ignore_ascii_case("assets"))
            || (field("type").is_none() && pkg_size.is_none() && field("category").is_some()) {
            continue;
        }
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
                pkg_size,
                size_bytes: pkg_size.or_else(|| folder_size(&folder)),
                project: data.as_ref().map(|_| WorkshopProject {
                    title: field("title").map(str::to_owned),
                    contentrating: field("contentrating").map(str::to_owned),
                    wallpaper_type: field("type").map(str::to_lowercase).or_else(|| pkg_size.map(|_| "scene".into())),
                    author: field("author").filter(|name| !name.trim().is_empty()).or_else(|| field("creator").filter(|name| !name.trim().is_empty())).map(str::to_owned),
                    category: field("category").map(str::to_owned),
                    description: field("description").map(str::to_owned),
                    file: field("file").map(str::to_owned),
                    version: data.as_ref().and_then(|v| v.get("version")).map(|v| v.as_str().map(str::to_owned).unwrap_or_else(|| v.to_string())),
                    tags: data.as_ref().and_then(|value| value.get("tags")?.as_array())
                        .into_iter().flatten().filter_map(|tag| tag.as_str().map(str::to_owned)).collect(),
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

#[cfg(test)]
fn scan_multiple_workshops(paths: &[String]) -> WorkshopScanResult {
    scan_multiple_workshops_cached(paths, &mut ProjectCache::default())
}

fn scan_multiple_workshops_cached(paths: &[String], cache: &mut ProjectCache) -> WorkshopScanResult {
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
        match scan_workshop_cached(&root, cache) {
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
    let (WorkshopScanResult { folders, entries, errors }, my_project_paths) = tauri::async_runtime::spawn_blocking(move || {
        let mut scan_paths = paths.clone();
        const MYPROJECTS: &str = "common/wallpaper_engine/projects/myprojects";
        let mut libraries = Vec::new();
        for candidate in &paths {
            let path = Path::new(candidate);
            if let Some(steamapps) = path.ancestors().find(|p| p.file_name().is_some_and(|n| n.eq_ignore_ascii_case("steamapps"))) {
                libraries.push(steamapps.to_path_buf());
            } else if path.join("steamapps").is_dir() {
                libraries.push(path.join("steamapps"));
            }
        }
        libraries.extend(discover_steam_libraries(&paths).into_iter().map(|path| path.join("steamapps")));
        let mut my_project_paths = Vec::new();
        let mut seen_project_paths = HashSet::new();
        for projects in libraries.into_iter().map(|steamapps| steamapps.join(MYPROJECTS))
            .chain(paths.iter().map(PathBuf::from).filter(|path| path.file_name().is_some_and(|name| name.eq_ignore_ascii_case("myprojects")))) {
            if let Ok(projects) = projects.canonicalize() {
                if projects.is_dir() && seen_project_paths.insert(path_dedupe_key(&projects)) {
                    let path = clean_windows_path(&projects);
                    scan_paths.push(path.clone());
                    my_project_paths.push(path);
                }
            }
        }
        static CACHE_LOCK: Mutex<()> = Mutex::new(());
        let _guard = CACHE_LOCK.lock().unwrap_or_else(|error| error.into_inner());
        let cache_path = crate::application_data_dir().ok().map(|path| path.join("workshop-metadata-v1.json"));
        let mut cache = cache_path.as_deref().map(ProjectCache::load).unwrap_or_default();
        let result = scan_multiple_workshops_cached(&scan_paths, &mut cache);
        if let Some(path) = cache_path { cache.save(&path); }
        (result, my_project_paths)
    })
    .await
    .map_err(|error| error.to_string())?;

    let generation = library.publish(request, entries)?;
    Ok(WorkshopListing {
        my_project_paths,
        generation,
        folders,
        errors,
    })
}

const MAX_PREVIEW_CHUNK_BYTES: u64 = 1024 * 1024;
const MAX_FULL_PREVIEW_BYTES: u64 = 8 * 1024 * 1024;
const COVER_THUMBNAIL_EDGE: u32 = 768;
const MAX_COVER_DISPLAY_EDGE: u32 = 1024;
const MAX_COVER_DISPLAY_BYTES: u64 = 2 * 1024 * 1024;
const MAX_COVER_SOURCE_BYTES: u64 = 64 * 1024 * 1024;

const PREVIEW_TYPES: [(&str, &str); 6] = [
    ("jpg", "image/jpeg"),
    ("jpeg", "image/jpeg"),
    ("png", "image/png"),
    ("gif", "image/gif"),
    ("mp4", "video/mp4"),
    ("webm", "video/webm"),
];

fn cached_large_cover(path: &Path, stamp: &FileStamp) -> Option<(Vec<u8>, &'static str)> {
    use sha2::{Digest, Sha256};
    let key = serde_json::to_vec(&(path, stamp)).ok()?;
    let digest = format!("{:x}", Sha256::digest(key));
    let cache = crate::application_data_dir().ok().map(|root| root.join("workshop-thumbnails-v2").join(digest));
    let read_cached = |path: &Path| {
        let mut bytes = Vec::new();
        File::open(path).ok()?.take(MAX_FULL_PREVIEW_BYTES + 1).read_to_end(&mut bytes).ok()?;
        if bytes.len() as u64 > MAX_FULL_PREVIEW_BYTES { return None; }
        let mime = if bytes.starts_with(b"\x89PNG\r\n\x1a\n") { "image/png" }
            else if bytes.starts_with(b"\xff\xd8\xff") { "image/jpeg" } else { return None; };
        Some((bytes, mime))
    };
    if let Some(result) = cache.as_deref().and_then(read_cached) { return Some(result); }
    // Limit concurrent full-image fallbacks, without serializing cached previews.
    static COVER_DECODE: Mutex<()> = Mutex::new(());
    let _lock = COVER_DECODE.lock().ok()?;
    if let Some(result) = cache.as_deref().and_then(read_cached) { return Some(result); }
    let mut bytes = Vec::new();
    File::open(path).ok()?.take(MAX_COVER_SOURCE_BYTES + 1).read_to_end(&mut bytes).ok()?;
    if bytes.len() as u64 != stamp.size || FileStamp::read(path).as_ref() != Some(stamp) { return None; }
    let cover = repkg_core::tex_converter::render_large_cover(&bytes, COVER_THUMBNAIL_EDGE).ok()?;
    if FileStamp::read(path).as_ref() != Some(stamp) { return None; }
    let mime = if cover.extension == "png" { "image/png" } else { "image/jpeg" };
    if let Some(destination) = cache {
        use std::io::Write;
        if let Some(parent) = destination.parent() {
            if fs::create_dir_all(parent).is_ok() {
                if let Ok(mut temp) = tempfile::NamedTempFile::new_in(parent) {
                    if temp.write_all(&cover.bytes).is_ok() { let _ = temp.persist(&destination); }
                }
            }
        }
    }
    Some((cover.bytes, mime))
}

fn find_workshop_preview(folder: &Path) -> Option<PreviewFile> {
    if folder.canonicalize().ok()? != folder
        || (!folder.join("scene.pkg").is_file() && !folder.join("project.json").is_file()) {
        return None;
    }
    let preview = |candidate: PathBuf, declared: bool| {
        let ext = candidate.extension()?.to_str()?;
        let (_, mime) = PREVIEW_TYPES
            .iter()
            .find(|(valid, _)| ext.eq_ignore_ascii_case(valid))?;
        let path = candidate.canonicalize().ok()?;
        let metadata = fs::metadata(&path).ok()?;
        if !path.starts_with(folder) || !metadata.is_file() {
            return None;
        }
        if !mime.starts_with("video/") {
            if metadata.len() > MAX_COVER_SOURCE_BYTES || (!declared && metadata.len() > MAX_FULL_PREVIEW_BYTES) {
                return None;
            }
            let byte_limit = if *mime == "image/gif" { MAX_FULL_PREVIEW_BYTES } else { MAX_COVER_DISPLAY_BYTES };
            if metadata.len() > byte_limit || repkg_core::tex_converter::cover_dimensions(&path)
                .is_ok_and(|(width, height)| width.max(height) > MAX_COVER_DISPLAY_EDGE) {
                let (thumbnail, mime) = cached_large_cover(&path, &FileStamp::read(&path)?)?;
                return Some(PreviewFile { path, mime, thumbnail: Some(thumbnail) });
            }
        }
        Some(PreviewFile { path, mime, thumbnail: None })
    };
    read_project_metadata(&folder.join("project.json"))
        .and_then(|project| project.get("preview")?.as_str().map(str::to_owned))
        .filter(|name| Path::new(name).components().all(|component| matches!(component, std::path::Component::Normal(_))))
        .and_then(|name| preview(folder.join(name), true))
        .or_else(|| PREVIEW_TYPES
            .iter()
            .map(|(ext, _)| folder.join(format!("preview.{ext}")))
            .find_map(|candidate| preview(candidate, true)))
        .or_else(|| {
            [folder.to_path_buf(), folder.join("assets")]
                .into_iter()
                .filter_map(|directory| fs::read_dir(directory).ok())
                .flatten()
                .filter_map(Result::ok)
                .map(|entry| entry.path())
                .find_map(|candidate| preview(candidate, false))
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
    if let Some(thumbnail) = &media.thumbnail {
        return serve_media(request, std::io::Cursor::new(thumbnail.as_slice()), thumbnail.len() as u64, media.mime);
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
        .header(header::ACCESS_CONTROL_ALLOW_ORIGIN, "*")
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
    assert_eq!(head.headers()[header::ACCESS_CONTROL_ALLOW_ORIGIN], "*");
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
    assert_eq!(ranged.headers()[header::ACCESS_CONTROL_ALLOW_ORIGIN], "*");
    assert_eq!(ranged.body().len() as u64, MAX_PREVIEW_CHUNK_BYTES);
}

#[cfg(test)]
#[test]
fn scan_reports_package_size_types_and_tags_including_non_scene_projects() {
    let root = tempfile::tempdir().unwrap();
    let scene = root.path().join("scene");
    let video = root.path().join("video");
    let web = root.path().join("web");
    for dir in [&scene, &video, &web] {
        fs::create_dir(dir).unwrap();
    }
    fs::write(scene.join("scene.pkg"), b"12345").unwrap();
    fs::write(scene.join("project.json"), br#"{"type":"scene","tags":["Nature",7,"Space"]}"#).unwrap();
    fs::write(video.join("project.json"), br#"{"type":"video"}"#).unwrap();
    fs::write(video.join("preview.png"), b"preview").unwrap();
    fs::write(web.join("project.json"), br#"{"type":"web","tags":false}"#).unwrap();
    for (name, metadata) in [
        ("asset", br#"{"type":"Asset","category":"Asset"}"#.as_slice()),
        ("legacy_asset", br#"{"category":"Asset","file":"assets.json"}"#.as_slice()),
    ] {
        let folder = root.path().join(name);
        fs::create_dir(&folder).unwrap();
        fs::write(folder.join("project.json"), metadata).unwrap();
    }
    let folders = scan_workshop(&root.path().canonicalize().unwrap()).unwrap();
    assert_eq!(folders.len(), 3);
    let find = |name: &str| folders.iter().find(|(folder, _)| folder.name == name).unwrap();
    let (scene, _) = find("scene");
    assert_eq!(scene.pkg_size, Some(5));
    assert_eq!(scene.project.as_ref().unwrap().wallpaper_type.as_deref(), Some("scene"));
    assert_eq!(scene.project.as_ref().unwrap().tags, ["Nature", "Space"]);
    let (video, video_path) = find("video");
    assert_eq!(video.pkg_size, None);
    assert_eq!(video.project.as_ref().unwrap().wallpaper_type.as_deref(), Some("video"));
    assert!(video.project.as_ref().unwrap().tags.is_empty());
    assert!(find_workshop_preview(video_path).is_some());
    let (web, _) = find("web");
    assert_eq!(web.pkg_size, None);
    assert_eq!(web.project.as_ref().unwrap().wallpaper_type.as_deref(), Some("web"));
    assert!(web.project.as_ref().unwrap().tags.is_empty());
}


#[cfg(test)]
#[test]
fn declared_workshop_cover_takes_priority_and_large_cover_can_be_served() {
    let root = tempfile::tempdir().unwrap();
    let folder = root.path().canonicalize().unwrap();
    fs::write(folder.join("project.json"), br#"{"type":"video","preview":"custom.jpg","file":"movie.mp4"}"#).unwrap();
    fs::write(folder.join("preview.jpg"), b"default").unwrap();
    fs::write(folder.join("custom.jpg"), b"declared").unwrap();
    assert_eq!(find_workshop_preview(&folder).unwrap().path, folder.join("custom.jpg"));

    if let Some(path) = std::env::var_os("REPKG_TEST_LARGE_COVER") {
        let folder = PathBuf::from(path).canonicalize().unwrap();
        let media = find_workshop_preview(&folder).expect("declared 10K cover available");
        let bytes = media.thumbnail.as_ref().expect("large cover converted into thumbnail");
        assert_eq!(media.mime, "image/jpeg");
        assert!(bytes.len() < MAX_FULL_PREVIEW_BYTES as usize);
        assert_eq!(&bytes[..2], &[0xff, 0xd8]);
        eprintln!("actual thumbnail size: {} bytes", bytes.len());
        if let Some(output) = std::env::var_os("REPKG_TEST_COVER_OUTPUT") {
            fs::write(output, bytes).unwrap();
        }
        let entry = Arc::new(PreviewEntry { folder, media: OnceLock::new() });
        entry.media.set(Some(media)).ok().unwrap();
        let response = serve(Some(entry), Request::builder().body(Vec::new()).unwrap());
        assert_eq!(response.status(), StatusCode::OK);
        assert_eq!(response.headers()[header::CONTENT_TYPE], "image/jpeg");
        assert!(response.body().len() < MAX_FULL_PREVIEW_BYTES as usize);
    }
}

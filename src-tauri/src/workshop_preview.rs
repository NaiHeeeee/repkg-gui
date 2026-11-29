use serde::Serialize;
use std::fs::{self, File};
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use tauri::http::{header, Method, Request, Response, StatusCode};

#[derive(Serialize)]
struct WorkshopFolder {
    name: String,
    modified: Option<chrono::DateTime<chrono::Utc>>,
    project: Option<WorkshopProject>,
}

#[derive(Serialize)]
struct WorkshopProject {
    title: Option<String>,
    contentrating: Option<String>,
    workshopurl: Option<String>,
}

#[derive(Default)]
pub(crate) struct WorkshopLibrary {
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
    folder: PathBuf,
    media: OnceLock<Option<PreviewFile>>,
}

struct PreviewFile {
    path: PathBuf,
    mime: &'static str,
}

#[derive(Serialize)]
pub(crate) struct WorkshopListing {
    generation: u64,
    folders: Vec<WorkshopFolder>,
}

impl WorkshopLibrary {
    pub(crate) fn lookup(&self, key: &str) -> Option<Arc<PreviewEntry>> {
        let (generation, index) = key.split_once('-')?;
        let scan = self.scan.lock().ok()?;
        if generation.parse::<u64>().ok()? != scan.generation {
            return None;
        }
        scan.entries.get(index.parse::<usize>().ok()?).cloned()
    }

    fn publish(&self, request: u64, entries: Vec<Arc<PreviewEntry>>) -> Result<u64, String> {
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

fn scan_workshop(path: &Path) -> Result<Vec<WorkshopFolder>, String> {
    let mut folders = Vec::new();
    let entries = fs::read_dir(path).map_err(|e| format!("无法读取目录: {e}"))?;
    for entry in entries.flatten() {
        let Ok(metadata) = entry.metadata() else {
            continue;
        };
        let folder = entry.path();
        if !metadata.is_dir() || !folder.join("scene.pkg").is_file() {
            continue;
        }
        let project = fs::read_to_string(entry.path().join("project.json"))
            .ok()
            .and_then(|text| serde_json::from_str::<serde_json::Value>(&text).ok())
            .map(|data| {
                let field = |key: &str| {
                    data.get(key)
                        .and_then(serde_json::Value::as_str)
                        .map(str::to_owned)
                };
                WorkshopProject {
                    title: field("title"),
                    contentrating: field("contentrating"),
                    workshopurl: field("workshopurl"),
                }
            });
        folders.push(WorkshopFolder {
            name: entry.file_name().to_string_lossy().into_owned(),
            modified: metadata.modified().ok().map(chrono::DateTime::from),
            project,
        });
    }
    Ok(folders)
}

#[tauri::command]
pub(crate) async fn read_workshop_directory(
    app: tauri::AppHandle,
    path: String,
) -> Result<WorkshopListing, String> {
    use tauri::Manager;
    let library = app.state::<WorkshopLibrary>();
    let request = library.next_request.fetch_add(1, Ordering::Relaxed) + 1;
    let (folders, entries) = tauri::async_runtime::spawn_blocking(move || {
        let root = Path::new(&path)
            .canonicalize()
            .map_err(|error| error.to_string())?;
        let folders = scan_workshop(&root)?;
        let entries = folders
            .iter()
            .map(|folder| {
                Arc::new(PreviewEntry {
                    folder: root.join(&folder.name),
                    media: OnceLock::new(),
                })
            })
            .collect();
        Ok::<_, String>((folders, entries))
    })
    .await
    .map_err(|error| error.to_string())??;

    let generation = library.publish(request, entries)?;
    Ok(WorkshopListing {
        generation,
        folders,
    })
}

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
        if !path.starts_with(folder) || !path.is_file() {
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
    let Ok(mut file) = File::open(&media.path) else {
        return respond(StatusCode::NOT_FOUND);
    };
    let Ok(metadata) = file.metadata() else {
        return respond(StatusCode::NOT_FOUND);
    };
    if !metadata.is_file() {
        return respond(StatusCode::NOT_FOUND);
    }
    let size = metadata.len();
    let mut response = Response::builder()
        .header(header::CONTENT_TYPE, media.mime)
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
            length = range.length.min(1024 * 1024);
            if file.seek(SeekFrom::Start(range.start)).is_err() {
                return respond(StatusCode::INTERNAL_SERVER_ERROR);
            }
            response = response.status(StatusCode::PARTIAL_CONTENT).header(
                header::CONTENT_RANGE,
                format!("bytes {}-{}/{size}", range.start, range.start + length - 1),
            );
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
    let result = results.pop().unwrap();
    assert_eq!(result.name, "123");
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

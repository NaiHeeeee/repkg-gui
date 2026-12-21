use repkg_core::info::inspect_package_summary;
use repkg_core::path_safety::valid_file_name;
use repkg_core::tex_converter::{
    render_image_preview, render_package_entry_preview, render_tex_preview, PreviewImage,
};
use serde_json::Value;
use std::fs::{self, File};
use std::io::{BufReader, Read};
use std::path::Path;
use std::sync::{Arc, Mutex};
use tauri::http::{Request, Response};

type PreviewSession = Mutex<Option<(String, Option<Arc<Mutex<repkg_core::browser::Media>>>)>>;

fn publish_session(storage: &PreviewSession, token: &str, media: repkg_core::browser::Media) -> Result<bool, String> {
    let mut session = storage.lock().map_err(|e| e.to_string())?;
    if let Some((key, slot)) = session.as_mut() {
        if key == token {
            *slot = Some(Arc::new(Mutex::new(media)));
            return Ok(true);
        }
    }
    Ok(false)
}

static TEX_PREVIEW: PreviewSession = Mutex::new(None);

#[tauri::command]
pub(crate) async fn open_tex_preview(path: String, token: String) -> Result<bool, String> {
    *TEX_PREVIEW.lock().map_err(|e| e.to_string())? = Some((token.clone(), None));
    tauri::async_runtime::spawn_blocking(move || {
        let Some(media) = repkg_core::browser::open_tex_video(Path::new(&path)).map_err(|e| e.to_string())? else { return Ok(false) };
        publish_session(&TEX_PREVIEW, &token, media)
    }).await.map_err(|e| e.to_string())?
}
#[tauri::command]
pub(crate) fn close_tex_preview(token: String) {
    if let Ok(mut session) = TEX_PREVIEW.lock() {
        if session.as_ref().is_some_and(|(key, _)| key == &token) { *session = None; }
    }
}
static PLAYBACK: PreviewSession = Mutex::new(None);

#[tauri::command]
pub(crate) async fn open_resource_media(path: String, version: String, index: usize, token: String) -> Result<bool, String> {
    *PLAYBACK.lock().map_err(|e| e.to_string())? = Some((token.clone(), None));
    tauri::async_runtime::spawn_blocking(move || {
        let Some(media) = repkg_core::browser::open_media(Path::new(&path), &version, index)
            .map_err(|e| e.to_string())? else { return Ok(false) };
        publish_session(&PLAYBACK, &token, media)
    }).await.map_err(|e| e.to_string())?
}

#[tauri::command]
pub(crate) fn close_resource_media(token: String) {
    if let Ok(mut session) = PLAYBACK.lock() {
        if session.as_ref().is_some_and(|(key, _)| key == &token) {
            *session = None;
        }
    }
}

pub(crate) fn serve_media(request: Request<Vec<u8>>) -> Response<Vec<u8>> {
    let missing = || Response::builder().status(404).body(Vec::new()).unwrap();
    let (storage, prefix) = if request.uri().path().starts_with("/tex-preview-") { (&TEX_PREVIEW, "/tex-preview-") } else { (&PLAYBACK, "/resource-") };
    let media = {
        let Ok(session) = storage.lock() else { return missing() };
        let Some((token, Some(media))) = session.as_ref() else { return missing() };
        if request.uri().path().strip_prefix(prefix) != Some(token.as_str()) { return missing() }
        media.clone()
    };
    let Ok(mut media) = media.lock() else { return missing() };
    let (length, mime) = (media.length, media.mime);
    let mut response = media.read(|file| crate::workshop_preview::serve_media(request, file, length, mime))
        .unwrap_or_else(|_| missing());
    // The private token is checked above. Allow the app to copy a decoded video TEX frame to canvas.
    response.headers_mut().insert("Access-Control-Allow-Origin", "*".parse().unwrap());
    response
}

const PREVIEW_EDGE: u32 = 720;
const MAX_PREVIEW_BYTES: usize = 64 * 1024 * 1024;
const MAX_PROJECT_BYTES: usize = 4 * 1024 * 1024;

#[tauri::command]
pub(crate) async fn render_extract_preview(path: String) -> Result<tauri::ipc::Response, String> {
    tauri::async_runtime::spawn_blocking(move || {
        let bytes = preview(Path::new(&path)).map_or_else(Vec::new, |image| image.bytes);
        tauri::ipc::Response::new(bytes)
    })
    .await
    .map_err(|error| error.to_string())
}

#[tauri::command]
pub(crate) async fn list_resources(path: String) -> Result<repkg_core::browser::Directory, String> {
    tauri::async_runtime::spawn_blocking(move || repkg_core::browser::list(Path::new(&path)))
        .await.map_err(|e| e.to_string())?.map_err(|e| e.to_string())
}

#[tauri::command]
pub(crate) async fn preview_resource(path: String, version: String, index: usize) -> Result<tauri::ipc::Response, String> {
    tauri::async_runtime::spawn_blocking(move || repkg_core::browser::preview(Path::new(&path), &version, index))
        .await.map_err(|e| e.to_string())?.map(tauri::ipc::Response::new).map_err(|e| e.to_string())
}

fn preview(path: &Path) -> Option<PreviewImage> {
    if !path.is_absolute() || !regular_file(path) {
        return None;
    }
    let extension = path.extension()?.to_str()?.to_ascii_lowercase();
    match extension.as_str() {
        "tex" => render_tex_preview(&mut BufReader::new(File::open(path).ok()?), PREVIEW_EDGE).ok(),
        "pkg" | "mpkg" => package_preview(path, extension == "mpkg"),
        "png" | "jpg" | "jpeg" | "gif" | "webp" | "bmp" => render_image_preview(read_bounded(path, MAX_PREVIEW_BYTES)?, &extension, PREVIEW_EDGE).ok(),
        _ => None,
    }
}

fn package_preview(path: &Path, is_mpkg: bool) -> Option<PreviewImage> {
    let render_entry =
        |name: &str| render_package_entry_preview(path, name, PREVIEW_EDGE, MAX_PREVIEW_BYTES).ok();
    let directory = path.parent()?;
    if !is_mpkg {
        if let Some(image) = sibling_preview(directory) {
            return Some(image);
        }
    }
    let inspection = inspect_package_summary(path).ok();
    let candidates = inspection
        .as_ref()
        .map_or(&[][..], |info| info.preview_candidates.as_slice());
    let preferred_embedded = is_mpkg
        && candidates.first().is_some_and(|name| {
            inspection
                .as_ref()
                .and_then(|info| info.embedded_preview_entry.as_ref())
                == Some(name)
        });
    if preferred_embedded {
        if let Some(image) = render_entry(&candidates[0]) {
            return Some(image);
        }
    }
    if is_mpkg {
        if let Some(image) = sibling_preview(directory) {
            return Some(image);
        }
    }
    candidates
        .iter()
        .skip(usize::from(preferred_embedded))
        .find_map(|name| render_entry(name))
}

fn sibling_preview(directory: &Path) -> Option<PreviewImage> {
    let project =
        read_bounded(&directory.join("project.json"), MAX_PROJECT_BYTES).and_then(|bytes| {
            serde_json::from_slice::<Value>(bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes))
                .ok()
        });
    let declared = project
        .as_ref()
        .and_then(|project| project["preview"].as_str())
        .filter(|name| valid_file_name(name));
    let mut candidates = declared.into_iter().chain([
        "preview.jpg",
        "preview.png",
        "preview.gif",
        "preview.webp",
        "preview.jpeg",
    ]);
    candidates.find_map(|name| {
        let path = directory.join(name);
        let extension = path.extension()?.to_str()?.to_ascii_lowercase();
        if !matches!(extension.as_str(), "jpg" | "jpeg" | "png" | "gif" | "webp") {
            return None;
        }
        let bytes = read_bounded(&path, MAX_PREVIEW_BYTES)?;
        render_image_preview(bytes, &extension, PREVIEW_EDGE).ok()
    })
}

fn regular_file(path: &Path) -> bool {
    fs::symlink_metadata(path)
        .is_ok_and(|metadata| metadata.is_file() && !crate::repkg::is_reparse_point(&metadata))
}

fn read_bounded(path: &Path, limit: usize) -> Option<Vec<u8>> {
    if !regular_file(path) {
        return None;
    }
    let mut bytes = Vec::new();
    File::open(path)
        .ok()?
        .take(limit as u64 + 1)
        .read_to_end(&mut bytes)
        .ok()?;
    (bytes.len() <= limit).then_some(bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    use repkg_core::pack::{pack_tex_file, PackTexOptions};
    use repkg_core::package::{write_package, Package, PackageEntry};

    fn gif(color: u8) -> Vec<u8> {
        let mut bytes = b"GIF89a\x01\x00\x01\x00\x80\x00\x00\x00\x00\x00\xff\xff\xff\x2c\x00\x00\x00\x00\x01\x00\x01\x00\x00\x02\x02\x44\x01\x00\x3b".to_vec();
        bytes[13] = color;
        bytes
    }

    fn package(path: &Path, entries: &[(&str, Vec<u8>)]) {
        let mut package = Package {
            magic: "PKGV0001".into(),
            entries: entries
                .iter()
                .map(|(name, bytes)| PackageEntry::new((*name).into(), bytes.clone()))
                .collect(),
            data_start: 0,
        };
        write_package(&mut File::create(path).unwrap(), &mut package).unwrap();
    }

    #[test]
    fn pkg_prefers_declared_sibling_and_mpkg_prefers_embedded_cover() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path();
        fs::write(
            path.join("project.json"),
            b"\xef\xbb\xbf{\"preview\":\"cover.gif\"}",
        )
        .unwrap();
        let embedded = gif(50);
        let sibling = gif(80);
        fs::write(path.join("cover.gif"), &sibling).unwrap();
        for (name, expected) in [("scene.PKG", &sibling), ("scene.MPKG", &embedded)] {
            let file = path.join(name);
            package(&file, &[("preview.gif", embedded.clone())]);
            assert_eq!(&preview(&file).unwrap().bytes, expected);
        }
    }

    #[test]
    fn broken_preferred_cover_and_invalid_sibling_fall_back_to_next_entry() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path();
        let file = path.join("scene.mpkg");
        fs::write(path.join("preview.png"), b"broken PNG").unwrap();
        let fallback = gif(100);
        package(
            &file,
            &[
                ("preview.gif", b"broken GIF".to_vec()),
                ("cover.gif", fallback.clone()),
            ],
        );
        assert_eq!(preview(&file).unwrap().bytes, fallback);
    }

    #[test]
    fn standalone_tex_uses_shared_renderer_and_bad_input_has_no_preview() {
        let directory = tempfile::tempdir().unwrap();
        let source = directory.path().join("cover.gif");
        fs::write(&source, gif(125)).unwrap();
        let texture = directory.path().join("cover.TEX");
        pack_tex_file(&source, &texture, &PackTexOptions::default()).unwrap();
        let expected =
            render_tex_preview(&mut File::open(&texture).unwrap(), PREVIEW_EDGE).unwrap();
        assert_eq!(preview(&texture).unwrap().bytes, expected.bytes);
        assert!(preview(&source).is_some());
        fs::write(&texture, b"broken texture").unwrap();
        assert!(preview(&texture).is_none());
    }
}

#[cfg(test)]
#[test]
fn resource_media_allows_canvas_only_for_current_token() {
    use repkg_core::package::{write_package, Package, PackageEntry};
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("video.pkg");
    let bytes = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec();
    let mut package = Package {
        magic: "PKGV0001".into(),
        entries: vec![PackageEntry::new("movie.mp4".into(), bytes.clone())],
        data_start: 0,
    };
    write_package(&mut File::create(&path).unwrap(), &mut package).unwrap();
    let version = repkg_core::browser::list(&path).unwrap().version;
    let media = repkg_core::browser::open_media(&path, &version, 0).unwrap().unwrap();
    let token = "canvas-test";
    *PLAYBACK.lock().unwrap() = Some((token.into(), Some(Arc::new(Mutex::new(media)))));
    let request = |path: &str| Request::builder().uri(path).header("Range", "bytes=0-3").body(Vec::new()).unwrap();
    let response = serve_media(request("/resource-other"));
    assert_eq!(response.status(), 404);
    assert!(response.headers().get("Access-Control-Allow-Origin").is_none());
    let response = serve_media(request("/resource-canvas-test"));
    assert_eq!(response.status(), 206);
    assert_eq!(response.headers()["Access-Control-Allow-Origin"], "*");
    assert_eq!(response.body().as_slice(), &bytes[..4]);
    close_resource_media(token.into());
    assert_eq!(serve_media(request("/resource-canvas-test")).status(), 404);
}

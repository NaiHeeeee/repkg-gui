use super::{workshop_preview, BackgroundFileInfo, WorkshopLibrary};
use repkg_core::scene::{Asset, SceneArchive, SceneAsset};
use std::{
    path::PathBuf,
    sync::{Arc, Mutex},
};
use tauri::{
    http::{Request, Response},
    State,
};

#[derive(Default, Clone)]
pub(crate) struct SceneHost(Arc<Mutex<(String, Option<Arc<SceneArchive>>)>>);
pub(super) fn info(a: &Asset) -> BackgroundFileInfo {
    BackgroundFileInfo {
        file_path: a.path().to_string_lossy().into_owned(),
        file_name: a
            .path()
            .file_name()
            .unwrap_or_default()
            .to_string_lossy()
            .into_owned(),
        file_size: a.len,
    }
}
#[derive(serde::Deserialize)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub(crate) enum Source {
    Workshop { key: String },
    File { path: PathBuf },
}
fn authorized(label: &str, token: &str) -> bool {
    label == "main"
        && token.len() == 36
        && token.bytes().all(|b| b.is_ascii_hexdigit() || b == b'-')
}
#[tauri::command]
pub(crate) async fn open_dynamic_scene(
    window: tauri::WebviewWindow,
    host: State<'_, SceneHost>,
    library: State<'_, WorkshopLibrary>,
    source: Source,
    token: String,
    version: Option<String>,
) -> Result<Option<serde_json::Value>, String> {
    if !authorized(window.label(), &token) {
        return Err("Invalid scene request".into());
    }
    let path = match source {
        Source::Workshop { key } => super::wallpaper_background::workshop_scene(
            &library.lookup(&key).ok_or("Expired")?.folder
        ).map_err(|e| e.to_string())?,
        Source::File { path } => path,
    };
    let state = host.0.clone();
    *state.lock().map_err(|_| "Scene lock")? = (token.clone(), None);
    tauri::async_runtime::spawn_blocking(move || {
        let assets = workshop_preview::discover_steam_libraries(&[])
            .into_iter()
            .map(|r| r.join("steamapps/common/wallpaper_engine/assets"))
            .find(|p| p.is_dir());
        let a = SceneArchive::open(&path, assets).map_err(|e| e.to_string())?;
        if version.is_some_and(|v| v != a.source.version()) {
            return Err("Source changed".into());
        }
        let properties = a.properties().cloned();
        let mut lock = state.lock().map_err(|_| "Scene lock")?;
        if lock.0 != token {
            return Err("Expired".into());
        }
        lock.1 = Some(Arc::new(a));
        Ok(properties)
    })
    .await
    .map_err(|e| e.to_string())?
}
#[tauri::command]
pub(crate) fn close_dynamic_scene(host: State<'_, SceneHost>, token: String) {
    if let Ok(mut lock) = host.0.lock() {
        if lock.0 == token {
            *lock = Default::default()
        }
    }
}
fn fetch(host: &SceneHost, request: Request<Vec<u8>>) -> Option<Response<Vec<u8>>> {
    let token = request.uri().path().strip_prefix("/scene-")?;
    let url = tauri::Url::parse(&format!("http://localhost/?{}", request.uri().query()?)).ok()?;
    let (key, name) = url.query_pairs().next()?;
    if !matches!(key.as_ref(), "name" | "video") || name.len() > 1024 {
        return None;
    }
    let a = {
        let lock = host.0.lock().ok()?;
        if lock.0 != token {
            return None;
        }
        lock.1.clone()?
    };
    if key == "video" {
        return a.read_video_asset(&name, |reader, len| {
            workshop_preview::serve_media(request, reader, len, "video/mp4")
        });
    }
    let data = match a.read_asset(&name).ok()?? {
        SceneAsset::Video { width, height } => {
            return Response::builder()
                .header("Content-Type", "application/x-repkg-video")
                .header("Cache-Control", "no-store")
                .body([width.to_le_bytes(), height.to_le_bytes()].concat())
                .ok();
        }
        SceneAsset::Bytes(bytes) => bytes,
    };
    Response::builder()
        .header("Content-Type", "application/octet-stream")
        .header("Cache-Control", "no-store")
        .body(data)
        .ok()
}
pub(crate) fn serve(host: &SceneHost, request: Request<Vec<u8>>) -> Response<Vec<u8>> {
    let mut response = fetch(host, request)
        .unwrap_or_else(|| Response::builder().status(404).body(vec![]).unwrap());
    response
        .headers_mut()
        .insert("Access-Control-Allow-Origin", "*".parse().unwrap());
    response
}

#[test]
fn session_is_private_and_expires() {
    let host = SceneHost::default();
    let token = "12345678-1234-1234-1234-123456789012";
    assert!(authorized("main", token));
    assert!(!authorized("popup", token));
    let request = || {
        Request::builder()
            .uri(format!("/scene-{token}?name=scene.json"))
            .body(Vec::new())
            .unwrap()
    };
    assert_eq!(serve(&host, request()).status(), 404);
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("scene.pkg");
    use repkg_core::package::{write_package, Package, PackageEntry};
    write_package(
        &mut std::fs::File::create(&path).unwrap(),
        &mut Package {
            magic: "PKGV0005".into(),
            data_start: 0,
            entries: vec![PackageEntry::new(
                "scene.json".into(),
                br#"{"objects":[]}"#.to_vec(),
            )],
        },
    )
    .unwrap();
    let archive = Arc::new(SceneArchive::open(&path, None).unwrap());
    *host.0.lock().unwrap() = ("different".into(), Some(archive.clone()));
    assert_eq!(serve(&host, request()).status(), 404);
    host.0.lock().unwrap().0 = token.into();
    assert_eq!(serve(&host, request()).status(), 200);
    std::fs::write(&path, b"changed").unwrap();
    assert!(archive.source.check().is_err());
    assert_eq!(serve(&host, request()).status(), 404);
}

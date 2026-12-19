use super::{
    background_dir, cache_background_stream, workshop_preview, BackgroundFileInfo, WorkshopLibrary,
};
use repkg_core::background::{self, Candidate};
use std::fs;
use std::path::Path;
use std::sync::{Arc, Mutex};
use tauri::http::{Request, Response};

#[derive(Default)]
pub(crate) struct Selection(Arc<Mutex<Session>>);

#[derive(Default)]
struct Session {
    token: String,
    key: String,
    items: Vec<Arc<Candidate>>,
}

impl Selection {
    fn get(
        &self,
        library: &WorkshopLibrary,
        key: Option<&str>,
        token: &str,
        index: usize,
    ) -> Option<Arc<Candidate>> {
        let current = self.0.lock().ok()?;
        if current.token != token || key.is_some_and(|k| k != current.key) {
            return None;
        }
        if !current.key.is_empty() {
            library.lookup(&current.key)?;
        }
        current.items.get(index).cloned()
    }

    pub(crate) fn video(&self, library: &WorkshopLibrary, path: &str) -> Option<Arc<Candidate>> {
        let (token, index) = path.strip_prefix("/background-")?.rsplit_once('-')?;
        self.get(library, None, token, index.parse().ok()?)
            .filter(|item| item.video())
    }
}

pub(crate) fn serve(item: Arc<Candidate>, request: Request<Vec<u8>>) -> Response<Vec<u8>> {
    let mime = match item.extension.as_str() {
        "webm" => "video/webm",
        "avi" => "video/x-msvideo",
        "mov" => "video/quicktime",
        _ => "video/mp4",
    };
    item.with_video(|input| {
        Ok(workshop_preview::serve_media(
            request, input, item.size, mime,
        ))
    })
    .unwrap_or_else(|_| Response::builder().status(404).body(Vec::new()).unwrap())
}

#[tauri::command]
pub(crate) async fn inspect_background(
    library: tauri::State<'_, WorkshopLibrary>,
    key: Option<String>,
    path: Option<String>,
    token: String,
) -> Result<serde_json::Value, String> {
    static SCAN: Mutex<()> = Mutex::new(());
    let (path, external) = match (key.as_deref(), path) {
        (Some(k), None) => (
            library
                .lookup(k)
                .ok_or("Wallpaper expired")?
                .folder
                .join("scene.pkg"),
            true,
        ),
        (None, Some(p)) => (std::path::PathBuf::from(p), false),
        _ => return Err("Invalid source".into()),
    };
    let key = key.unwrap_or_default();
    *library.backgrounds.0.lock().map_err(|e| e.to_string())? = Session {
        token: token.clone(),
        key: key.clone(),
        items: Vec::new(),
    };

    let session = library.backgrounds.0.clone();
    let request = token.clone();
    let (items, json) = tauri::async_runtime::spawn_blocking(move || {
        // Bound peak decode memory when the user switches wallpapers quickly.
        let _scan = SCAN.lock().unwrap_or_else(|err| err.into_inner());
        let mut archive = repkg_core::scene::SceneArchive::open(&path, None).ok();
        if !archive.as_ref().is_some_and(|a| a.has_dynamic_features()) {
            archive = None;
        }
        if external && path.canonicalize()? != path {
            return Err(std::io::Error::other("Wallpaper path changed"));
        }
        let items = background::scan_package(&path, external, || {
            session.lock().is_ok_and(|s| s.token == request)
        })
        .or_else(|e| {
            if archive.is_some() {
                Ok(Vec::new())
            } else {
                Err(e)
            }
        })?;
        let mut json = serde_json::to_value(&items)?;
        for (candidate, item) in json.as_array_mut().unwrap().iter_mut().zip(&items) {
            candidate["kind"] = if item.video() { "video" } else { "image" }.into();
        }
        if let Some(a) = archive {
            json.as_array_mut().unwrap().push(serde_json::json!({
                "kind": "scene", "name": path.file_name().unwrap_or_default().to_string_lossy(),
                "extension": path.extension().unwrap_or_default().to_string_lossy(),
                "thumbnail": [], "width": 0, "height": 0, "size": a.source.len,
                "source": super::scene_host::info(&a.source), "version": a.source.version()
            }));
        }
        Ok::<_, std::io::Error>((items, json))
    })
    .await
    .map_err(|e| e.to_string())?
    .map_err(|e| e.to_string())?;
    let mut current = library.backgrounds.0.lock().map_err(|e| e.to_string())?;
    if current.token != token || (!key.is_empty() && library.lookup(&key).is_none()) {
        return Err("Wallpaper expired".into());
    }
    current.items = items.into_iter().map(Arc::new).collect();
    Ok(json)
}

#[tauri::command]
pub(crate) async fn cache_wallpaper_background(
    library: tauri::State<'_, WorkshopLibrary>,
    key: String,
    token: String,
    index: usize,
) -> Result<BackgroundFileInfo, String> {
    let item = library
        .backgrounds
        .get(&library, Some(&key), &token, index)
        .ok_or("Selection expired")?;
    let directory = background_dir()?;
    tauri::async_runtime::spawn_blocking(move || {
        fs::create_dir_all(&directory)?;
        let stem = Path::new(&item.name)
            .file_stem()
            .unwrap_or_default()
            .to_string_lossy();
        if item.video() {
            item.with_video(|input| {
                cache_background_stream(
                    input,
                    &directory,
                    &format!("{stem}.{}", item.extension),
                    &item.extension,
                )
            })
        } else {
            let (ext, bytes) = item.image()?;
            cache_background_stream(bytes.as_slice(), &directory, &format!("{stem}.{ext}"), &ext)
        }
    })
    .await
    .map_err(|e| e.to_string())?
    .map_err(|e| e.to_string())
}

pub(super) fn cleanup(directory: &Path, keep: Option<&Path>) {
    let Ok(meta) = fs::symlink_metadata(directory) else {
        return;
    };
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        if meta.file_attributes() & 0x400 != 0 {
            return;
        }
    }
    if !meta.is_dir() {
        return;
    }
    let Ok(entries) = fs::read_dir(directory) else {
        return;
    };
    for entry in entries.flatten() {
        if keep.is_some_and(|p| p.file_name() == Some(entry.file_name().as_os_str()))
            || !entry.file_type().is_ok_and(|t| t.is_file())
        {
            continue;
        }
        let _ = fs::remove_file(entry.path());
    }
}

#[test]
fn background_cleanup_waits_for_persistence_and_keeps_current() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("settings.json");
    let cache = dir.path().join("backgrounds");
    fs::create_dir_all(cache.join("nested")).unwrap();
    let old = cache.join("old.png");
    let new = cache.join("new.png");
    for file in [&old, &new] {
        fs::write(file, b"image").unwrap();
    }
    let save = |value: serde_json::Value| {
        super::merge_settings(
            &path,
            None,
            serde_json::Map::from_iter([("custom-background".into(), value)]),
            false,
        )
    };
    fs::write(&path, b"broken").unwrap();
    assert!(save(serde_json::Value::Null).is_err());
    assert!(old.exists() && new.exists());
    fs::write(&path, b"{}").unwrap();
    save(serde_json::json!({"filePath":new,"isLocalFile":true})).unwrap();
    assert!(!old.exists() && new.exists());
    save(serde_json::json!({"url":"https://example.org/image.jpg"})).unwrap();
    assert!(!new.exists());
    fs::write(&new, b"image").unwrap();
    save(serde_json::Value::Null).unwrap();
    assert!(!new.exists() && cache.join("nested").is_dir());
}

#[test]
fn background_video_ranges_expire_with_library() {
    use repkg_core::{
        pack::video_bytes_to_tex,
        package::{write_package, Package, PackageEntry},
        tex_writer::write_tex,
    };
    let dir = tempfile::tempdir().unwrap();
    let folder = dir.path().canonicalize().unwrap();
    let bytes = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec();
    let tex = video_bytes_to_tex(bytes, Some(640), Some(360)).unwrap();
    let mut data = Vec::new();
    write_tex(&mut data, &tex).unwrap();
    let mut package = Package {
        magic: "PKGV0001".into(),
        entries: vec![PackageEntry::new("movie.tex".into(), data)],
        data_start: 0,
    };
    write_package(
        &mut fs::File::create(folder.join("scene.pkg")).unwrap(),
        &mut package,
    )
    .unwrap();
    let library = WorkshopLibrary::default();
    library
        .publish(
            1,
            vec![Arc::new(workshop_preview::PreviewEntry::fixture(
                folder.clone(),
            ))],
        )
        .unwrap();
    *library.backgrounds.0.lock().unwrap() = Session {
        token: "test".into(),
        key: "1-0".into(),
        items: background::scan(&folder)
            .unwrap()
            .into_iter()
            .map(Arc::new)
            .collect(),
    };
    let video = || library.backgrounds.video(&library, "/background-test-0");
    let response = serve(
        video().unwrap(),
        Request::builder()
            .header("Range", "bytes=4-7")
            .body(Vec::new())
            .unwrap(),
    );
    assert_eq!(response.status(), 206);
    assert_eq!(response.body(), b"ftyp");
    assert!(library
        .backgrounds
        .video(&library, "/background-other-0")
        .is_none());
    library.publish(2, Vec::new()).unwrap();
    assert!(video().is_none());
}

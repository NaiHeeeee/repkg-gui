use super::{
    background_dir, cache_background_stream, workshop_preview, BackgroundFileInfo, WorkshopLibrary,
};
use repkg_core::background::{self, Candidate};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use tauri::http::{Request, Response};

pub(crate) fn workshop_scene(folder: &Path) -> std::io::Result<PathBuf> {
    let root = folder.canonicalize()?;
    if root != folder || crate::repkg::is_reparse_point(&fs::symlink_metadata(folder)?) {
        return Err(std::io::Error::other("Wallpaper path changed"));
    }
    let path = root.join("scene.pkg");
    let metadata = fs::symlink_metadata(&path)?;
    let canonical = path.canonicalize()?;
    if !metadata.is_file() || crate::repkg::is_reparse_point(&metadata) || canonical.parent() != Some(root.as_path()) {
        return Err(std::io::Error::other("Wallpaper path changed"));
    }
    Ok(canonical)
}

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
    let session_key = key.clone().unwrap_or_default();
    *library.backgrounds.0.lock().map_err(|e| e.to_string())? = Session {
        token: token.clone(),
        key: session_key.clone(),
        items: Vec::new(),
    };

    if let Some(entry) = key.as_deref().and_then(|key| library.lookup(key)) {
        if let Some((kind, path)) = super::web_background::entry(&entry.folder) {
            let info = super::web_background::info(&path).ok_or("Invalid wallpaper entry")?;
            if kind == "video" {
                let extension = path.extension().unwrap_or_default().to_string_lossy().to_ascii_lowercase();
                let directory = background_dir()?;
                let info = tauri::async_runtime::spawn_blocking(move || { fs::create_dir_all(&directory)?; super::cache_background_file(&path, &directory) })
                    .await.map_err(|e| e.to_string())?.map_err(|e| e.to_string())?;
                return Ok(serde_json::json!([{"kind":"video","source":info,"name":info.file_name,"extension":extension,"width":0,"height":0,"size":info.file_size,"thumbnail":[]}]));
            }
            return Ok(serde_json::json!([{"kind":"web","source":info,"name":info.file_name,"extension":"html","width":0,"height":0,"size":info.file_size,"thumbnail":[]}]));
        }
    }
    let (path, external) = match (key.as_deref(), path) {
        (Some(k), None) => (
            workshop_scene(&library.lookup(k).ok_or("Wallpaper expired")?.folder).map_err(|e| e.to_string())?,
            true,
        ),
        (None, Some(p)) => (std::path::PathBuf::from(p), false),
        _ => return Err("Invalid source".into()),
    };
    let key = session_key;
    let session = library.backgrounds.0.clone();
    let request = token.clone();
    let (items, json) = tauri::async_runtime::spawn_blocking(move || {
        // Bound peak decode memory when the user switches wallpapers quickly.
        let _scan = SCAN.lock().unwrap_or_else(|err| err.into_inner());
        if !session.lock().is_ok_and(|s| s.token == request) {
            return Err(std::io::Error::other("Wallpaper expired"));
        }
        let mut archive = repkg_core::scene::SceneArchive::open(&path, None).ok();
        if !archive.as_ref().is_some_and(|a| a.has_dynamic_features()) {
            archive = None;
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

#[tauri::command]
pub(crate) async fn cache_resource_background(
    path: String,
    version: String,
    index: usize,
) -> Result<BackgroundFileInfo, String> {
    let directory = background_dir()?;
    tauri::async_runtime::spawn_blocking(move || cache_resource(Path::new(&path), &version, index, &directory))
        .await
        .map_err(|error| error.to_string())?
        .map_err(|error| error.to_string())
}

fn cache_resource(
    path: &Path, version: &str, index: usize, directory: &Path,
) -> std::io::Result<BackgroundFileInfo> {
    repkg_core::browser::with_resource_background(path, version, index, |stem, extension, input| {
        for ancestor in directory.ancestors() {
            match fs::symlink_metadata(ancestor) {
                Ok(metadata) if !metadata.is_dir() || crate::repkg::is_reparse_point(&metadata) => {
                    return Err(std::io::Error::other("Linked background directory"));
                }
                Ok(_) => (),
                Err(error) if error.kind() == std::io::ErrorKind::NotFound => (),
                Err(error) => return Err(error),
            }
        }
        fs::create_dir_all(directory)?;
        cache_background_stream(
            input,
            directory,
            &format!("{stem}.{extension}"),
            extension,
        )
    })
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
    assert_eq!(response.headers()["Access-Control-Allow-Origin"], "*");
    assert_eq!(response.body(), b"ftyp");
    assert!(library
        .backgrounds
        .video(&library, "/background-other-0")
        .is_none());
    library.publish(2, Vec::new()).unwrap();
    assert!(video().is_none());
}

#[test]
fn resource_background_cache_writes_only_verified_selected_asset() {
    use repkg_core::{
        pack::video_bytes_to_tex,
        package::{write_package, Package, PackageEntry},
        tex_writer::write_tex,
        tex_converter::convert_tex,
        tex_types::{FreeImageFormat, MipmapFormat, Tex, TexFlags, TexFormat, TexHeader, TexImage, TexImageContainerVersion, TexMipmap},
    };
    let root = tempfile::tempdir().unwrap();
    let source = root.path().join("assets.pkg");
    let cache = root.path().join("backgrounds");
    let video = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec();
    let texture = video_bytes_to_tex(video.clone(), Some(640), Some(360)).unwrap();
    let mut encoded = Vec::new();
    write_tex(&mut encoded, &texture).unwrap();
    let raw = Tex {
        header: TexHeader {
            format: TexFormat::Rgba8888, flags: TexFlags::NONE,
            texture_width: 1, texture_height: 1, image_width: 1, image_height: 1, unknown: 0,
        },
        version: TexImageContainerVersion::V2,
        image_format: FreeImageFormat::Unknown,
        images: vec![TexImage { mipmaps: vec![TexMipmap {
            width: 1, height: 1, format: MipmapFormat::from_tex(TexFormat::Rgba8888, FreeImageFormat::Unknown),
            lz4: false, decompressed_length: 0, stored_length: 4, condition_json: None, bytes: Some(vec![10, 20, 30, 100]),
        }] }],
        animation: None,
    };
    let png = convert_tex(&raw).unwrap().bytes.into_owned();
    let mut package = Package {
        magic: "PKGV0001".into(),
        entries: vec![
            PackageEntry::new("textures/movie.tex".into(), encoded),
            PackageEntry::new("other.mp4".into(), video.clone()),
            PackageEntry::new("notes.txt".into(), b"text".to_vec()),
            PackageEntry::new("images/picture.png".into(), png.clone()),
        ],
        data_start: 0,
    };
    write_package(&mut fs::File::create(&source).unwrap(), &mut package).unwrap();
    let version = repkg_core::browser::list(&source).unwrap().version;
    assert!(cache_resource(&source, "stale", 0, &cache).is_err());
    assert!(cache_resource(&source, &version, 2, &cache).is_err());
    assert!(!cache.exists());
    let texture = cache_resource(&source, &version, 0, &cache).unwrap();
    assert_eq!(texture.file_name, "movie.mp4");
    assert_eq!(texture.file_size, video.len() as u64);
    assert_eq!(fs::read(&texture.file_path).unwrap(), video);
    let native = cache_resource(&source, &version, 1, &cache).unwrap();
    assert_eq!(native.file_name, "other.mp4");
    assert_eq!(native.file_path, texture.file_path);
    assert_eq!(fs::read_dir(&cache).unwrap().count(), 1);
    let image = cache_resource(&source, &version, 3, &cache).unwrap();
    assert_eq!(image.file_name, "picture.png");
    assert_eq!(image.file_size, png.len() as u64);
    assert_eq!(fs::read(&image.file_path).unwrap(), png);
    assert_eq!(fs::read_dir(&cache).unwrap().count(), 2);
}

#[test]
fn workshop_scene_resolves_existing_filename_case_inside_original_folder() {
    let dir = tempfile::tempdir().unwrap();
    let folder = dir.path().canonicalize().unwrap();
    let name = if cfg!(windows) { "Scene.pkg" } else { "scene.pkg" };
    fs::write(folder.join(name), b"scene").unwrap();
    assert_eq!(workshop_scene(&folder).unwrap(), folder.join(name).canonicalize().unwrap());
}

#[cfg(unix)]
#[test]
fn workshop_scene_rejects_a_symlink_to_an_outside_package() {
    let dir = tempfile::tempdir().unwrap();
    let folder = dir.path().join("workshop");
    fs::create_dir(&folder).unwrap();
    let outside = dir.path().join("outside.pkg");
    fs::write(&outside, b"scene").unwrap();
    std::os::unix::fs::symlink(&outside, folder.join("scene.pkg")).unwrap();
    assert!(workshop_scene(&folder.canonicalize().unwrap()).is_err());
}

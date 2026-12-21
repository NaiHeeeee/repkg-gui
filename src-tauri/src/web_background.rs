use super::{workshop_preview, BackgroundFileInfo};
use std::collections::HashMap;
use std::io::Read;
use std::{
    fs::File,
    path::{Component, Path, PathBuf},
    sync::{Arc, Mutex},
};
use tauri::http::{Request, Response};

#[derive(Default, Clone)]
pub(crate) struct WebBackground(Arc<Mutex<HashMap<String, PathBuf>>>);

pub(crate) fn entry(folder: &Path) -> Option<(String, PathBuf)> {
    let project = workshop_preview::read_project_metadata(&folder.join("project.json"))?;
    let kind = project.get("type")?.as_str()?.to_lowercase();
    let path = contained(folder, project.get("file")?.as_str()?)?;
    let ext = path.extension()?.to_str()?.to_lowercase();
    if !matches!(
        (kind.as_str(), ext.as_str()),
        ("web", "html" | "htm") | ("video", "mp4" | "webm" | "mov" | "avi")
    ) {
        return None;
    }
    Some((kind, path))
}

fn contained(root: &Path, name: &str) -> Option<PathBuf> {
    let relative = Path::new(name);
    if relative
        .components()
        .any(|part| !matches!(part, Component::Normal(_)))
        || name.contains(':')
    {
        return None;
    }
    let path = root.join(relative).canonicalize().ok()?;
    (path.starts_with(root) && path.is_file()).then_some(path)
}

pub(crate) fn info(path: &Path) -> Option<BackgroundFileInfo> {
    Some(BackgroundFileInfo {
        file_path: workshop_preview::clean_windows_path(path),
        file_name: path.file_name()?.to_string_lossy().into_owned(),
        file_size: path.metadata().ok()?.len(),
    })
}

#[tauri::command]
pub(crate) async fn open_web_background(
    window: tauri::WebviewWindow,
    host: tauri::State<'_, WebBackground>,
    path: String,
    token: String,
) -> Result<String, String> {
    if window.label() != "main"
        || token.len() != 36
        || !token.bytes().all(|b| b.is_ascii_hexdigit() || b == b'-')
    {
        return Err("Invalid web wallpaper session".into());
    }
    let host = host.inner().clone();
    tauri::async_runtime::spawn_blocking(move || {
        let path = PathBuf::from(path)
            .canonicalize()
            .map_err(|e| e.to_string())?;
        let root = path
            .ancestors()
            .skip(1)
            .find(|root| entry(root).is_some_and(|(kind, file)| kind == "web" && file == path))
            .ok_or("Missing web wallpaper project")?
            .to_path_buf();
        let relative = path
            .strip_prefix(&root)
            .map_err(|e| e.to_string())?
            .to_string_lossy()
            .replace('\\', "/");
        host.0
            .lock()
            .map_err(|e| e.to_string())?
            .insert(token, root);
        Ok(relative)
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
pub(crate) fn close_web_background(host: tauri::State<'_, WebBackground>, token: String) {
    if let Ok(mut session) = host.0.lock() {
        session.remove(&token);
    }
}

fn mime(path: &Path) -> &'static str {
    match path
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("")
        .to_ascii_lowercase()
        .as_str()
    {
        "html" | "htm" => "text/html; charset=utf-8",
        "js" | "mjs" => "text/javascript; charset=utf-8",
        "css" => "text/css; charset=utf-8",
        "json" => "application/json",
        "wasm" => "application/wasm",
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "webp" => "image/webp",
        "gif" => "image/gif",
        "svg" => "image/svg+xml",
        "mp4" => "video/mp4",
        "webm" => "video/webm",
        "ogg" => "audio/ogg",
        "mp3" => "audio/mpeg",
        "wav" => "audio/wav",
        "woff" => "font/woff",
        "woff2" => "font/woff2",
        "ttf" => "font/ttf",
        _ => "application/octet-stream",
    }
}

fn fetch(host: &WebBackground, request: Request<Vec<u8>>) -> Option<Response<Vec<u8>>> {
    if !matches!(*request.method(), tauri::http::Method::GET | tauri::http::Method::HEAD) {
        return Response::builder().status(405).header("Allow", "GET, HEAD").body(Vec::new()).ok();
    }
    let (token, name) = request
        .uri()
        .path()
        .trim_start_matches('/')
        .split_once('/')?;
    let root = {
        let session = host.0.lock().ok()?;
        session.get(token)?.clone()
    };
    // Decode path escapes without treating literal '+ ' as spaces.
    let query = tauri::Url::parse(&format!(
        "http://localhost/?p={}",
        name.replace('+', "%2B").replace('&', "%26")
    ))
    .ok()?;
    let name = query.query_pairs().next()?.1;
    let path = contained(&root, &name)?;
    let file = File::open(&path).ok()?;
    let size = file.metadata().ok()?.len();
    let mime = mime(&path);
    let mut response = if request.headers().contains_key("range") {
        workshop_preview::serve_media(request, file, size, mime)
    } else if request.method() == tauri::http::Method::HEAD {
        Response::builder().header("Content-Type", mime).header("Content-Length", size).header("X-Content-Type-Options", "nosniff").body(Vec::new()).ok()?
    } else {
        if size > 128 * 1024 * 1024 {
            return None;
        }
        let mut body = Vec::with_capacity(size as usize);
        file.take(size + 1).read_to_end(&mut body).ok()?;
        if body.len() as u64 != size {
            return None;
        }
        if mime.starts_with("text/html") {
            let properties = workshop_preview::read_project_metadata(&root.join("project.json"))
                .and_then(|value| {
                    value
                        .get("general")?
                        .get("properties")?
                        .as_object()
                        .cloned()
                })
                .unwrap_or_default();
            let properties = serde_json::to_string(&properties)
                .ok()?
                .replace('<', "\\u003c");
            let script = format!(
                "window.__repkgProjectProperties={properties};\n{}",
                include_str!("web_background_audio.js")
            );
            let script = script.as_bytes();
            let insert = if body.starts_with(b"\xef\xbb\xbf") {
                3
            } else {
                0
            };
            let mut start = insert;
            loop {
                while body.get(start).is_some_and(u8::is_ascii_whitespace) { start += 1; }
                if !body[start..].starts_with(b"<!--") { break; }
                let Some(end) = body[start + 4..].windows(3).position(|w| w == b"-->") else { break; };
                start += 4 + end + 3;
            }
            let position = body[start..]
                .get(..9)
                .filter(|prefix| prefix.eq_ignore_ascii_case(b"<!doctype"))
                .and_then(|_| {
                    body[start..]
                        .iter()
                        .position(|b| *b == b'>')
                        .map(|p| start + p + 1)
                })
                .unwrap_or(insert);
            body.splice(
                position..position,
                b"<script>"
                    .iter()
                    .chain(script)
                    .chain(b"</script>")
                    .copied(),
            );
        }
        Response::builder()
            .header("Content-Type", mime)
            .header("X-Content-Type-Options", "nosniff")
            .body(body)
            .ok()?
    };
    let headers = response.headers_mut();
    // The URL is private to this playback session; let WebView2 reuse decoded asset responses.
    if !mime.starts_with("text/html") && !mime.starts_with("video/") && !mime.starts_with("audio/")
    {
        headers.insert("Cache-Control", "private, max-age=3600".parse().ok()?);
    }
    headers.insert("Access-Control-Allow-Origin", "*".parse().ok()?);
    headers.insert("Content-Security-Policy", "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval' web-background: http://web-background.localhost https://web-background.localhost blob:; style-src 'unsafe-inline' web-background: http://web-background.localhost https://web-background.localhost; img-src web-background: http://web-background.localhost https://web-background.localhost data: blob:; media-src web-background: http://web-background.localhost https://web-background.localhost data: blob:; font-src web-background: http://web-background.localhost https://web-background.localhost data:; connect-src web-background: http://web-background.localhost https://web-background.localhost; worker-src blob:; base-uri 'none'; form-action 'none'".parse().ok()?);
    Some(response)
}
pub(crate) fn serve(host: &WebBackground, request: Request<Vec<u8>>) -> Response<Vec<u8>> {
    fetch(host, request)
        .unwrap_or_else(|| Response::builder().status(404).body(Vec::new()).unwrap())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;
    #[test]
    fn web_entry_and_nested_assets_are_scoped() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().join("wallpaper");
        fs::create_dir_all(root.join("assets")).unwrap();
        fs::write(
            root.join("project.json"),
            br#"{"type":"Web","file":"index.html"}"#,
        )
        .unwrap();
        fs::write(root.join("index.html"), b" \n<!-- authored -->\n<!DOCTYPE html><html></html>").unwrap();
        fs::write(root.join("assets/script.js"), b"console.log(1)").unwrap();
        fs::write(dir.path().join("secret.txt"), b"private").unwrap();
        let root = root.canonicalize().unwrap();
        assert_eq!(entry(&root).unwrap().0, "web");
        let session = WebBackground::default();
        session
            .0
            .lock()
            .unwrap()
            .insert("token".into(), root.clone());
        let response = |path| {
            serve(
                &session,
                Request::builder().uri(path).body(Vec::new()).unwrap(),
            )
        };
        assert_eq!(
            response("/token/assets/script.js").body(),
            b"console.log(1)"
        );
        assert_eq!(response("/bad/assets/script.js").status(), 404);
        assert_eq!(response("/token/%2e%2e/secret.txt").status(), 404);
        let html = response("/token/index.html");
        assert_eq!(html.status(), 200);
        let body = String::from_utf8_lossy(html.body());
        assert!(body.contains("repkg-background-sound"));
        assert!(body.starts_with(" \n<!-- authored -->\n<!DOCTYPE html><script>"));
        let large_path = root.join("assets/large.bin");
        File::create(&large_path).unwrap().set_len(129 * 1024 * 1024).unwrap();
        let head = serve(&session, Request::builder().method("HEAD").uri("/token/assets/large.bin").body(Vec::new()).unwrap());
        assert_eq!(head.status(), 200);
        assert_eq!(head.headers()["content-length"], (129 * 1024 * 1024).to_string());
        assert!(head.body().is_empty());
        let post = serve(&session, Request::builder().method("POST").uri("/token/index.html").body(Vec::new()).unwrap());
        assert_eq!(post.status(), 405);
        session
            .0
            .lock()
            .unwrap()
            .insert("another".into(), root.clone());
        assert_eq!(response("/another/assets/script.js").status(), 200);
        assert_eq!(response("/token/assets/script.js").status(), 200);
        assert!(response("/token/index.html")
            .headers()
            .get("content-security-policy")
            .is_some());
    }
}

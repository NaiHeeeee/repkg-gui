use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use repkg_core::info::{inspect_package_summary, inspect_tex_summary, PackageInspection, TexInspection};
use repkg_core::package::{extract_package_entry_to_file, read_package_entry_by_name};
use repkg_core::tex_converter::{render_package_entry_preview, render_tex_preview};
use repkg_core::{
    extract_file_preserving_entries, path_safety, ExtractProgress, ExtractRequest, FilterMode,
};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::io::{self, Read};

mod output;
mod pack_jni;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, OnceLock};

const MAX_EMBEDDED_PROJECT_BYTES: usize = 4 * 1024 * 1024;
const MAX_EMBEDDED_PREVIEW_BYTES: usize = 64 * 1024 * 1024;

#[derive(Default)]
struct CancellationRegistry {
    active: HashMap<i64, Arc<AtomicBool>>,
    early: std::collections::VecDeque<i64>,
}

fn cancel_registry() -> &'static Mutex<CancellationRegistry> {
    static REGISTRY: OnceLock<Mutex<CancellationRegistry>> = OnceLock::new();
    REGISTRY.get_or_init(|| Mutex::new(CancellationRegistry::default()))
}

pub(crate) struct CancelGuard {
    token_id: i64,
    pub(crate) flag: Arc<AtomicBool>,
}

impl CancelGuard {
    pub(crate) fn register(token_id: i64) -> Result<Self, &'static str> {
        let mut registry = cancel_registry()
            .lock()
            .expect("Cancellation registry poisoned");
        if registry.active.contains_key(&token_id) {
            return Err("Extraction token is already active");
        }
        let cancelled = registry
            .early
            .iter()
            .position(|id| *id == token_id)
            .and_then(|index| registry.early.remove(index))
            .is_some();
        let flag = Arc::new(AtomicBool::new(cancelled));
        registry.active.insert(token_id, Arc::clone(&flag));
        Ok(Self { token_id, flag })
    }
}

impl Drop for CancelGuard {
    fn drop(&mut self) {
        let mut registry = cancel_registry()
            .lock()
            .expect("Cancellation registry poisoned");
        if registry
            .active
            .get(&self.token_id)
            .is_some_and(|flag| Arc::ptr_eq(flag, &self.flag))
        {
            registry.active.remove(&self.token_id);
        }
    }
}

pub fn request_cancel(token_id: i64) {
    let mut registry = cancel_registry()
        .lock()
        .expect("Cancellation registry poisoned");
    if let Some(flag) = registry.active.get(&token_id) {
        flag.store(true, Ordering::Relaxed);
    } else if !registry.early.contains(&token_id) {
        // A late cancellation for a completed, unique token can never be used again.
        if registry.early.len() == 1024 {
            registry.early.pop_front();
        }
        registry.early.push_back(token_id);
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MobileExtractRequest {
    pub input_path: String,
    pub output_dir: String,
    #[serde(default)]
    pub staging_dir: Option<PathBuf>,
    pub selection: Option<repkg_core::browser::Selection>,
    pub filter_mode: String,
    #[serde(default)]
    pub filter_exts: Vec<String>,
    #[serde(default)]
    pub no_tex_convert: bool,
    #[serde(default)]
    pub keep_raw_tex: bool,
    #[serde(default)]
    pub write_tex_json: bool,
    #[serde(default)]
    pub copy_project_files: bool,
    #[serde(default)]
    pub create_folder_per_wallpaper: bool,
    #[serde(default)]
    pub use_project_name: bool,
    #[serde(default)]
    pub ignore_dir_structure: bool,
    #[serde(default)]
    pub overwrite_files: bool,
    #[serde(default)]
    pub fallback_folder_name: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MobileExtractResponse {
    pub ok: bool,
    pub cancelled: bool,
    pub output_dir: String,
    pub extracted_files: Vec<String>,
    pub skipped_count: usize,
    pub error: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MobileInspectResponse {
    pub ok: bool,
    pub inspection: Option<PackageInspection>,
    pub error: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct MobileTexInspectResponse {
    pub ok: bool,
    pub inspection: Option<TexInspection>,
    pub error: Option<String>,
}

fn parse_filter_mode(mode: &str, exts: &[String]) -> Result<FilterMode, String> {
    let cleaned = || {
        exts.iter()
            .map(|ext| ext.trim().trim_start_matches('.').to_ascii_lowercase())
            .filter(|ext| !ext.is_empty())
            .collect::<Vec<_>>()
    };
    match mode {
        "all" => Ok(FilterMode::All),
        "media" => Ok(FilterMode::Media),
        "only_exts" => Ok(FilterMode::OnlyExts(cleaned())),
        "ignore_exts" => Ok(FilterMode::IgnoreExts(cleaned())),
        other => Err(format!("Unsupported extract filter mode: {other}")),
    }
}

pub fn sanitize_folder_name(title: &str) -> Option<String> {
    let mut name = String::new();
    for ch in title.trim().chars() {
        let ch = if path_safety::unsafe_name_char(ch) {
            '_'
        } else {
            ch
        };
        if name.len() + ch.len_utf8() > 255 {
            break;
        }
        name.push(ch);
    }
    let name = name.trim_end_matches([' ', '.']);
    if name.is_empty() {
        None
    } else if path_safety::is_reserved_name(name) {
        let limit = (0..=name.len().min(254))
            .rev()
            .find(|&i| name.is_char_boundary(i))
            .unwrap_or(0);
        Some(format!("_{}", name[..limit].trim_end_matches([' ', '.'])))
    } else {
        Some(name.to_owned())
    }
}

enum ProjectSource<'a> {
    Disk(&'a Path),
    Embedded(&'a Path),
}

fn resolve_project_json<'a>(
    input_path: &'a Path,
    package_path: &'a Path,
    is_mpkg: bool,
) -> Option<(ProjectSource<'a>, Vec<u8>)> {
    let parent = input_path.parent().unwrap_or_else(|| Path::new("."));
    let read_embedded = || {
        read_package_entry_by_name(package_path, "project.json", MAX_EMBEDDED_PROJECT_BYTES)
            .ok()
            .flatten()
            .map(|bytes| (ProjectSource::Embedded(package_path), bytes))
    };
    let read_disk = || {
        let sibling = parent.join("project.json");
        read_bounded(&sibling, MAX_EMBEDDED_PROJECT_BYTES)
            .map(|bytes| (ProjectSource::Disk(parent), bytes))
    };
    if is_mpkg {
        read_embedded().or_else(read_disk)
    } else {
        read_disk().or_else(read_embedded)
    }
}

fn read_bounded(path: &Path, limit: usize) -> Option<Vec<u8>> {
    let mut bytes = Vec::new();
    output::open_source(path)
        .ok()?
        .take(limit as u64 + 1)
        .read_to_end(&mut bytes)
        .ok()?;
    (bytes.len() <= limit).then_some(bytes)
}

fn copy_project_files_to_staging(
    source: ProjectSource<'_>,
    staging: &Path,
    project_bytes: &[u8],
    info: Option<&serde_json::Value>,
) -> io::Result<()> {
    // Archive entries and generated TEX outputs take priority over supplemental files.
    write_supplement(&staging.join("project.json"), project_bytes)?;
    if let Some(preview) = info.and_then(|value| value["preview"].as_str()) {
        if path_safety::valid_file_name(preview) && !preview.eq_ignore_ascii_case("project.json") {
            let bytes = match source {
                ProjectSource::Disk(directory) => {
                    read_bounded(&directory.join(preview), MAX_EMBEDDED_PREVIEW_BYTES)
                }
                ProjectSource::Embedded(pkg_path) => {
                    read_package_entry_by_name(pkg_path, preview, MAX_EMBEDDED_PREVIEW_BYTES)
                        .ok()
                        .flatten()
                }
            };
            if let Some(bytes) = bytes {
                write_supplement(&staging.join(preview), &bytes)?;
            }
        }
    }
    Ok(())
}

fn write_supplement(path: &Path, bytes: &[u8]) -> io::Result<()> {
    use std::io::Write;
    match fs::File::create_new(path) {
        Ok(mut file) => file.write_all(bytes),
        Err(err) if err.kind() == io::ErrorKind::AlreadyExists => Ok(()),
        Err(err) => Err(err),
    }
}

pub fn execute_mobile_extract(
    req: &MobileExtractRequest,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(ExtractProgress<'_>),
) -> MobileExtractResponse {
    let input_path = Path::new(&req.input_path);
    if cancel.is_some_and(|flag| flag.load(Ordering::Relaxed)) {
        return MobileExtractResponse {
            ok: false,
            cancelled: true,
            output_dir: req.output_dir.clone(),
            extracted_files: Vec::new(),
            skipped_count: 0,
            error: None,
        };
    }
    let input = match output::open_source(input_path) {
        Ok(file) => file,
        Err(error) => {
            return MobileExtractResponse {
                ok: false,
                cancelled: false,
                output_dir: req.output_dir.clone(),
                extracted_files: Vec::new(),
                skipped_count: 0,
                error: Some(format!(
                    "Cannot open input file ({error}): {}",
                    req.input_path
                )),
            }
        }
    };
    let embedded_path = output::open_file_path(&input, input_path);

    let filter = match parse_filter_mode(&req.filter_mode, &req.filter_exts) {
        Ok(filter) => filter,
        Err(err) => {
            return MobileExtractResponse {
                ok: false,
                cancelled: false,
                output_dir: req.output_dir.clone(),
                extracted_files: Vec::new(),
                skipped_count: 0,
                error: Some(err),
            };
        }
    };

    let output_root = match output::Directory::open(Path::new(&req.output_dir)) {
        Ok(directory) => directory,
        Err(err) => {
            return MobileExtractResponse {
                ok: false,
                cancelled: false,
                output_dir: req.output_dir.clone(),
                extracted_files: Vec::new(),
                skipped_count: 0,
                error: Some(format!("Failed to create output directory: {err}")),
            }
        }
    };

    let staging = match tempfile::Builder::new()
        .prefix(".repkg-")
        .tempdir_in(req.staging_dir.clone().unwrap_or_else(std::env::temp_dir))
    {
        Ok(dir) => dir,
        Err(err) => {
            return MobileExtractResponse {
                ok: false,
                cancelled: false,
                output_dir: req.output_dir.clone(),
                extracted_files: Vec::new(),
                skipped_count: 0,
                error: Some(format!("Failed to create staging directory: {err}")),
            };
        }
    };

    let core_req = ExtractRequest {
        input: input_path.to_path_buf(),
        output: staging.path().to_path_buf(),
        filter: match &req.selection {
            Some(s) => FilterMode::Selected { version: s.version.clone(), indices: s.indices.clone() },
            None => filter,
        },
        no_tex_convert: req.no_tex_convert,
        keep_raw_tex: req.keep_raw_tex,
        write_tex_json: req.write_tex_json,
        overwrite: false,
    };

    if let Err(err) = input
        .try_clone()
        .and_then(|source| extract_file_preserving_entries(&core_req, source, cancel, on_progress))
    {
        let cancelled = err.kind() == io::ErrorKind::Interrupted;
        return MobileExtractResponse {
            ok: false,
            cancelled,
            output_dir: req.output_dir.clone(),
            extracted_files: Vec::new(),
            skipped_count: 0,
            error: if cancelled {
                None
            } else {
                Some(err.to_string())
            },
        };
    }

    let ext = input_path
        .extension()
        .unwrap_or_default()
        .to_string_lossy()
        .to_ascii_lowercase();
    let is_mpkg = ext == "mpkg";
    let is_package = is_mpkg || ext == "pkg";

    let project = if is_package && (req.copy_project_files || req.use_project_name) {
        resolve_project_json(input_path, &embedded_path, is_mpkg)
    } else {
        None
    };

    let project_info: Option<serde_json::Value> = project.as_ref().and_then(|(_, bytes)| {
        let clean = bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(bytes);
        serde_json::from_slice(clean).ok()
    });

    if req.copy_project_files && req.selection.is_none() {
        if let Some((source, bytes)) = project {
            if let Err(err) =
                copy_project_files_to_staging(source, staging.path(), &bytes, project_info.as_ref())
            {
                return MobileExtractResponse {
                    ok: false,
                    cancelled: false,
                    output_dir: req.output_dir.clone(),
                    extracted_files: Vec::new(),
                    skipped_count: 0,
                    error: Some(format!("Failed to copy project files: {err}")),
                };
            }
        }
    }

    let destination = if req.create_folder_per_wallpaper {
        let title_folder = if req.use_project_name && is_package {
            project_info
                .as_ref()
                .and_then(|v| v["title"].as_str())
                .and_then(sanitize_folder_name)
        } else {
            None
        };
        let fallback = req
            .fallback_folder_name
            .as_deref()
            .and_then(sanitize_folder_name)
            .or_else(|| {
                input_path
                    .file_stem()
                    .map(|s| s.to_string_lossy())
                    .and_then(|s| sanitize_folder_name(&s))
            })
            .unwrap_or_else(|| "extracted".to_owned());
        let folder_name = title_folder.unwrap_or(fallback);
        match output_root.reserve(&folder_name, req.overwrite_files) {
            Ok(dir) => dir,
            Err(err) => {
                return MobileExtractResponse {
                    ok: false,
                    cancelled: false,
                    output_dir: req.output_dir.clone(),
                    extracted_files: Vec::new(),
                    skipped_count: 0,
                    error: Some(format!("Failed to prepare output folder: {err}")),
                };
            }
        }
    } else {
        output_root
    };

    let mut publisher =
        output::Publisher::new(req.ignore_dir_structure, req.overwrite_files, cancel);
    let result = publisher.walk(staging.path(), &destination);
    let output::Publisher {
        extracted_files,
        skipped_count,
        ..
    } = publisher;

    if let Err(err) = result {
        let cancelled = err.kind() == io::ErrorKind::Interrupted;
        return MobileExtractResponse {
            ok: false,
            cancelled,
            output_dir: destination.path().to_string_lossy().into_owned(),
            extracted_files,
            skipped_count,
            error: if cancelled {
                None
            } else {
                Some(err.to_string())
            },
        };
    }

    MobileExtractResponse {
        ok: true,
        cancelled: false,
        output_dir: destination.path().to_string_lossy().into_owned(),
        extracted_files,
        skipped_count,
        error: None,
    }
}

pub(crate) fn to_jstring(env: &mut JNIEnv<'_>, text: &str) -> jstring {
    match env.exception_check() {
        Ok(false) => match env.new_string(text) {
            Ok(value) => value.into_raw(),
            Err(error) => jni_failure(env, &error.to_string()),
        },
        Ok(true) => std::ptr::null_mut(),
        Err(error) => jni_failure(env, &error.to_string()),
    }
}

pub(crate) fn jni_failure(env: &mut JNIEnv<'_>, message: &str) -> jstring {
    if matches!(env.exception_check(), Ok(false)) {
        let _ = env.throw_new("java/lang/IllegalStateException", message);
    }
    std::ptr::null_mut()
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_mediaRange(
    mut env: JNIEnv, _class: JClass, fd: jint, version: JString, index: jint,
) -> jni::sys::jlongArray {
    use std::os::fd::BorrowedFd;
    let result = (|| -> Result<_, Box<dyn std::error::Error>> {
        let version = String::from(env.get_string(&version)?);
        if fd < 0 { return Err("Invalid file descriptor".into()); }
        // Kotlin retains the ParcelFileDescriptor throughout this synchronous call.
        let file = unsafe { BorrowedFd::borrow_raw(fd) }.try_clone_to_owned()?;
        let Some(media) = repkg_core::browser::media_from_file(file.into(), &version, index as usize)? else {
            return Ok(std::ptr::null_mut());
        };
        let range = env.new_long_array(2)?;
        env.set_long_array_region(&range, 0, &[media.start as jlong, media.length as jlong])?;
        Ok(range.into_raw())
    })();
    result.unwrap_or_else(|error| {
        let _ = env.throw_new("java/io/IOException", error.to_string());
        std::ptr::null_mut()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_resources(
    mut env: JNIEnv, _class: JClass, path: JString, version: JString, index: jint,
) -> jni::sys::jbyteArray {
    let result = (|| -> Result<_, Box<dyn std::error::Error>> {
        let path = PathBuf::from(String::from(env.get_string(&path)?));
        let bytes = if index == -1 {
            serde_json::to_vec(&repkg_core::browser::list(&path)?)?
        } else {
            let version = String::from(env.get_string(&version)?);
            repkg_core::browser::preview(&path, &version, index as usize)?
        };
        Ok(env.byte_array_from_slice(&bytes)?.into_raw())
    })();
    result.unwrap_or_else(|error| {
        let _ = env.throw_new("java/io/IOException", error.to_string());
        std::ptr::null_mut()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_inspectPackage<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let response = match env.get_string(&path) {
        Ok(jstr) => {
            let path_str = jstr.to_string_lossy();
            match inspect_package_summary(Path::new(path_str.as_ref())) {
                Ok(inspection) => MobileInspectResponse {
                    ok: true,
                    inspection: Some(inspection),
                    error: None,
                },
                Err(err) => MobileInspectResponse {
                    ok: false,
                    inspection: None,
                    error: Some(err.to_string()),
                },
            }
        }
        Err(err) => MobileInspectResponse {
            ok: false,
            inspection: None,
            error: Some(format!("Invalid path string: {err}")),
        },
    };
    let json = serde_json::to_string(&response).unwrap_or_else(|_| {
        r#"{"ok":false,"inspection":null,"error":"JSON serialization failed"}"#.to_owned()
    });
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_extractPreviewToFile<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pkg_path: JString<'local>,
    entry_name: JString<'local>,
    out_path: JString<'local>,
) -> jboolean {
    let ok = (|| -> Result<bool, String> {
        let pkg = env
            .get_string(&pkg_path)
            .map_err(|e| e.to_string())?
            .to_string_lossy()
            .into_owned();
        let entry = env
            .get_string(&entry_name)
            .map_err(|e| e.to_string())?
            .to_string_lossy()
            .into_owned();
        let out = env
            .get_string(&out_path)
            .map_err(|e| e.to_string())?
            .to_string_lossy()
            .into_owned();
        extract_package_entry_to_file(
            Path::new(&pkg),
            &entry,
            Path::new(&out),
            MAX_EMBEDDED_PREVIEW_BYTES,
        )
        .map_err(|e| e.to_string())
    })()
    .unwrap_or(false);

    if ok {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_inspectTex<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let response = match env.get_string(&path) {
        Ok(jstr) => {
            let path_str = jstr.to_string_lossy();
            match inspect_tex_summary(Path::new(path_str.as_ref())) {
                Ok(inspection) => MobileTexInspectResponse {
                    ok: true,
                    inspection: Some(inspection),
                    error: None,
                },
                Err(err) => MobileTexInspectResponse {
                    ok: false,
                    inspection: None,
                    error: Some(err.to_string()),
                },
            }
        }
        Err(err) => MobileTexInspectResponse {
            ok: false,
            inspection: None,
            error: Some(format!("Invalid path string: {err}")),
        },
    };
    let json = serde_json::to_string(&response).unwrap_or_else(|_| {
        r#"{"ok":false,"inspection":null,"error":"JSON serialization failed"}"#.to_owned()
    });
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_renderPreviewToFile<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    input_path: JString<'local>,
    entry_name: JString<'local>,
    max_edge: jint,
    out_base_path: JString<'local>,
) -> jstring {
    let rendered = (|| -> Result<String, String> {
        let input = env
            .get_string(&input_path)
            .map_err(|e| e.to_string())?
            .to_string_lossy()
            .into_owned();
        let entry = if entry_name.is_null() {
            String::new()
        } else {
            env.get_string(&entry_name)
                .map_err(|e| e.to_string())?
                .to_string_lossy()
                .into_owned()
        };
        let out_base = env
            .get_string(&out_base_path)
            .map_err(|e| e.to_string())?
            .to_string_lossy()
            .into_owned();
        let max_edge = max_edge.clamp(64, 4096) as u32;
        let preview = if entry.is_empty() {
            let file = fs::File::open(&input).map_err(|e| e.to_string())?;
            let mut reader = io::BufReader::new(file);
            render_tex_preview(&mut reader, max_edge).map_err(|e| e.to_string())?
        } else {
            render_package_entry_preview(
                Path::new(&input),
                &entry,
                max_edge,
                MAX_EMBEDDED_PREVIEW_BYTES,
            )
            .map_err(|e| e.to_string())?
        };
        let final_path = format!("{out_base}.{}", preview.extension);
        let final_ref = Path::new(&final_path);
        let parent = final_ref
            .parent()
            .ok_or_else(|| "Missing output parent directory".to_owned())?;
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        let mut temp = tempfile::NamedTempFile::new_in(parent).map_err(|e| e.to_string())?;
        use std::io::Write;
        temp.write_all(&preview.bytes).map_err(|e| e.to_string())?;
        temp.flush().map_err(|e| e.to_string())?;
        temp.persist(final_ref).map_err(|e| e.to_string())?;
        Ok(final_path)
    })();

    match rendered {
        Ok(path) => to_jstring(&mut env, &path),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_extractFile<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    request_json: JString<'local>,
    token_id: jlong,
    callback: JObject<'local>,
) -> jstring {
    let req_str = match env.get_string(&request_json) {
        Ok(s) => s.to_string_lossy().into_owned(),
        Err(err) => {
            let resp = MobileExtractResponse {
                ok: false,
                cancelled: false,
                output_dir: String::new(),
                extracted_files: Vec::new(),
                skipped_count: 0,
                error: Some(format!("Invalid request JSON: {err}")),
            };
            return to_jstring(&mut env, &serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let req: MobileExtractRequest = match serde_json::from_str(&req_str) {
        Ok(req) => req,
        Err(err) => {
            let resp = MobileExtractResponse {
                ok: false,
                cancelled: false,
                output_dir: String::new(),
                extracted_files: Vec::new(),
                skipped_count: 0,
                error: Some(format!("Failed to parse request JSON: {err}")),
            };
            return to_jstring(&mut env, &serde_json::to_string(&resp).unwrap_or_default());
        }
    };

    let guard = match CancelGuard::register(token_id) {
        Ok(guard) => guard,
        Err(error) => return jni_failure(&mut env, error),
    };
    let mut callback_error = None;
    let response = execute_mobile_extract(&req, Some(guard.flag.as_ref()), &mut |progress| {
        if callback.is_null() {
            return;
        }
        let sent = env.with_local_frame(4, |env| -> jni::errors::Result<()> {
            let entry = env.new_string(progress.entry_path)?;
            env.call_method(
                &callback,
                "onProgress",
                "(IILjava/lang/String;)V",
                &[
                    JValue::Int(progress.current as i32),
                    JValue::Int(progress.total as i32),
                    JValue::Object(&entry),
                ],
            )?;
            if env.exception_check()? {
                return Err(jni::errors::Error::JavaException);
            }
            Ok(())
        });
        if let Err(error) = sent {
            guard.flag.store(true, Ordering::Relaxed);
            callback_error = Some(error);
        }
    });
    if let Some(error) = callback_error {
        return jni_failure(&mut env, &error.to_string());
    }

    let json = serde_json::to_string(&response).unwrap_or_else(|_| {
        r#"{"ok":false,"cancelled":false,"outputDir":"","extractedFiles":[],"skippedCount":0,"error":"JSON serialization failed"}"#.to_owned()
    });
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_cancelExtraction<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    token_id: jlong,
) {
    request_cancel(token_id);
}

#[cfg(any(target_os = "linux", target_os = "android"))]
fn unlink_regular_if_unchanged(
    path: &str,
    expected_dev: i64,
    expected_ino: i64,
    expected_size: i64,
    expected_mtime_sec: i64,
    expected_mtime_nsec: i64,
) -> bool {
    use std::ffi::CString;
    if !path.starts_with('/') || path.contains('\0') || expected_size < 0 || expected_mtime_nsec < 0 {
        return false;
    }
    let segments: Vec<&str> = path.split('/').filter(|s| !s.is_empty()).collect();
    if segments.is_empty() || segments.iter().any(|&s| s == "." || s == "..") {
        return false;
    }
    let Some(root_c) = CString::new("/").ok() else {
        return false;
    };
    let mut dir_fd = unsafe {
        libc::open(
            root_c.as_ptr(),
            libc::O_PATH | libc::O_CLOEXEC | libc::O_NOFOLLOW | libc::O_DIRECTORY,
        )
    };
    if dir_fd < 0 {
        return false;
    }
    for part in &segments[..segments.len() - 1] {
        let Ok(part_c) = CString::new(*part) else {
            unsafe { libc::close(dir_fd) };
            return false;
        };
        let next_fd = unsafe {
            libc::openat(
                dir_fd,
                part_c.as_ptr(),
                libc::O_PATH | libc::O_CLOEXEC | libc::O_NOFOLLOW | libc::O_DIRECTORY,
            )
        };
        unsafe { libc::close(dir_fd) };
        if next_fd < 0 {
            return false;
        }
        dir_fd = next_fd;
    }
    let Ok(leaf_c) = CString::new(*segments.last().unwrap()) else {
        unsafe { libc::close(dir_fd) };
        return false;
    };
    let matches_source = |fd, name: &std::ffi::CStr| {
        let mut stat_buf: libc::stat = unsafe { std::mem::zeroed() };
        if unsafe { libc::fstatat(fd, name.as_ptr(), &mut stat_buf, libc::AT_SYMLINK_NOFOLLOW) }
            != 0
        {
            return false;
        }
        let is_regular = (stat_buf.st_mode as u32 & libc::S_IFMT as u32) == libc::S_IFREG as u32;
        let matches_dev = (stat_buf.st_dev as u64) == (expected_dev as u64);
        let matches_ino = (stat_buf.st_ino as u64) == (expected_ino as u64);
        let matches_size = (stat_buf.st_size as i64) == expected_size;
        let matches_mtime = (stat_buf.st_mtime as i64) == expected_mtime_sec
            && (stat_buf.st_mtime_nsec as i64) == expected_mtime_nsec;
        is_regular && matches_dev && matches_ino && matches_size && matches_mtime
    };
    let unlinked = matches_source(dir_fd, &leaf_c)
        && isolate_and_unlink(dir_fd, &leaf_c, matches_source);
    unsafe { libc::close(dir_fd) };
    unlinked
}

#[cfg(any(target_os = "linux", target_os = "android"))]
fn isolate_and_unlink(
    source_fd: libc::c_int,
    leaf: &std::ffi::CStr,
    matches_source: impl Fn(libc::c_int, &std::ffi::CStr) -> bool,
) -> bool {
    use std::os::unix::ffi::OsStrExt;
    use std::os::unix::fs::PermissionsExt;

    let anchored_parent = format!("/proc/self/fd/{source_fd}");
    let Ok(temp) = tempfile::Builder::new()
        .prefix(".repkg-import-recovery-")
        .permissions(fs::Permissions::from_mode(0o700))
        .tempdir_in(anchored_parent)
    else {
        return false;
    };
    // A mismatched file must survive even if restoration fails or a new file occupies its name.
    let recovery = temp.keep();
    let name = std::ffi::CString::new(recovery.file_name().unwrap().as_bytes()).unwrap();
    let recovery_fd = unsafe {
        libc::openat(
            source_fd,
            name.as_ptr(),
            libc::O_PATH | libc::O_CLOEXEC | libc::O_NOFOLLOW | libc::O_DIRECTORY,
        )
    };
    let mut removed = false;
    if recovery_fd >= 0 {
        if unsafe { libc::renameat(source_fd, leaf.as_ptr(), recovery_fd, leaf.as_ptr()) } == 0 {
            removed = matches_source(recovery_fd, leaf)
                && unsafe { libc::unlinkat(recovery_fd, leaf.as_ptr(), 0) } == 0;
            if !removed {
                unsafe {
                    libc::syscall(
                        libc::SYS_renameat2,
                        recovery_fd,
                        leaf.as_ptr(),
                        source_fd,
                        leaf.as_ptr(),
                        libc::RENAME_NOREPLACE,
                    );
                }
            }
        }
        unsafe { libc::close(recovery_fd) };
    }
    unsafe { libc::unlinkat(source_fd, name.as_ptr(), libc::AT_REMOVEDIR) };
    removed
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
fn unlink_regular_if_unchanged(
    _path: &str,
    _expected_dev: i64,
    _expected_ino: i64,
    _expected_size: i64,
    _expected_mtime_sec: i64,
    _expected_mtime_nsec: i64,
) -> bool {
    false
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_unlinkRegularIfUnchanged<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    expected_dev: jlong,
    expected_ino: jlong,
    expected_size: jlong,
    expected_mtime_sec: jlong,
    expected_mtime_nsec: jlong,
) -> jboolean {
    let ok = env
        .get_string(&path)
        .ok()
        .map(|s| {
            unlink_regular_if_unchanged(
                s.to_string_lossy().as_ref(),
                expected_dev,
                expected_ino,
                expected_size,
                expected_mtime_sec,
                expected_mtime_nsec,
            )
        })
        .unwrap_or(false);
    if ok {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn early_cancel_survives_registration_and_duplicate_keeps_original() {
        let token = -1;
        request_cancel(token);
        let guard = CancelGuard::register(token).unwrap();
        assert!(guard.flag.load(Ordering::Relaxed));
        assert!(CancelGuard::register(token).is_err());
        assert!(Arc::ptr_eq(
            &cancel_registry().lock().unwrap().active[&token],
            &guard.flag
        ));
        drop(guard);
        assert!(!cancel_registry()
            .lock()
            .unwrap()
            .active
            .contains_key(&token));
    }

    #[test]
    fn disk_metadata_limit_rejects_one_byte_over_budget() {
        let temp = tempfile::tempdir().unwrap();
        let project = temp.path().join("project.json");
        fs::write(&project, b"1234").unwrap();
        assert_eq!(read_bounded(&project, 4).unwrap(), b"1234");
        assert!(read_bounded(&project, 3).is_none());
    }

    #[test]
    fn supplemental_files_preserve_archive_outputs() {
        let temp = tempfile::tempdir().unwrap();
        let staging = temp.path().join("staging");
        fs::create_dir(&staging).unwrap();
        fs::write(staging.join("project.json"), b"archive project").unwrap();
        fs::write(staging.join("preview.png"), b"archive preview").unwrap();
        fs::write(temp.path().join("preview.png"), b"disk preview").unwrap();
        let project = serde_json::json!({ "preview": "preview.png" });
        copy_project_files_to_staging(
            ProjectSource::Disk(temp.path()),
            &staging,
            b"disk project",
            Some(&project),
        )
        .unwrap();
        assert_eq!(
            fs::read(staging.join("project.json")).unwrap(),
            b"archive project"
        );
        assert_eq!(
            fs::read(staging.join("preview.png")).unwrap(),
            b"archive preview"
        );
    }

    use repkg_core::package::{write_package, Package, PackageEntry};

    #[test]
    fn mobile_extract_supports_project_name_flatten_and_copy_project() {
        let root = tempfile::tempdir().unwrap();
        let pkg_path = root.path().join("demo.mpkg");
        let project_json = r#"{"title":"Sunset: Harbor?","preview":"preview.png"}"#;
        let mut pkg = Package {
            magic: "PKGV0018".into(),
            entries: vec![
                PackageEntry::new("project.json".into(), project_json.as_bytes().to_vec()),
                PackageEntry::new("preview.png".into(), b"PNGDATA".to_vec()),
                PackageEntry::new("dir1/asset.txt".into(), b"first".to_vec()),
                PackageEntry::new("dir2/asset.txt".into(), b"second".to_vec()),
            ],
            data_start: 0,
        };
        write_package(&mut fs::File::create(&pkg_path).unwrap(), &mut pkg).unwrap();

        let out_dir = root.path().join("out");
        let req = MobileExtractRequest {
            input_path: pkg_path.to_string_lossy().into_owned(),
            output_dir: out_dir.to_string_lossy().into_owned(),
            staging_dir: None,
            selection: None,
            filter_mode: "all".into(),
            filter_exts: vec![],
            no_tex_convert: false,
            keep_raw_tex: false,
            write_tex_json: false,
            copy_project_files: true,
            create_folder_per_wallpaper: true,
            use_project_name: true,
            ignore_dir_structure: true,
            overwrite_files: false,
            fallback_folder_name: Some("fallback".into()),
        };

        let mut progress_count = 0usize;
        let resp = execute_mobile_extract(&req, None, &mut |_| {
            progress_count += 1;
        });

        assert!(resp.ok, "unexpected error: {:?}", resp.error);
        assert!(!resp.cancelled);
        assert_eq!(progress_count, 4);

        let dest = PathBuf::from(&resp.output_dir);
        assert_eq!(
            dest.file_name().unwrap().to_str().unwrap(),
            "Sunset_ Harbor_"
        );
        assert!(dest.join("project.json").is_file());
        assert!(dest.join("preview.png").is_file());
        assert!(dest.join("asset.txt").is_file());
        assert!(dest.join("asset_1.txt").is_file());

        let selected = MobileExtractRequest {
            selection: Some(repkg_core::browser::Selection {
                version: repkg_core::browser::list(&pkg_path).unwrap().version,
                indices: vec![3],
            }),
            output_dir: root.path().join("partial").to_string_lossy().into_owned(),
            filter_mode: "media".into(),
            ..req
        };
        let resp = execute_mobile_extract(&selected, None, &mut |_| {});
        assert!(resp.ok, "{:?}", resp.error);
        assert_eq!(resp.extracted_files.len(), 1);
        assert_eq!(fs::read(PathBuf::from(resp.output_dir).join("asset.txt")).unwrap(), b"second");
    }

    #[test]
    fn mobile_extract_cancel_stops_cleanly_without_leaving_output() {
        let root = tempfile::tempdir().unwrap();
        let pkg_path = root.path().join("cancel.pkg");
        let mut pkg = Package {
            magic: "PKGV0001".into(),
            entries: vec![
                PackageEntry::new("one.txt".into(), b"1".to_vec()),
                PackageEntry::new("two.txt".into(), b"2".to_vec()),
            ],
            data_start: 0,
        };
        write_package(&mut fs::File::create(&pkg_path).unwrap(), &mut pkg).unwrap();

        let out_dir = root.path().join("out");
        let req = MobileExtractRequest {
            input_path: pkg_path.to_string_lossy().into_owned(),
            output_dir: out_dir.to_string_lossy().into_owned(),
            staging_dir: None,
            selection: None,
            filter_mode: "all".into(),
            filter_exts: vec![],
            no_tex_convert: false,
            keep_raw_tex: false,
            write_tex_json: false,
            copy_project_files: false,
            create_folder_per_wallpaper: true,
            use_project_name: false,
            ignore_dir_structure: false,
            overwrite_files: true,
            fallback_folder_name: Some("cancel_folder".into()),
        };

        let flag = AtomicBool::new(false);
        let resp = execute_mobile_extract(&req, Some(&flag), &mut |p| {
            if p.current == 1 {
                flag.store(true, Ordering::Relaxed);
            }
        });
        assert!(!resp.ok);
        assert!(resp.cancelled);
        assert!(!out_dir.join("cancel_folder").exists());
    }

    #[test]
    fn mobile_inspection_serializes_bounded_preview_candidates_in_order() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("scene.pkg");
        let mut package = Package {
            magic: "PKGV0001".into(),
            entries: [
                "materials/background.tex",
                "cover.png",
                "materials/bg_mask.tex",
                "effects/particle.tex",
            ]
            .into_iter()
            .map(|name| PackageEntry::new(name.into(), vec![1]))
            .collect(),
            data_start: 0,
        };
        write_package(&mut fs::File::create(&path).unwrap(), &mut package).unwrap();
        let response = MobileInspectResponse {
            ok: true,
            inspection: Some(inspect_package_summary(&path).unwrap()),
            error: None,
        };
        let json = serde_json::to_value(response).unwrap();
        assert_eq!(
            json["inspection"]["preview_candidates"],
            serde_json::json!(["materials/background.tex", "cover.png", "materials/bg_mask.tex"])
        );
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn isolation_retains_both_files_when_original_name_is_reused() {
        use std::os::fd::AsRawFd;

        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("source.pkg");
        fs::write(&path, "unmatched package").unwrap();
        let parent = fs::File::open(dir.path()).unwrap();
        let leaf = std::ffi::CString::new("source.pkg").unwrap();
        assert!(!isolate_and_unlink(parent.as_raw_fd(), &leaf, |_, _| {
            assert!(!path.exists());
            fs::write(&path, "new package").unwrap();
            false
        }));
        let retained = fs::read_dir(dir.path()).unwrap().flatten()
            .find(|entry| entry.file_type().unwrap().is_dir()).unwrap();
        assert_eq!(fs::read_to_string(path).unwrap(), "new package");
        assert_eq!(fs::read_to_string(retained.path().join("source.pkg")).unwrap(), "unmatched package");
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn unlink_refuses_replacement_inode_and_symlink_ancestor() {
        use std::os::unix::fs::{symlink, MetadataExt};

        let dir = tempfile::tempdir().unwrap();
        let source = dir.path().join("source.pkg");
        fs::write(&source, "old package").unwrap();
        let opened = fs::File::open(&source).unwrap();
        let identity = opened.metadata().unwrap();
        let unlink = |path: &Path| {
            unlink_regular_if_unchanged(
                path.to_str().unwrap(),
                identity.dev() as i64,
                identity.ino() as i64,
                identity.size() as i64,
                identity.mtime(),
                identity.mtime_nsec(),
            )
        };
        let moved = dir.path().join("moved.pkg");
        fs::rename(&source, &moved).unwrap();
        fs::write(&source, "new package").unwrap();
        assert!(!unlink(&source));
        assert_eq!(fs::read_to_string(&source).unwrap(), "new package");

        let alias = dir.path().join("alias");
        symlink(dir.path(), &alias).unwrap();
        assert!(!unlink(&alias.join("moved.pkg")));
        assert!(moved.is_file());
        assert!(unlink(&moved));
        assert!(!moved.exists());
    }
}

use crate::{jni_failure, to_jstring, CancelGuard};
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jlong, jstring};
use jni::JNIEnv;
use repkg_core::pack::{
    self, ConflictPolicy, EntryReplacement, PackDirectoryInfo, PackMediaReport,
    PackPackageOptions, PackPackageReport, PackProgress, PackTexOptions, PackageVerification,
    RepackRequest,
};
use repkg_core::tex_types::TexFormat;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MobileTexOptions {
    pub format: i32,
    pub lz4: bool,
    #[serde(default)]
    pub no_gif: bool,
}

impl MobileTexOptions {
    fn convert(&self) -> Result<PackTexOptions, String> {
        if ![0, 1, 8, 9].contains(&self.format) {
            return Err(format!("Unsupported TEX format: {}", self.format));
        }
        Ok(PackTexOptions {
            format: TexFormat::try_from(self.format).map_err(|e| e.to_string())?,
            lz4: self.lz4,
            no_gif: self.no_gif,
            ..Default::default()
        })
    }
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MobilePackMediaRequest {
    pub inputs: Vec<PathBuf>,
    pub output_dir: PathBuf,
    pub options: MobileTexOptions,
    pub conflict: ConflictPolicy,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MobilePackDirectoryRequest {
    pub input_dir: PathBuf,
    pub output_path: PathBuf,
    pub format: String,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MobileReplacement {
    pub index: usize,
    pub source: PathBuf,
    pub encode: bool,
    pub options: MobileTexOptions,
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MobileRepackRequest {
    pub source_path: PathBuf,
    pub version: String,
    pub output_path: PathBuf,
    pub replacements: Vec<MobileReplacement>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ApiResponse<T: Serialize> {
    ok: bool,
    data: Option<T>,
    error: Option<String>,
}

impl<T: Serialize> ApiResponse<T> {
    fn from_result(result: Result<T, String>) -> Self {
        match result {
            Ok(data) => Self {
                ok: true,
                data: Some(data),
                error: None,
            },
            Err(error) => Self {
                ok: false,
                data: None,
                error: Some(error),
            },
        }
    }

    fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_else(|_| {
            r#"{"ok":false,"data":null,"error":"JSON serialization failed"}"#.to_owned()
        })
    }
}

pub fn execute_pack_media(
    req: &MobilePackMediaRequest,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(PackProgress<'_>),
) -> Result<PackMediaReport, String> {
    let options = req.options.convert()?;
    pack::pack_media_batch(
        &req.inputs,
        &req.output_dir,
        &options,
        req.conflict,
        cancel,
        on_progress,
    )
    .map_err(|e| e.to_string())
}

pub fn execute_pack_directory(
    req: &MobilePackDirectoryRequest,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(PackProgress<'_>),
) -> Result<PackPackageReport, String> {
    if !matches!(req.format.as_str(), "pkg" | "mpkg") {
        return Err(format!("Unsupported package format: {}", req.format));
    }
    let mpkg = req.format == "mpkg";
    pack::pack_directory_with_hooks(
        &req.input_dir,
        &req.output_path,
        &PackPackageOptions {
            magic: Some(if mpkg { pack::MPKG_MAGIC } else { pack::PKG_MAGIC }.into()),
            mpkg,
        },
        cancel,
        on_progress,
    )
    .map_err(|e| e.to_string())
}

pub fn execute_repack(
    req: &MobileRepackRequest,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(PackProgress<'_>),
) -> Result<PackPackageReport, String> {
    let replacements = req
        .replacements
        .iter()
        .map(|entry| {
            Ok::<_, String>((
                entry.index,
                if entry.encode {
                    EntryReplacement::EncodeTex {
                        source: entry.source.clone(),
                        options: entry.options.convert()?,
                    }
                } else {
                    EntryReplacement::RawFile(entry.source.clone())
                },
            ))
        })
        .collect::<Result<Vec<_>, _>>()?;
    pack::repack_with_replacements(
        &RepackRequest {
            source_package: req.source_path.clone(),
            expected_version: req.version.clone(),
            output_path: req.output_path.clone(),
            replacements,
        },
        cancel,
        on_progress,
    )
    .map_err(|e| e.to_string())
}

fn run_with_progress<Req, Resp>(
    mut env: JNIEnv<'_>,
    request_json: JString<'_>,
    token_id: jlong,
    callback: JObject<'_>,
    action: impl FnOnce(&Req, Option<&AtomicBool>, &mut dyn FnMut(PackProgress<'_>)) -> Result<Resp, String>,
) -> jstring
where
    Req: for<'de> Deserialize<'de>,
    Resp: Serialize,
{
    let req_str = match env.get_string(&request_json) {
        Ok(s) => s.to_string_lossy().into_owned(),
        Err(err) => {
            return to_jstring(
                &mut env,
                &ApiResponse::<Resp>::from_result(Err(format!("Invalid request JSON: {err}"))).to_json(),
            );
        }
    };
    let req: Req = match serde_json::from_str(&req_str) {
        Ok(req) => req,
        Err(err) => {
            return to_jstring(
                &mut env,
                &ApiResponse::<Resp>::from_result(Err(format!("Failed to parse request JSON: {err}")))
                    .to_json(),
            );
        }
    };
    let guard = match CancelGuard::register(token_id) {
        Ok(guard) => guard,
        Err(error) => return jni_failure(&mut env, error),
    };
    let mut callback_error = None;
    let result = action(&req, Some(guard.flag.as_ref()), &mut |progress| {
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
    to_jstring(&mut env, &ApiResponse::from_result(result).to_json())
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_inspectPackDirectory<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let result: Result<PackDirectoryInfo, String> = env
        .get_string(&path)
        .map_err(|e| format!("Invalid path string: {e}"))
        .and_then(|s| pack::inspect_directory(Path::new(s.to_string_lossy().as_ref())).map_err(|e| e.to_string()));
    to_jstring(&mut env, &ApiResponse::from_result(result).to_json())
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_verifyPackage<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let result: Result<PackageVerification, String> = env
        .get_string(&path)
        .map_err(|e| format!("Invalid path string: {e}"))
        .and_then(|s| pack::verify_package(Path::new(s.to_string_lossy().as_ref())).map_err(|e| e.to_string()));
    to_jstring(&mut env, &ApiResponse::from_result(result).to_json())
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_analyzePackage<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
) -> jstring {
    let result: Result<repkg_core::analyze::PackageAnalysis, String> = env
        .get_string(&path)
        .map_err(|e| format!("Invalid path string: {e}"))
        .and_then(|s| repkg_core::analyze::analyze_package(Path::new(s.to_string_lossy().as_ref())).map_err(|e| e.to_string()));
    to_jstring(&mut env, &ApiResponse::from_result(result).to_json())
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_packMediaBatch<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    request_json: JString<'local>,
    token_id: jlong,
    callback: JObject<'local>,
) -> jstring {
    run_with_progress(env, request_json, token_id, callback, execute_pack_media)
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_packDirectory<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    request_json: JString<'local>,
    token_id: jlong,
    callback: JObject<'local>,
) -> jstring {
    run_with_progress(env, request_json, token_id, callback, execute_pack_directory)
}

#[no_mangle]
pub extern "system" fn Java_com_naihe_repkggui_core_NativeRepkg_repackPackage<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    request_json: JString<'local>,
    token_id: jlong,
    callback: JObject<'local>,
) -> jstring {
    run_with_progress(env, request_json, token_id, callback, execute_repack)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    #[test]
    fn mobile_pack_media_directory_verify_and_repack_round_trip() {
        let root = tempfile::tempdir().unwrap();
        let src_dir = root.path().join("media");
        let tex_out = root.path().join("tex_out");
        fs::create_dir_all(&src_dir).unwrap();
        let png = src_dir.join("cover.png");
        let img_bytes = {
            // Minimal valid 1x1 PNG created via repkg_core round-trip
            let tex = repkg_core::tex_types::Tex {
                header: repkg_core::tex_types::TexHeader {
                    format: TexFormat::Rgba8888,
                    flags: repkg_core::tex_types::TexFlags::NONE,
                    texture_width: 1,
                    texture_height: 1,
                    image_width: 1,
                    image_height: 1,
                    unknown: 0,
                },
                version: repkg_core::tex_types::TexImageContainerVersion::V2,
                image_format: repkg_core::tex_types::FreeImageFormat::Unknown,
                images: vec![repkg_core::tex_types::TexImage {
                    mipmaps: vec![repkg_core::tex_types::TexMipmap {
                        width: 1,
                        height: 1,
                        format: repkg_core::tex_types::MipmapFormat::Rgba8888,
                        lz4: false,
                        decompressed_length: 4,
                        stored_length: 4,
                        condition_json: None,
                        bytes: Some(vec![20, 40, 60, 255]),
                    }],
                }],
                animation: None,
            };
            repkg_core::tex_converter::convert_tex(&tex).unwrap().bytes.into_owned()
        };
        fs::write(&png, &img_bytes).unwrap();

        let media_req = MobilePackMediaRequest {
            inputs: vec![png.clone()],
            output_dir: tex_out.clone(),
            options: MobileTexOptions { format: 1, lz4: true, no_gif: false },
            conflict: ConflictPolicy::Skip,
        };
        let report = execute_pack_media(&media_req, None, &mut |_| {}).unwrap();
        assert_eq!(report.completed, 1);
        assert!(tex_out.join("cover.tex").is_file());

        let pkg_out = root.path().join("pack.mpkg");
        let dir_req = MobilePackDirectoryRequest {
            input_dir: tex_out.clone(),
            output_path: pkg_out.clone(),
            format: "mpkg".into(),
        };
        let pkg_report = execute_pack_directory(&dir_req, None, &mut |_| {}).unwrap();
        assert_eq!(pkg_report.magic, "PKGM0019");
        assert_eq!(pkg_report.entries, 1);
        assert!(pkg_report.verified);

        let verified = pack::verify_package(&pkg_out).unwrap();
        assert_eq!(verified.magic, "PKGM0019");
        assert_eq!(verified.entries, 1);
        assert_eq!(verified.sha256.len(), 64);

        let listed = repkg_core::browser::list(&pkg_out).unwrap();
        let edited = root.path().join("pack.edited.mpkg");
        let repack_req = MobileRepackRequest {
            source_path: pkg_out,
            version: listed.version,
            output_path: edited.clone(),
            replacements: vec![MobileReplacement {
                index: 0,
                source: png,
                encode: true,
                options: MobileTexOptions { format: 0, lz4: true, no_gif: false },
            }],
        };
        let repacked = execute_repack(&repack_req, None, &mut |_| {}).unwrap();
        assert_eq!(repacked.entries, 1);
        assert!(repacked.verified);
        assert!(pack::verify_package(&edited).is_ok());
    }
}

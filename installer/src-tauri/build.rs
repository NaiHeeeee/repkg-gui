use std::env;
use std::fs;
use std::path::{Path, PathBuf};

fn read_app_version(manifest_dir: &Path) -> String {
    let conf_path = manifest_dir.join("../../src-tauri/tauri.conf.json");
    if let Ok(content) = fs::read_to_string(&conf_path) {
        println!("cargo:rerun-if-changed={}", conf_path.display());
        if let Some(pos) = content.find("\"version\"") {
            let rest = &content[pos + "\"version\"".len()..];
            if let Some(colon) = rest.find(':') {
                let after_colon = rest[colon + 1..].trim_start();
                if let Some(stripped) = after_colon.strip_prefix('"') {
                    if let Some(end_quote) = stripped.find('"') {
                        let ver = stripped[..end_quote].trim();
                        if !ver.is_empty() {
                            return ver.to_string();
                        }
                    }
                }
            }
        }
    }
    env::var("CARGO_PKG_VERSION").unwrap_or_else(|_| "0.9.0".to_string())
}

fn strip_verbatim_prefix(path: PathBuf) -> String {
    let s = path.to_string_lossy().to_string();
    s.strip_prefix(r"\\?\").unwrap_or(&s).to_string()
}

fn resolve_required_asset(env_key: &str, default_path: PathBuf, hint: &str) -> String {
    println!("cargo:rerun-if-env-changed={env_key}");
    let raw_path = match env::var(env_key) {
        Ok(val) if !val.trim().is_empty() => PathBuf::from(val),
        _ => default_path,
    };

    if !raw_path.exists() {
        panic!("Required asset not found at: {}\n{hint}", raw_path.display());
    }

    let canonical = fs::canonicalize(&raw_path).unwrap_or(raw_path);
    let clean_path = strip_verbatim_prefix(canonical);
    println!("cargo:rerun-if-changed={clean_path}");
    clean_path
}

fn main() {
    let manifest_dir =
        PathBuf::from(env::var("CARGO_MANIFEST_DIR").expect("CARGO_MANIFEST_DIR missing"));
    let version = read_app_version(&manifest_dir);
    println!("cargo:rustc-env=REPKG_APP_VERSION={version}");

    let main_exe = resolve_required_asset(
        "REPKG_MAIN_EXE_PATH",
        manifest_dir.join("../../src-tauri/target/release/repkg-gui.exe"),
        "Please build the main app first: pnpm run build:frontend && cargo build --release (in src-tauri)",
    );
    let bin_exe = resolve_required_asset(
        "REPKG_BIN_EXE_PATH",
        manifest_dir.join("../../src-tauri/bin/RePKG.exe"),
        "Expected RePKG.exe inside src-tauri/bin/",
    );

    println!("cargo:rustc-env=REPKG_MAIN_EXE_PATH={main_exe}");
    println!("cargo:rustc-env=REPKG_BIN_EXE_PATH={bin_exe}");

    tauri_build::build();
}

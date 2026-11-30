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

fn main() {
    let manifest_dir = PathBuf::from(env::var("CARGO_MANIFEST_DIR").expect("CARGO_MANIFEST_DIR missing"));
    let version = read_app_version(&manifest_dir);

    println!("cargo:rerun-if-env-changed=REPKG_INNER_SETUP_PATH");
    println!("cargo:rustc-env=REPKG_APP_VERSION={version}");

    let raw_setup_path = match env::var("REPKG_INNER_SETUP_PATH") {
        Ok(val) if !val.trim().is_empty() => PathBuf::from(val),
        _ => manifest_dir.join(format!(
            "../../src-tauri/target/release/bundle/nsis/repkg-gui_{version}_x64-setup.exe"
        )),
    };

    if !raw_setup_path.exists() {
        panic!(
            "Inner NSIS setup not found at: {}\nPlease build the main NSIS package first: pnpm tauri build --bundles nsis",
            raw_setup_path.display()
        );
    }

    let canonical = fs::canonicalize(&raw_setup_path).unwrap_or(raw_setup_path);
    let clean_path = strip_verbatim_prefix(canonical);

    println!("cargo:rerun-if-changed={clean_path}");
    println!("cargo:rustc-env=REPKG_INNER_SETUP_PATH={clean_path}");

    tauri_build::build();
}

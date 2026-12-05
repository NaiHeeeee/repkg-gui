#[path = "src/payload_format.rs"]
mod payload_format;

use flate2::{write::GzEncoder, Compression};
use payload_format::{PAYLOAD_FILES, RECORD_BYTES};
use sha2::{Digest, Sha256};
use std::env;
use std::fs::{self, File};
use std::io::{self, Write};
use std::path::Path;

fn build_payload(directory: &Path, output: &Path, required: bool) -> io::Result<()> {
    for filename in PAYLOAD_FILES {
        println!(
            "cargo:rerun-if-changed={}",
            directory.join(filename).display()
        );
    }
    let mut gzip = GzEncoder::new(
        File::create(output.join("payload.gz"))?,
        Compression::best(),
    );
    let mut index = Vec::with_capacity(PAYLOAD_FILES.len() * RECORD_BYTES);
    // Debug builds can run the installer unit tests without a release payload.
    if required || directory.is_dir() {
        for filename in PAYLOAD_FILES {
            let path = directory.join(filename);
            let bytes = fs::read(&path).map_err(|error| {
                io::Error::new(error.kind(), format!("{}: {error}", path.display()))
            })?;
            if bytes.is_empty() {
                return Err(io::Error::other(format!(
                    "Empty installer payload: {}",
                    path.display()
                )));
            }
            index.extend_from_slice(&(bytes.len() as u64).to_le_bytes());
            index.extend_from_slice(&Sha256::digest(&bytes));
            gzip.write_all(&bytes)?;
        }
    }
    gzip.finish()?;
    fs::write(output.join("payload.index"), index)
}

fn main() {
    let manifest = env::var_os("CARGO_MANIFEST_DIR").expect("CARGO_MANIFEST_DIR");
    let output = env::var_os("OUT_DIR").expect("OUT_DIR");
    println!("cargo:rerun-if-env-changed=REPKG_APP_VERSION");
    let version =
        env::var("REPKG_APP_VERSION").unwrap_or_else(|_| env!("CARGO_PKG_VERSION").to_owned());
    println!("cargo:rustc-env=REPKG_APP_VERSION={version}");
    println!("cargo:rerun-if-env-changed=REPKG_INSTALL_PAYLOAD_DIR");
    let explicit = env::var_os("REPKG_INSTALL_PAYLOAD_DIR");
    let required = explicit.is_some() || env::var("PROFILE").as_deref() == Ok("release");
    let directory = explicit
        .map(std::path::PathBuf::from)
        .unwrap_or_else(|| Path::new(&manifest).join("../../src-tauri/target/installed/payload"));
    build_payload(&directory, Path::new(&output), required).unwrap_or_else(|error| {
        panic!("Cannot build installer payload. Run pnpm run build:installer: {error}")
    });
    tauri_build::build();
}

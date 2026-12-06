use super::binary::read_bytes;
use super::package::{read_package, EntryType, Package};
use super::path_safety::valid_file_name;
use super::tex_reader::{read_tex, DecompressMode};
use super::tex_types::Tex;
use serde::Serialize;
use std::fs::File;
use std::io::{self, BufReader, Seek, SeekFrom};
use std::path::Path;

const MAX_EMBEDDED_PROJECT_BYTES: usize = 4 * 1024 * 1024;
const PREVIEW_FALLBACK_NAMES: &[&str] = &[
    "preview.jpg",
    "preview.jpeg",
    "preview.png",
    "preview.gif",
    "preview.webp",
];

#[derive(Debug, Clone, Serialize)]
pub struct PackageInspection {
    pub magic: String,
    pub entry_count: usize,
    pub tex_count: usize,
    pub total_payload_bytes: u64,
    pub has_embedded_project_json: bool,
    pub embedded_project_json: Option<String>,
    pub embedded_preview_entry: Option<String>,
}

pub fn inspect_package(path: &Path) -> io::Result<Package> {
    read_package(&mut BufReader::new(File::open(path)?), false)
}

pub fn inspect_package_summary(path: &Path) -> io::Result<PackageInspection> {
    let mut reader = BufReader::new(File::open(path)?);
    let package = read_package(&mut reader, false)?;
    let entry_count = package.entries.len();
    let tex_count = package
        .entries
        .iter()
        .filter(|entry| entry.kind == EntryType::Tex)
        .count();
    let total_payload_bytes = package
        .entries
        .iter()
        .map(|entry| u64::from(entry.length))
        .sum();

    let project_entry = package
        .entries
        .iter()
        .find(|entry| entry.path.eq_ignore_ascii_case("project.json"));

    let embedded_project_json = match project_entry {
        Some(entry) if (entry.length as usize) <= MAX_EMBEDDED_PROJECT_BYTES => {
            reader.seek(SeekFrom::Start(
                package.data_start + u64::from(entry.offset),
            ))?;
            let bytes = read_bytes(&mut reader, entry.length as usize)?;
            let stripped = bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes);
            String::from_utf8(stripped.to_vec()).ok()
        }
        _ => None,
    };

    let declared_preview = embedded_project_json
        .as_deref()
        .and_then(|json| serde_json::from_str::<serde_json::Value>(json).ok())
        .and_then(|value| value["preview"].as_str().map(str::to_owned))
        .filter(|name| valid_file_name(name) && !name.eq_ignore_ascii_case("project.json"));

    let embedded_preview_entry = declared_preview
        .as_deref()
        .and_then(|name| {
            package
                .entries
                .iter()
                .find(|entry| entry.path.eq_ignore_ascii_case(name))
                .map(|entry| entry.path.clone())
        })
        .or_else(|| {
            PREVIEW_FALLBACK_NAMES.iter().find_map(|candidate| {
                package
                    .entries
                    .iter()
                    .find(|entry| entry.path.eq_ignore_ascii_case(candidate))
                    .map(|entry| entry.path.clone())
            })
        });

    Ok(PackageInspection {
        magic: package.magic,
        entry_count,
        tex_count,
        total_payload_bytes,
        has_embedded_project_json: project_entry.is_some(),
        embedded_project_json,
        embedded_preview_entry,
    })
}

pub fn inspect_tex(path: &Path) -> io::Result<Tex> {
    read_tex(
        &mut BufReader::new(File::open(path)?),
        false,
        DecompressMode::None,
    )
}

use super::binary::{read_bytes, SectionReader};
use super::package::{read_package, EntryType, Package, PackageEntry};
use super::path_safety::valid_file_name;
use super::tex_reader::{is_auxiliary_preview_texture, read_tex, DecompressMode};
use super::tex_types::{FreeImageFormat, Tex, TexFlags, TexFormat, TexImageContainerVersion};
use serde::Serialize;
use std::fs::File;
use std::io::{self, BufReader, Seek, SeekFrom};
use std::path::Path;

pub(crate) mod scene_preview;

use scene_preview::{normalize_asset_path, SceneTextureUsage, TextureUsage};

const MAX_EMBEDDED_PROJECT_BYTES: usize = 4 * 1024 * 1024;
pub const COMPOSITE_SCENE_PREVIEW_ENTRY: &str = "::scene-composite::";
const PREVIEW_FALLBACK_NAMES: &[&str] = &[
    "preview.jpg",
    "preview.jpeg",
    "preview.png",
    "preview.gif",
    "preview.webp",
];
const IMAGE_ENTRY_EXTENSIONS: &[&str] = &["jpg", "jpeg", "png", "webp", "gif"];
const AUX_TEXTURE_TOKENS: &[&str] = &[
    "mask", "alpha", "opacity", "normal", "nrm", "norm", "bump", "rough", "roughness", "metal",
    "metallic", "specular", "spec", "ao", "occlusion", "height", "disp", "depth", "lut", "noise",
    "cloud", "fog", "smoke", "spark", "particle", "particles", "star", "dust", "rain", "snow",
    "flare", "glow", "light", "bloom", "shadow", "vignette", "gradient", "cursor", "font", "icon",
    "ui", "button", "blur", "caustic", "ripple", "trail", "beam", "lens", "ember", "petal", "leaf",
    "feather", "bubble", "fire", "flame", "lightning", "magic", "circle", "ring", "dot", "spot",
    "brush", "stripe", "grid", "tile", "checker", "util", "generic", "blank", "empty", "solid",
    "palette", "default", "reflection", "cubemap", "irradiance", "brdf", "flowmap", "velocity",
    "distort", "warp", "matte", "stencil", "clip", "cutout", "overlay", "scanline", "chromatic",
    "glitch", "fx", "vfx", "bgmask", "fgmask", "depthmap", "parallax", "heightmap",
    "displacement", "normalmap", "bumpmap", "alphamap", "opacitymap",
];
const AUX_TEXTURE_SUBSTRINGS: &[&str] = &[
    "mask", "opacity", "normal", "_nrm", "_norm", "roughness", "metallic", "specular", "occlusion",
    "particle", "vignette", "gradient", "caustic", "cubemap", "irradiance", "flowmap", "scanline",
    "chromatic", "reflection", "stencil", "cutout", "depth", "depthmap", "parallax",
    "heightmap", "displacement", "normalmap", "bumpmap", "alphamap", "opacitymap",
];
const AUX_TEXTURE_DIRS: &[&str] = &["effects/", "particles/", "shaders/", "fonts/", "models/util/"];
const MAIN_TEXTURE_KEYWORDS: &[&str] = &[
    "background", "bg", "wallpaper", "main", "scene", "hero", "character", "char", "portrait",
    "illustration", "canvas", "cover", "keyvisual", "poster",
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
    pub fallback_preview_entry: Option<String>,
    pub preview_candidates: Vec<String>,
}

#[derive(Debug, Clone, Serialize)]
pub struct TexInspection {
    pub width: u32,
    pub height: u32,
    pub texture_width: u32,
    pub texture_height: u32,
    pub format: String,
    pub container_version: String,
    pub is_gif: bool,
    pub is_video: bool,
    pub mipmap_count: usize,
    pub image_count: usize,
    pub frame_count: usize,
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

    let (scene_usage, has_composite_scene) =
        SceneTextureUsage::read_with_composite(&mut reader, &package);
    let mut tier = |entry: &PackageEntry| {
        let raw_channel_map = entry.kind == EntryType::Tex
            && SectionReader::new(
                &mut reader,
                package.data_start + u64::from(entry.offset),
                u64::from(entry.length),
            )
            .and_then(|mut texture| is_auxiliary_preview_texture(&mut texture))
            .unwrap_or(false);
        preview_candidate_tier(entry, &scene_usage, raw_channel_map)
    };

    let embedded_preview_entry = declared_preview
        .as_deref()
        .and_then(|name| {
            package
                .entries
                .iter()
                .find(|entry| entry.path.eq_ignore_ascii_case(name))
                .filter(|entry| entry.kind != EntryType::Tex || tier(entry) != Some(1))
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

    let ranked = rank_preview_entries(&package.entries, tier);
    let fallback_preview_entry = ranked.first().map(|&path| path.to_owned());
    let composite_entry = has_composite_scene.then_some(COMPOSITE_SCENE_PREVIEW_ENTRY);
    let preview_candidates = embedded_preview_entry
        .iter()
        .map(String::as_str)
        .chain(composite_entry)
        .chain(ranked.into_iter().filter(|path| {
            !embedded_preview_entry.as_deref().is_some_and(|preferred| preferred.eq_ignore_ascii_case(path))
        }))
        .take(MAX_PREVIEW_CANDIDATES + usize::from(has_composite_scene))
        .map(str::to_owned)
        .collect();

    Ok(PackageInspection {
        magic: package.magic,
        entry_count,
        tex_count,
        total_payload_bytes,
        has_embedded_project_json: project_entry.is_some(),
        embedded_project_json,
        embedded_preview_entry,
        fallback_preview_entry,
        preview_candidates,
    })
}

const MAX_PREVIEW_CANDIDATES: usize = 3;

pub fn select_fallback_preview_entry(entries: &[PackageEntry]) -> Option<String> {
    let scene_usage = SceneTextureUsage::default();
    rank_preview_entries(entries, |entry| preview_candidate_tier(entry, &scene_usage, false))
        .first()
        .map(|&path| path.to_owned())
}

fn rank_preview_entries(
    entries: &[PackageEntry],
    mut candidate_tier: impl FnMut(&PackageEntry) -> Option<u8>,
) -> Vec<&str> {
    let mut best = Vec::<((u8, u32), &str)>::with_capacity(MAX_PREVIEW_CANDIDATES + 1);
    for entry in entries.iter().filter(|entry| entry.length > 0) {
        let Some(tier) = candidate_tier(entry) else {
            continue;
        };
        if best.iter().any(|(_, path)| path.eq_ignore_ascii_case(&entry.path)) {
            continue;
        }
        let score = (tier, entry.length);
        let position = best.partition_point(|(existing, _)| *existing >= score);
        if position < MAX_PREVIEW_CANDIDATES {
            best.insert(position, (score, &entry.path));
            best.truncate(MAX_PREVIEW_CANDIDATES);
        }
    }
    best.into_iter().map(|(_, path)| path).collect()
}

fn preview_candidate_tier(
    entry: &PackageEntry,
    scene_usage: &SceneTextureUsage,
    raw_channel_map: bool,
) -> Option<u8> {
    let normalized = normalize_asset_path(&entry.path);
    let file_name = normalized.rsplit('/').next().unwrap_or(&normalized);
    let stem = file_name.rsplit_once('.').map(|(s, _)| s).unwrap_or(file_name);
    let is_aux = is_auxiliary_texture(&normalized, stem);

    if entry.kind == EntryType::Tex {
        if raw_channel_map {
            return Some(1);
        }
        match scene_usage.get(&normalized) {
            Some(TextureUsage::Primary) => return Some(5),
            Some(TextureUsage::Auxiliary) => return Some(1),
            Some(TextureUsage::LayerInput) | None => {}
        }
        let in_preferred_dir = normalized.starts_with("materials/") || !normalized.contains('/');
        let is_main = matches_main_texture(stem);
        return Some(match (is_aux, in_preferred_dir && is_main) {
            (false, true) => 4,
            (false, false) => 3,
            (true, _) => 1,
        });
    }

    let ext = file_name.rsplit_once('.').map(|(_, e)| e).unwrap_or("");
    if IMAGE_ENTRY_EXTENSIONS.contains(&ext) {
        return Some(if is_aux { 0 } else { 2 });
    }
    None
}

pub(crate) fn is_auxiliary_texture(normalized_path: &str, stem: &str) -> bool {
    if AUX_TEXTURE_DIRS
        .iter()
        .any(|dir| normalized_path.starts_with(dir) || normalized_path.contains(&format!("/{dir}")))
    {
        return true;
    }
    if AUX_TEXTURE_SUBSTRINGS
        .iter()
        .any(|kw| stem.contains(kw))
    {
        return true;
    }
    stem.split(|c: char| !c.is_ascii_alphanumeric())
        .any(|token| AUX_TEXTURE_TOKENS.contains(&token))
}

fn matches_main_texture(stem: &str) -> bool {
    stem.split(|c: char| !c.is_ascii_alphanumeric())
        .any(|token| MAIN_TEXTURE_KEYWORDS.contains(&token))
        || MAIN_TEXTURE_KEYWORDS
            .iter()
            .filter(|kw| kw.len() >= 4)
            .any(|kw| stem.contains(kw))
}

pub fn inspect_tex(path: &Path) -> io::Result<Tex> {
    read_tex(
        &mut BufReader::new(File::open(path)?),
        false,
        DecompressMode::None,
    )
}

pub fn inspect_tex_summary(path: &Path) -> io::Result<TexInspection> {
    let tex = inspect_tex(path)?;
    let is_gif = tex.header.flags.contains(TexFlags::IS_GIF);
    let is_video = tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
        || tex.image_format == FreeImageFormat::Mp4;
    let format = if is_video {
        "MP4".to_owned()
    } else if is_gif {
        "GIF".to_owned()
    } else if tex.image_format != FreeImageFormat::Unknown {
        tex.image_format
            .extension()
            .unwrap_or("IMG")
            .to_ascii_uppercase()
    } else {
        match tex.header.format {
            TexFormat::Rgba8888 => "RGBA8888",
            TexFormat::Rgb888 => "RGB888",
            TexFormat::Etc2Rgb8 => "ETC2_RGB8",
            TexFormat::Dxt5 => "DXT5",
            TexFormat::Etc2Rgba8 => "ETC2_RGBA8",
            TexFormat::Dxt3 => "DXT3",
            TexFormat::Dxt1 => "DXT1",
            TexFormat::Rg88 => "RG88",
            TexFormat::R8 => "R8",
            TexFormat::Dxt1a => "DXT1A",
        }
        .to_owned()
    };
    let container_version = match tex.version {
        TexImageContainerVersion::V1 => "TEXB0001",
        TexImageContainerVersion::V2 => "TEXB0002",
        TexImageContainerVersion::V3 => "TEXB0003",
        TexImageContainerVersion::V4 => "TEXB0004",
    }
    .to_owned();
    let (width, height) = if let Some(anim) = &tex.animation {
        if anim.width > 0 && anim.height > 0 {
            (anim.width, anim.height)
        } else {
            (tex.header.image_width, tex.header.image_height)
        }
    } else {
        (tex.header.image_width, tex.header.image_height)
    };
    let mipmap_count = tex.images.first().map(|img| img.mipmaps.len()).unwrap_or(0);
    let frame_count = tex.animation.as_ref().map(|a| a.frames.len()).unwrap_or(0);
    Ok(TexInspection {
        width,
        height,
        texture_width: tex.header.texture_width,
        texture_height: tex.header.texture_height,
        format,
        container_version,
        is_gif,
        is_video,
        mipmap_count,
        image_count: tex.images.len(),
        frame_count,
    })
}

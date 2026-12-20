use crate::binary::{read_bytes, SectionReader};
use crate::package::{read_package, EntryType, Package};
use crate::tex_reader::read_tex_headers;
use crate::tex_types::{FreeImageFormat, TexFlags, TexFormat};
use serde::Serialize;
use serde_json::Value;
use std::collections::{HashMap, HashSet, VecDeque};
use std::fs::File;
use std::io::{self, BufReader, Seek, SeekFrom};
use std::path::Path;

const MAX_JSON_DOC_BYTES: usize = 4 * 1024 * 1024;
const MAX_TOTAL_JSON_BYTES: usize = 12 * 1024 * 1024;
const MAX_DEPENDENCY_EDGES: usize = 2000;
const MAX_LARGEST_ENTRIES: usize = 20;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct KindSizeBucket {
    pub kind: &'static str,
    pub count: usize,
    pub bytes: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AnalysisEntryRef {
    pub index: usize,
    pub path: String,
    pub kind: &'static str,
    pub size: u32,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct TextureResolutionInfo {
    pub index: usize,
    pub path: String,
    pub size: u32,
    pub width: u32,
    pub height: u32,
    pub texture_width: u32,
    pub texture_height: u32,
    pub format: String,
    pub is_gif: bool,
    pub is_video: bool,
    pub mipmap_count: usize,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AssetDependency {
    pub source: String,
    pub target: String,
    pub resolved: bool,
    pub target_index: Option<usize>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PackageAnalysis {
    pub magic: String,
    pub total_entries: usize,
    pub total_bytes: u64,
    pub has_scene_json: bool,
    pub size_by_kind: Vec<KindSizeBucket>,
    pub largest_entries: Vec<AnalysisEntryRef>,
    pub textures: Vec<TextureResolutionInfo>,
    pub dependencies: Vec<AssetDependency>,
    pub unused_entries: Vec<AnalysisEntryRef>,
    pub unused_bytes: u64,
}

fn entry_kind(path: &str) -> &'static str {
    match crate::extension(Path::new(path)).as_str() {
        "tex" => "tex",
        "jpg" | "jpeg" | "png" | "bmp" | "gif" | "webp" => "image",
        "mp4" | "m4v" | "webm" | "mov" | "mkv" | "avi" | "3gp" => "video",
        "mp3" | "ogg" | "opus" | "wav" | "flac" | "m4a" | "aac" | "weba" => "audio",
        "txt" | "json" | "js" | "glsl" | "vert" | "frag" | "xml" | "css" | "html" | "md"
        | "ini" | "vsh" | "fsh" => "text",
        _ => "other",
    }
}

fn format_label(format: TexFormat, embedded: FreeImageFormat, is_video: bool) -> String {
    if is_video || embedded == FreeImageFormat::Mp4 {
        return "MP4".to_owned();
    }
    match embedded {
        FreeImageFormat::Png => "PNG".to_owned(),
        FreeImageFormat::Jpeg => "JPEG".to_owned(),
        FreeImageFormat::Gif => "GIF".to_owned(),
        FreeImageFormat::Bmp => "BMP".to_owned(),
        _ => match format {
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
        .to_owned(),
    }
}

fn normalize_path(raw: &str) -> String {
    let normalized = raw.trim().replace('\\', "/");
    normalized.trim_start_matches("./").trim_start_matches('/').to_lowercase()
}

fn read_json_entry(
    reader: &mut BufReader<File>,
    package: &Package,
    index: usize,
    budget: &mut usize,
) -> Option<Value> {
    let entry = package.entries.get(index)?;
    let len = entry.length as usize;
    if len == 0 || len > MAX_JSON_DOC_BYTES || len > *budget {
        return None;
    }
    *budget -= len;
    reader
        .seek(SeekFrom::Start(package.data_start + u64::from(entry.offset)))
        .ok()?;
    let bytes = read_bytes(reader, len).ok()?;
    let clean = bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes);
    serde_json::from_slice(clean).ok()
}

fn resolve_target(
    raw: &str,
    default_dir: &str,
    default_exts: &[&str],
    index_by_path: &HashMap<String, usize>,
) -> Option<usize> {
    let norm = normalize_path(raw);
    if norm.is_empty() {
        return None;
    }
    let mut candidates = Vec::with_capacity(6);
    candidates.push(norm.clone());
    if !default_dir.is_empty() && !norm.starts_with(default_dir) {
        candidates.push(format!("{default_dir}{norm}"));
    }
    for ext in default_exts {
        if !norm.ends_with(ext) {
            candidates.push(format!("{norm}{ext}"));
            if !default_dir.is_empty() && !norm.starts_with(default_dir) {
                candidates.push(format!("{default_dir}{norm}{ext}"));
            }
        }
    }
    candidates
        .into_iter()
        .find_map(|cand| index_by_path.get(&cand).copied())
}

fn extract_string_val(value: &Value) -> Option<&str> {
    value
        .as_str()
        .or_else(|| value.get("value").and_then(Value::as_str))
        .map(str::trim)
        .filter(|s| !s.is_empty())
}

fn record_ref(
    raw: &str,
    default_dir: &str,
    exts: &[&str],
    index_by_path: &HashMap<String, usize>,
    out: &mut Vec<(String, Option<usize>)>,
) {
    if raw.is_empty() || raw.starts_with("_rt_") {
        return;
    }
    let resolved = resolve_target(raw, default_dir, exts, index_by_path);
    out.push((raw.replace('\\', "/"), resolved));
}

fn collect_refs_from_json(
    source_path: &str,
    doc: &Value,
    index_by_path: &HashMap<String, usize>,
    out: &mut Vec<(String, Option<usize>)>,
) {
    if source_path.eq_ignore_ascii_case("project.json") {
        if let Some(file) = doc.get("file").and_then(extract_string_val) {
            record_ref(file, "", &[".json"], index_by_path, out);
        }
        if let Some(preview) = doc.get("preview").and_then(extract_string_val) {
            record_ref(preview, "", &[], index_by_path, out);
        }
        return;
    }

    if let Some(objects) = doc.get("objects").and_then(Value::as_array) {
        for obj in objects {
            for (field, dir, exts) in [
                ("image", "models/", &[".json"][..]),
                ("model", "models/", &[".json", ".mdl"][..]),
                ("material", "materials/", &[".json"][..]),
                ("particle", "particles/", &[".json"][..]),
                ("font", "fonts/", &[][..]),
            ] {
                if let Some(val) = obj.get(field).and_then(extract_string_val) {
                    record_ref(val, dir, exts, index_by_path, out);
                }
            }
            if let Some(sounds) = obj.get("sound").and_then(Value::as_array) {
                for sound in sounds {
                    if let Some(val) = extract_string_val(sound) {
                        record_ref(val, "sounds/", &[], index_by_path, out);
                    }
                }
            } else if let Some(sound) = obj.get("sound").and_then(extract_string_val) {
                record_ref(sound, "sounds/", &[], index_by_path, out);
            }
            if let Some(effects) = obj.get("effects").and_then(Value::as_array) {
                for effect in effects {
                    if let Some(file) = effect.get("file").and_then(extract_string_val) {
                        record_ref(file, "effects/", &[".json"], index_by_path, out);
                    }
                    collect_passes(effect, index_by_path, out);
                }
            }
        }
    }

    if let Some(effects) = doc.get("effects").and_then(Value::as_array) {
        for effect in effects {
            if let Some(file) = effect.get("file").and_then(extract_string_val) {
                record_ref(file, "effects/", &[".json"], index_by_path, out);
            }
            collect_passes(effect, index_by_path, out);
        }
    }

    if let Some(material) = doc.get("material").and_then(extract_string_val) {
        record_ref(material, "materials/", &[".json"], index_by_path, out);
    }
    if let Some(puppet) = doc.get("puppet").and_then(extract_string_val) {
        record_ref(puppet, "models/", &[".mdl"], index_by_path, out);
    }
    if let Some(file) = doc.get("file").and_then(extract_string_val) {
        record_ref(file, "", &[], index_by_path, out);
    }
    if let Some(children) = doc.get("children").and_then(Value::as_array) {
        for child in children {
            if let Some(name) = child.get("name").and_then(extract_string_val) {
                record_ref(name, "particles/", &[".json"], index_by_path, out);
            }
        }
    }
    collect_passes(doc, index_by_path, out);
}

fn collect_passes(
    doc: &Value,
    index_by_path: &HashMap<String, usize>,
    out: &mut Vec<(String, Option<usize>)>,
) {
    let Some(passes) = doc.get("passes").and_then(Value::as_array) else {
        return;
    };
    for pass in passes {
        if let Some(mat) = pass.get("material").and_then(extract_string_val) {
            let resolved = resolve_target(mat, "materials/", &[".json"], index_by_path);
            out.push((mat.replace('\\', "/"), resolved));
        }
        if let Some(shader) = pass.get("shader").and_then(extract_string_val) {
            for ext in [".vert", ".frag"] {
                if let Some(idx) = resolve_target(shader, "shaders/", &[ext], index_by_path) {
                    out.push((format!("{shader}{ext}"), Some(idx)));
                }
            }
        }
        if let Some(textures) = pass.get("textures").and_then(Value::as_array) {
            for tex in textures {
                if let Some(name) = extract_string_val(tex) {
                    if name.starts_with("_rt_") {
                        continue;
                    }
                    let resolved = resolve_target(
                        name,
                        "materials/",
                        &[".tex", ".png", ".jpg", ".jpeg", ".webp", ".gif", ".mp4"],
                        index_by_path,
                    );
                    out.push((name.replace('\\', "/"), resolved));
                }
            }
        }
    }
}

pub fn analyze_package(path: &Path) -> io::Result<PackageAnalysis> {
    let mut reader = BufReader::new(File::open(path)?);
    let package = read_package(&mut reader, false)?;

    let mut total_bytes = 0u64;
    let mut buckets: HashMap<&'static str, (usize, u64)> = HashMap::new();
    let mut entries_ref = Vec::with_capacity(package.entries.len());
    let mut index_by_path: HashMap<String, usize> = HashMap::with_capacity(package.entries.len());
    let mut textures = Vec::new();

    for (index, entry) in package.entries.iter().enumerate() {
        let clean_path = entry.path.replace('\\', "/");
        let kind = entry_kind(&clean_path);
        let size_u64 = u64::from(entry.length);
        total_bytes += size_u64;
        let bucket = buckets.entry(kind).or_insert((0, 0));
        bucket.0 += 1;
        bucket.1 += size_u64;
        index_by_path
            .entry(clean_path.to_lowercase())
            .or_insert(index);
        entries_ref.push(AnalysisEntryRef {
            index,
            path: clean_path.clone(),
            kind,
            size: entry.length,
        });

        if entry.kind == EntryType::Tex {
            if let Ok(mut section) = SectionReader::new(
                &mut reader,
                package.data_start + u64::from(entry.offset),
                size_u64,
            ) {
                if let Ok((tex, _)) = read_tex_headers(&mut section) {
                    let is_gif = tex.header.flags.contains(TexFlags::IS_GIF);
                    let is_video = tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
                        || tex.image_format == FreeImageFormat::Mp4;
                    let mipmap_count = tex.images.first().map_or(0, |img| img.mipmaps.len());
                    textures.push(TextureResolutionInfo {
                        index,
                        path: clean_path,
                        size: entry.length,
                        width: tex.header.image_width,
                        height: tex.header.image_height,
                        texture_width: tex.header.texture_width,
                        texture_height: tex.header.texture_height,
                        format: format_label(tex.header.format, tex.image_format, is_video),
                        is_gif,
                        is_video,
                        mipmap_count,
                    });
                }
            }
        }
    }

    let mut size_by_kind: Vec<KindSizeBucket> = buckets
        .into_iter()
        .map(|(kind, (count, bytes))| KindSizeBucket { kind, count, bytes })
        .collect();
    size_by_kind.sort_by(|a, b| b.bytes.cmp(&a.bytes).then_with(|| a.kind.cmp(b.kind)));

    let mut largest_entries = entries_ref.clone();
    largest_entries.sort_by(|a, b| b.size.cmp(&a.size).then_with(|| a.path.cmp(&b.path)));
    largest_entries.truncate(MAX_LARGEST_ENTRIES);

    textures.sort_by(|a, b| {
        let px_a = u64::from(a.width) * u64::from(a.height);
        let px_b = u64::from(b.width) * u64::from(b.height);
        px_b.cmp(&px_a)
            .then_with(|| b.size.cmp(&a.size))
            .then_with(|| a.path.cmp(&b.path))
    });

    let scene_idx = index_by_path.get("scene.json").copied();
    let project_idx = index_by_path.get("project.json").copied();
    let has_scene_json = scene_idx.is_some();

    let mut dependencies = Vec::new();
    let mut seen_edges: HashSet<(String, String)> = HashSet::new();
    let mut reachable: HashSet<usize> = HashSet::new();
    let mut queue: VecDeque<usize> = VecDeque::new();
    let mut json_budget = MAX_TOTAL_JSON_BYTES;

    for root_idx in [scene_idx, project_idx].into_iter().flatten() {
        if reachable.insert(root_idx) {
            queue.push_back(root_idx);
        }
    }

    while let Some(current_idx) = queue.pop_front() {
        let source_path = entries_ref[current_idx].path.clone();
        if !source_path.to_ascii_lowercase().ends_with(".json") {
            continue;
        }
        let Some(doc) = read_json_entry(&mut reader, &package, current_idx, &mut json_budget) else {
            continue;
        };
        let mut refs = Vec::new();
        collect_refs_from_json(&source_path, &doc, &index_by_path, &mut refs);
        for (raw_target, resolved_idx) in refs {
            let target_path = resolved_idx
                .map(|idx| entries_ref[idx].path.clone())
                .unwrap_or(raw_target);
            if let Some(idx) = resolved_idx {
                if reachable.insert(idx) {
                    queue.push_back(idx);
                }
            }
            if dependencies.len() < MAX_DEPENDENCY_EDGES
                && seen_edges.insert((source_path.clone(), target_path.clone()))
            {
                dependencies.push(AssetDependency {
                    source: source_path.clone(),
                    target: target_path,
                    resolved: resolved_idx.is_some(),
                    target_index: resolved_idx,
                });
            }
        }
    }

    let (unused_entries, unused_bytes) = if has_scene_json {
        let mut unused: Vec<AnalysisEntryRef> = entries_ref
            .into_iter()
            .filter(|entry| !reachable.contains(&entry.index))
            .collect();
        unused.sort_by(|a, b| b.size.cmp(&a.size).then_with(|| a.path.cmp(&b.path)));
        let bytes = unused.iter().map(|e| u64::from(e.size)).sum();
        (unused, bytes)
    } else {
        (Vec::new(), 0)
    };

    Ok(PackageAnalysis {
        magic: package.magic,
        total_entries: package.entries.len(),
        total_bytes,
        has_scene_json,
        size_by_kind,
        largest_entries,
        textures,
        dependencies,
        unused_entries,
        unused_bytes,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::pack::image_to_tex;
    use crate::package::{write_package, PackageEntry};
    use crate::tex_writer::write_tex;
    use image::{Rgba, RgbaImage};
    use serde_json::json;

    #[test]
    fn analyzes_texture_resolutions_dependencies_size_buckets_and_unused_assets() {
        let dir = tempfile::tempdir().unwrap();
        let pkg_path = dir.path().join("scene.pkg");

        let make_tex = |w: u32, h: u32, fmt: TexFormat| {
            let img = RgbaImage::from_pixel(w, h, Rgba([10, 20, 30, 255]));
            let tex = image_to_tex(&img, fmt, true).unwrap();
            let mut bytes = Vec::new();
            write_tex(&mut bytes, &tex).unwrap();
            bytes
        };

        let bg_tex = make_tex(16, 8, TexFormat::Rgba8888);
        let unused_tex = make_tex(4, 4, TexFormat::R8);

        let scene_json = serde_json::to_vec(&json!({
            "objects": [
                {
                    "id": 1,
                    "image": "models/bg.json",
                    "effects": [{"file": "effects/glow.json"}]
                }
            ]
        }))
        .unwrap();
        let model_json = serde_json::to_vec(&json!({ "material": "materials/bg.json" })).unwrap();
        let mat_json = serde_json::to_vec(&json!({
            "passes": [{ "shader": "custom", "textures": ["bg"] }]
        }))
        .unwrap();
        let effect_json = serde_json::to_vec(&json!({
            "passes": [{ "textures": ["missing_lut"] }]
        }))
        .unwrap();

        let mut pkg = Package {
            magic: "PKGV0005".into(),
            data_start: 0,
            entries: vec![
                PackageEntry::new("scene.json".into(), scene_json),
                PackageEntry::new("models/bg.json".into(), model_json),
                PackageEntry::new("materials/bg.json".into(), mat_json),
                PackageEntry::new("materials/bg.tex".into(), bg_tex),
                PackageEntry::new("effects/glow.json".into(), effect_json),
                PackageEntry::new("shaders/custom.frag".into(), b"void main(){}".to_vec()),
                PackageEntry::new("materials/orphan.tex".into(), unused_tex.clone()),
            ],
        };
        write_package(&mut File::create(&pkg_path).unwrap(), &mut pkg).unwrap();

        let report = analyze_package(&pkg_path).unwrap();
        assert_eq!(report.magic, "PKGV0005");
        assert!(report.has_scene_json);
        assert_eq!(report.total_entries, 7);
        assert_eq!(report.textures.len(), 2);
        assert_eq!(report.textures[0].path, "materials/bg.tex");
        assert_eq!((report.textures[0].width, report.textures[0].height), (16, 8));
        assert_eq!(report.textures[0].format, "RGBA8888");
        assert_eq!(report.textures[1].path, "materials/orphan.tex");
        assert_eq!(report.textures[1].format, "R8");

        assert!(report.dependencies.iter().any(|d| d.source == "materials/bg.json" && d.target == "materials/bg.tex" && d.resolved));
        assert!(report.dependencies.iter().any(|d| d.source == "materials/bg.json" && d.target == "shaders/custom.frag" && d.resolved));
        assert!(report.dependencies.iter().any(|d| d.source == "effects/glow.json" && d.target == "missing_lut" && !d.resolved));

        assert_eq!(report.unused_entries.len(), 1);
        assert_eq!(report.unused_entries[0].path, "materials/orphan.tex");
        assert_eq!(report.unused_bytes, unused_tex.len() as u64);
        assert!(report.size_by_kind.iter().any(|b| b.kind == "tex" && b.count == 2));
    }

    #[test]
    fn non_scene_packages_do_not_report_false_unused_entries() {
        let dir = tempfile::tempdir().unwrap();
        let pkg_path = dir.path().join("assets.pkg");
        let mut pkg = Package {
            magic: "PKGV0005".into(),
            data_start: 0,
            entries: vec![PackageEntry::new("notes.txt".into(), b"hello".to_vec())],
        };
        write_package(&mut File::create(&pkg_path).unwrap(), &mut pkg).unwrap();
        let report = analyze_package(&pkg_path).unwrap();
        assert!(!report.has_scene_json);
        assert!(report.unused_entries.is_empty());
        assert_eq!(report.unused_bytes, 0);
    }
}

mod images;
mod video;

use crate::binary::{invalid, read_bytes, SectionReader};
use crate::info::scene_preview::{normalize_asset_path, SceneTextureUsage, TextureUsage};
use crate::tex_reader::{background_header, read_conversion_tex};
use crate::tex_types::*;
use serde::Serialize;
use sha2::{Digest, Sha256};
use std::collections::HashSet;
use std::fs::{self, File};
use std::io::{self, Cursor, Read, Seek};
use std::path::{Path, PathBuf};

pub use images::LIMIT;

#[derive(Clone)]
struct Source {
    path: PathBuf,
    start: u64,
    len: u64,
    texture: bool,
    modified: std::time::SystemTime,
}

impl Source {
    fn open(&self) -> io::Result<File> {
        if self.path.canonicalize()? != self.path {
            return Err(invalid("Wallpaper path changed"));
        }
        let file = File::open(&self.path)?;
        let meta = file.metadata()?;
        if !meta.is_file()
            || meta.modified()? != self.modified
            || meta.len() < self.start + self.len
        {
            return Err(invalid("Wallpaper changed"));
        }
        Ok(file)
    }
}

#[derive(Serialize)]
pub struct Candidate {
    pub name: String,
    pub width: u32,
    pub height: u32,
    pub size: u64,
    pub extension: String,
    pub thumbnail: Vec<u8>,
    #[serde(skip)]
    rank: u8,
    #[serde(skip)]
    source: Source,
    #[serde(skip)]
    digest: [u8; 32],
}

impl Candidate {
    pub fn video(&self) -> bool {
        self.thumbnail.is_empty()
    }

    pub fn with_video<T>(
        &self,
        read: impl FnOnce(&mut dyn VideoReader) -> io::Result<T>,
    ) -> io::Result<T> {
        if !self.video() {
            return Err(invalid("Expected video"));
        }
        let mut file = self.source.open()?;
        let mut input = SectionReader::new(&mut file, self.source.start, self.source.len)?;
        if self.source.texture {
            let mut tex = read_conversion_tex(&mut input)?;
            let bytes = tex.images[0].mipmaps[0]
                .bytes
                .take()
                .ok_or_else(|| invalid("Missing video"))?;
            read(&mut Cursor::new(bytes))
        } else {
            read(&mut input)
        }
    }

    pub fn image(&self) -> io::Result<(String, Vec<u8>)> {
        if self.video() {
            return Err(invalid("Expected image"));
        }
        images::load(&self.source)?
            .filter(|p| p.valid())
            .ok_or_else(|| invalid("Wallpaper changed"))?
            .encode()
    }
}

pub trait VideoReader: Read + Seek {}
impl<T: Read + Seek> VideoReader for T {}

fn large(w: u32, h: u32) -> bool {
    w.max(h) >= 640 && w.min(h) >= 360
}

fn inspect(mut source: Source, name: String, rank: u8) -> io::Result<Option<Candidate>> {
    let mut extension = name
        .rsplit('.')
        .next()
        .unwrap_or_default()
        .to_ascii_lowercase();
    let mut dimensions = None;
    let mut size = source.len;
    if source.texture {
        let mut file = source.open()?;
        let (tex, start) = background_header(&mut SectionReader::new(
            &mut file,
            source.start,
            source.len,
        )?)?;
        if tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
            || tex.image_format == FreeImageFormat::Mp4
        {
            let mip = &tex.images[0].mipmaps[0];
            extension = "mp4".into();
            dimensions = Some((tex.header.image_width, tex.header.image_height));
            if mip.lz4 {
                if mip.decompressed_length as u64 > LIMIT || mip.stored_length as u64 > LIMIT {
                    return Err(invalid("LZ4 video exceeds 64 MiB"));
                }
                if tex.images.len() != 1 {
                    return Ok(None);
                }
                size = mip.decompressed_length as u64;
            } else {
                source.texture = false;
                source.start += start;
                source.len = mip.stored_length as u64;
                size = source.len;
            }
        }
    }
    let mut item = Candidate {
        name,
        width: 0,
        height: 0,
        size,
        extension,
        thumbnail: Vec::new(),
        source,
        rank,
        digest: [0; 32],
    };
    if matches!(item.extension.as_str(), "mp4" | "mov" | "avi" | "webm") {
        let (dims, digest) = item.with_video(|mut input| {
            if dimensions.is_some() {
                let mut header = [0u8; 12];
                input.read_exact(&mut header)?;
                if &header[4..8] != b"ftyp" {
                    return Err(invalid("Invalid MP4 texture"));
                }
                input.rewind()?;
            }
            let dims = video::dimensions(&mut input, &item.extension).or(dimensions);
            input.rewind()?;
            let mut hash = Sha256::new();
            io::copy(&mut input, &mut hash)?;
            Ok((dims, hash.finalize().into()))
        })?;
        let Some((w, h)) = dims.filter(|&(w, h)| large(w, h)) else {
            return Ok(None);
        };
        item.width = w;
        item.height = h;
        item.digest = digest;
    } else {
        let Some(pic) = images::load(&item.source)?.filter(|p| p.valid()) else {
            return Ok(None);
        };
        (item.width, item.height) = pic.rgba.dimensions();
        item.thumbnail = pic.thumbnail()?;
        item.extension = pic.ext;
        let mut hash = Sha256::new();
        hash.update(item.width.to_le_bytes());
        hash.update(item.height.to_le_bytes());
        if let Some(digest) = pic.animation_digest {
            hash.update(digest);
        } else {
            hash.update(pic.rgba.as_raw());
        }
        item.digest = hash.finalize().into();
    }
    Ok(Some(item))
}

pub fn scan(folder: &Path) -> io::Result<Vec<Candidate>> {
    scan_while(folder, || true)
}

pub fn scan_while(folder: &Path, active: impl Fn() -> bool) -> io::Result<Vec<Candidate>> {
    let folder = folder.canonicalize()?;
    let path = folder.join("scene.pkg");
    let modified = fs::symlink_metadata(&path)?.modified()?;
    let base = Source {
        path,
        start: 0,
        len: 0,
        texture: false,
        modified,
    };
    let mut file = std::io::BufReader::new(base.open()?);
    let package = crate::package::read_package(&mut file, false)?;
    let (usage, preview) = SceneTextureUsage::backgrounds(&mut file, &package);
    let project = folder.join("project.json");
    let local = fs::symlink_metadata(&project)
        .ok()
        .filter(|m| m.is_file() && m.len() <= 4 * 1024 * 1024)
        .and_then(|_| fs::read(project).ok())
        .and_then(|data| {
            serde_json::from_slice::<serde_json::Value>(
                data.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&data),
            )
            .ok()
        })
        .and_then(|json| json["preview"].as_str().map(normalize_asset_path));
    let mut result = Vec::new();
    let mut paths = HashSet::new();
    let mut limit_error = None;
    let mut add = |name: String, source: Source, external: bool| {
        let key = normalize_asset_path(&name);
        let Some((stem, ext)) = key.rsplit('/').next().and_then(|n| n.rsplit_once('.')) else {
            return;
        };
        let video = matches!(ext, "mp4" | "mov" | "webm" | "avi");
        // "clip" denotes a clipping map for images, but is a common video filename.
        let label = if video && stem == "clip" {
            "video"
        } else {
            stem
        };
        if !(matches!(
            ext,
            "png" | "jpg" | "jpeg" | "webp" | "gif" | "mp4" | "mov" | "webm" | "avi"
        ) || source.texture)
            || stem.split('.').next() == Some("preview")
            || stem.starts_with("lut")
            || stem.starts_with("ui_")
            || crate::info::is_auxiliary_texture(&key, label)
            || ["alpha", "noise", "icon", "overlay", "flow_map", "lightmap"]
                .iter()
                .any(|s| stem.contains(s))
            || [preview.as_ref(), local.as_ref()]
                .into_iter()
                .flatten()
                .any(|p| p == &key || p.rsplit('/').next() == key.rsplit('/').next())
            || !paths.insert((external, key.clone()))
        {
            return;
        }
        let sheet = usage.sheet(&key)
            || ["sprite", "atlas", "sheet", "sequence", "flipbook"]
                .iter()
                .any(|s| stem.contains(s));
        let rank = match usage.get(&key) {
            Some(TextureUsage::Primary) => 0,
            Some(_) => return,
            None if external => 1,
            None => 2,
        };
        match inspect(source, name, rank) {
            Ok(Some(item)) if !sheet || item.extension == "gif" => result.push(item),
            Err(e) if e.to_string().contains("budget") || e.to_string().contains("64 MiB") => {
                limit_error = Some(e)
            }
            _ => {}
        }
    };
    for entry in package.entries {
        if !active() {
            return Err(invalid("Selection expired"));
        }
        add(
            entry.path,
            Source {
                start: package.data_start + u64::from(entry.offset),
                len: u64::from(entry.length),
                texture: entry.kind == crate::package::EntryType::Tex,
                ..base.clone()
            },
            false,
        );
    }
    for entry in fs::read_dir(&folder)?.flatten() {
        if !active() {
            return Err(invalid("Selection expired"));
        }
        let Ok(meta) = fs::symlink_metadata(entry.path()) else {
            continue;
        };
        if !meta.is_file() {
            continue;
        }
        add(
            entry.file_name().to_string_lossy().into_owned(),
            Source {
                path: entry.path(),
                start: 0,
                len: meta.len(),
                texture: false,
                modified: meta.modified()?,
            },
            true,
        );
    }
    if result.is_empty() {
        if let Some(error) = limit_error {
            return Err(error);
        }
    }
    result.sort_by_key(|item| {
        (
            item.rank,
            std::cmp::Reverse(u64::from(item.width) * u64::from(item.height)),
        )
    });
    let mut seen = HashSet::new();
    result.retain(|item| seen.insert(item.digest));
    Ok(result)
}

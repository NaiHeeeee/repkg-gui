mod images;
mod video;

use crate::binary::{invalid, read_bytes, SectionReader};
use crate::info::scene_preview::{
    normalize_asset_path, BackgroundLayer, SceneTextureUsage, TextureUsage,
};
use crate::tex_reader::{read_conversion_tex, read_tex_headers};
use crate::tex_types::*;
use image::RgbaImage;
use serde::Serialize;
use std::collections::HashSet;
use std::fs::{self, File};
use std::io::{self, BufReader, Cursor, Read, Seek};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::mpsc::{self, RecvTimeoutError};
use std::time::Duration;

pub use images::LIMIT;

const MAX_SCAN_WORKERS: usize = 6;

const HASH_K0: u64 = 0x9E37_79B1_85EB_CA87;
const HASH_K1: u64 = 0xC2B2_AE3D_27D4_EB4F;
const HASH_K2: u64 = 0x1656_67B1_9E37_79F9;
const HASH_K3: u64 = 0x85EB_CA77_C2B2_AE63;

/// Fast chunk-size-independent 128-bit content hash used purely for deduplicating
/// identical background candidates within a single scan.
struct ContentHash {
    lanes: [u64; 4],
    total: u64,
    tail: [u8; 32],
    tail_len: usize,
}

impl ContentHash {
    fn new() -> Self {
        Self {
            lanes: [HASH_K0, HASH_K1, HASH_K2, HASH_K3],
            total: 0,
            tail: [0; 32],
            tail_len: 0,
        }
    }

    #[inline(always)]
    fn mix_block(&mut self, block: &[u8]) {
        let a = u64::from_le_bytes(block[0..8].try_into().unwrap());
        let b = u64::from_le_bytes(block[8..16].try_into().unwrap());
        let c = u64::from_le_bytes(block[16..24].try_into().unwrap());
        let d = u64::from_le_bytes(block[24..32].try_into().unwrap());
        self.lanes[0] = self.lanes[0]
            .wrapping_add(a.wrapping_mul(HASH_K1))
            .rotate_left(31)
            .wrapping_mul(HASH_K0);
        self.lanes[1] = self.lanes[1]
            .wrapping_add(b.wrapping_mul(HASH_K2))
            .rotate_left(31)
            .wrapping_mul(HASH_K1);
        self.lanes[2] = self.lanes[2]
            .wrapping_add(c.wrapping_mul(HASH_K3))
            .rotate_left(31)
            .wrapping_mul(HASH_K2);
        self.lanes[3] = self.lanes[3]
            .wrapping_add(d.wrapping_mul(HASH_K0))
            .rotate_left(31)
            .wrapping_mul(HASH_K3);
    }

    fn update(&mut self, mut bytes: &[u8]) {
        self.total = self.total.wrapping_add(bytes.len() as u64);
        if self.tail_len > 0 {
            let need = 32 - self.tail_len;
            let take = need.min(bytes.len());
            self.tail[self.tail_len..self.tail_len + take].copy_from_slice(&bytes[..take]);
            self.tail_len += take;
            bytes = &bytes[take..];
            if self.tail_len == 32 {
                let block = self.tail;
                self.mix_block(&block);
                self.tail_len = 0;
            }
        }
        let mut chunks = bytes.chunks_exact(32);
        for chunk in &mut chunks {
            self.mix_block(chunk);
        }
        let rem = chunks.remainder();
        if !rem.is_empty() {
            self.tail[..rem.len()].copy_from_slice(rem);
            self.tail_len = rem.len();
        }
    }

    fn update_reader(&mut self, reader: &mut dyn Read) -> io::Result<()> {
        let mut buf = vec![0u8; 64 * 1024];
        loop {
            let n = reader.read(&mut buf)?;
            if n == 0 {
                return Ok(());
            }
            self.update(&buf[..n]);
        }
    }

    fn finalize(mut self) -> [u64; 2] {
        if self.tail_len > 0 {
            self.tail[self.tail_len..].fill(0);
            let block = self.tail;
            self.mix_block(&block);
        }
        let av = |mut x: u64| {
            x ^= x >> 33;
            x = x.wrapping_mul(0xFF51_AFD7_ED55_8CCD);
            x ^= x >> 33;
            x = x.wrapping_mul(0xC4CE_B9FE_1A85_EC53);
            x ^ (x >> 33)
        };
        let lo = av(self.lanes[0]
            .rotate_left(1)
            .wrapping_add(self.lanes[1].rotate_left(7))
            .wrapping_add(self.lanes[2].rotate_left(12))
            .wrapping_add(self.lanes[3].rotate_left(18))
            ^ self.total);
        let hi = av(self.lanes[0]
            .wrapping_mul(HASH_K2)
            ^ self.lanes[1].rotate_left(19).wrapping_mul(HASH_K3)
            ^ self.lanes[2].rotate_left(37).wrapping_mul(HASH_K0)
            ^ self.lanes[3].rotate_left(53).wrapping_mul(HASH_K1)
            ^ self.total.rotate_left(29));
        [lo, hi]
    }
}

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
    digest: [u64; 2],
    #[serde(skip)]
    composite: Option<RgbaImage>,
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
        let mut file = BufReader::new(self.source.open()?);
        with_video_from_reader(&mut file, &self.source, read)
    }

    pub fn image(&self) -> io::Result<(String, Vec<u8>)> {
        if self.video() {
            return Err(invalid("Expected image"));
        }
        if let Some(pixels) = &self.composite {
            self.source.open()?;
            return images::encode_static_ref(pixels, LIMIT);
        }
        images::load(&self.source)?
            .filter(|p| p.valid())
            .ok_or_else(|| invalid("Wallpaper changed"))?
            .encode()
    }
}

fn with_video_from_reader<R: Read + Seek, T>(
    reader: &mut R,
    source: &Source,
    read: impl FnOnce(&mut dyn VideoReader) -> io::Result<T>,
) -> io::Result<T> {
    let mut input = SectionReader::new(reader, source.start, source.len)?;
    if source.texture {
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

pub trait VideoReader: Read + Seek {}
impl<T: Read + Seek> VideoReader for T {}

fn large(w: u32, h: u32) -> bool {
    w.max(h) >= 640 && w.min(h) >= 360
}

struct WorkItem<'a> {
    name: String,
    source: Source,
    rank: u8,
    sheet: bool,
    layer: Option<&'a BackgroundLayer>,
    from_pkg: bool,
}

enum Inspected {
    None,
    Candidate {
        item: Box<Candidate>,
        base_pic: Option<Box<images::Picture>>,
    },
    Cutout(images::Cutout),
}

fn inspect_work(
    work: &WorkItem<'_>,
    pkg_base: &Source,
    pkg_reader: &mut Option<BufReader<File>>,
) -> io::Result<Inspected> {
    let mut external_reader;
    let reader: &mut BufReader<File> = if work.from_pkg {
        if pkg_reader.is_none() {
            *pkg_reader = Some(BufReader::new(pkg_base.open()?));
        }
        pkg_reader.as_mut().unwrap()
    } else {
        external_reader = BufReader::new(work.source.open()?);
        &mut external_reader
    };
    let mut source = work.source.clone();
    let mut extension = work
        .name
        .rsplit('.')
        .next()
        .unwrap_or_default()
        .to_ascii_lowercase();
    let mut dimensions = None;
    let mut size = source.len;
    let mut parsed_tex = None;
    if source.texture {
        let mut section = SectionReader::new(&mut *reader, source.start, source.len)?;
        let (tex, offsets) = read_tex_headers(&mut section)?;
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
                    return Ok(Inspected::None);
                }
                size = mip.decompressed_length as u64;
            } else {
                source.texture = false;
                source.start += offsets[0][0];
                source.len = mip.stored_length as u64;
                size = source.len;
            }
        } else {
            parsed_tex = Some((tex, offsets));
        }
    }
    let mut item = Candidate {
        name: work.name.clone(),
        width: 0,
        height: 0,
        size,
        extension,
        thumbnail: Vec::new(),
        source,
        rank: work.rank,
        digest: [0; 2],
        composite: None,
    };
    if matches!(item.extension.as_str(), "mp4" | "mov" | "avi" | "webm") {
        let (dims, digest) = with_video_from_reader(reader, &item.source, |mut input| {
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
            let mut hash = ContentHash::new();
            hash.update_reader(&mut input)?;
            Ok((dims, hash.finalize()))
        })?;
        let Some((w, h)) = dims.filter(|&(w, h)| large(w, h)) else {
            return Ok(Inspected::None);
        };
        item.width = w;
        item.height = h;
        item.digest = digest;
        return Ok(Inspected::Candidate {
            item: Box::new(item),
            base_pic: None,
        });
    }
    let Some(pic) = images::load_from_reader(reader, &item.source, parsed_tex)? else {
        return Ok(Inspected::None);
    };
    match pic.classify(work.layer.is_some()) {
        images::Classification::Reject => Ok(Inspected::None),
        images::Classification::Cutout(cutout) => Ok(Inspected::Cutout(cutout)),
        images::Classification::Valid => {
            (item.width, item.height) = pic.rgba.dimensions();
            item.thumbnail = pic.thumbnail()?;
            item.extension = pic.ext.clone();
            let mut hash = ContentHash::new();
            hash.update(&item.width.to_le_bytes());
            hash.update(&item.height.to_le_bytes());
            if let Some(digest) = pic.animation_digest {
                hash.update(&digest[0].to_le_bytes());
                hash.update(&digest[1].to_le_bytes());
            } else {
                hash.update(pic.rgba.as_raw());
            }
            item.digest = hash.finalize();
            let base_pic = (work.layer.is_some() && pic.ext != "gif").then(|| Box::new(pic));
            Ok(Inspected::Candidate {
                item: Box::new(item),
                base_pic,
            })
        }
    }
}

pub fn scan(folder: &Path) -> io::Result<Vec<Candidate>> {
    scan_while(folder, || true)
}

/// Renders a multi-layer composited scene preview (`>= 3` aligned scene layers with at least 2
/// cutout overlays on a full-size base) directly from a `.pkg`/`.mpkg` archive, capped at
/// `max_edge`. Safe for both normal paths and `/proc/self/fd/N` descriptors.
pub fn render_scene_composite_preview(
    path: &Path,
    max_edge: u32,
) -> io::Result<Option<crate::tex_converter::PreviewImage>> {
    let mut reader = BufReader::new(File::open(path)?);
    let package = crate::package::read_package(&mut reader, false)?;
    let (usage, preview, layers) = SceneTextureUsage::backgrounds(&mut reader, &package);
    if layers.len() < 3 {
        return Ok(None);
    }
    let mut seen = HashSet::new();
    let mut ordered: Vec<_> = package
        .entries
        .iter()
        .filter_map(|entry| {
            let key = normalize_asset_path(&entry.path);
            let layout = layers.get(&key)?;
            let (stem, ext) = key.rsplit('/').next().and_then(|n| n.rsplit_once('.'))?;
            let is_tex = entry.kind == crate::package::EntryType::Tex;
            if !(matches!(ext, "png" | "jpg" | "jpeg" | "webp" | "gif") || is_tex)
                || stem.split('.').next() == Some("preview")
                || stem.starts_with("lut")
                || stem.starts_with("ui_")
                || stem
                    .split(|c: char| !c.is_ascii_alphabetic())
                    .any(|s| s == "logo")
                || crate::info::is_auxiliary_texture(&key, stem)
                || ["alpha", "noise", "icon", "overlay", "flow_map", "lightmap"]
                    .iter()
                    .any(|s| stem.contains(s))
                || preview
                    .as_ref()
                    .is_some_and(|p| p == &key || p.rsplit('/').next() == key.rsplit('/').next())
                || usage.sheet(&key)
                || ["sprite", "atlas", "sheet", "sequence", "flipbook"]
                    .iter()
                    .any(|s| stem.contains(s))
                || !seen.insert(key)
            {
                return None;
            }
            Some((layout.order, entry, layout))
        })
        .collect();
    if ordered.len() < 3 {
        return Ok(None);
    }
    ordered.sort_by_key(|(order, _, _)| *order);
    let dummy_source = Source {
        path: PathBuf::new(),
        start: 0,
        len: 0,
        texture: false,
        modified: std::time::SystemTime::UNIX_EPOCH,
    };
    let mut canvas: Option<images::Canvas> = None;
    for (_, entry, layout) in ordered {
        let is_tex = entry.kind == crate::package::EntryType::Tex;
        let start = package.data_start + u64::from(entry.offset);
        let len = u64::from(entry.length);
        let mut parsed_tex = None;
        if is_tex {
            let Ok(mut section) = SectionReader::new(&mut reader, start, len) else {
                continue;
            };
            let Ok((tex, offsets)) = read_tex_headers(&mut section) else {
                continue;
            };
            if tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
                || tex.image_format == FreeImageFormat::Mp4
            {
                continue;
            }
            parsed_tex = Some((tex, offsets));
        }
        let source = Source {
            start,
            len,
            texture: is_tex,
            ..dummy_source.clone()
        };
        let Ok(Some(pic)) = images::load_from_reader(&mut reader, &source, parsed_tex) else {
            continue;
        };
        match pic.classify(true) {
            images::Classification::Valid if pic.ext != "gif" => {
                canvas = Some(images::Canvas::new(layout, pic, source));
            }
            images::Classification::Cutout(cutout) => {
                if let Some(base_canvas) = canvas.as_mut() {
                    base_canvas.overlay(layout, &cutout);
                }
            }
            _ => {}
        }
    }
    let Some(rgba) = canvas.and_then(images::Canvas::finish_rgba) else {
        return Ok(None);
    };
    crate::tex_converter::encode_rgba_preview(rgba, max_edge.clamp(64, 4096)).map(Some)
}

pub fn scan_while(folder: &Path, active: impl Fn() -> bool) -> io::Result<Vec<Candidate>> {
    scan_package(&folder.join("scene.pkg"), true, active)
}

pub fn scan_package(
    path: &Path,
    external: bool,
    active: impl Fn() -> bool,
) -> io::Result<Vec<Candidate>> {
    let path = path.canonicalize()?;
    let folder = path
        .parent()
        .ok_or_else(|| invalid("Missing folder"))?
        .to_owned();
    let modified = fs::symlink_metadata(&path)?.modified()?;
    let base = Source {
        path,
        start: 0,
        len: 0,
        texture: false,
        modified,
    };
    let mut file = BufReader::new(base.open()?);
    let mut package = crate::package::read_package(&mut file, false)?;
    let (usage, preview, layers) = SceneTextureUsage::backgrounds(&mut file, &package);
    let project = folder.join("project.json");
    let local = external
        .then(|| fs::symlink_metadata(&project))
        .and_then(Result::ok)
        .filter(|m| m.is_file() && m.len() <= 4 * 1024 * 1024)
        .and_then(|_| fs::read(project).ok())
        .and_then(|data| {
            serde_json::from_slice::<serde_json::Value>(
                data.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&data),
            )
            .ok()
        })
        .and_then(|json| json["preview"].as_str().map(normalize_asset_path));
    if layers.len() >= 3 {
        package.entries.sort_by_cached_key(|e| {
            layers
                .get(&normalize_asset_path(&e.path))
                .map_or(usize::MAX, |l| l.order)
        });
    }
    let mut paths = HashSet::new();
    let mut work_items = Vec::new();
    let mut enqueue = |name: String, source: Source, external: bool| {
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
            || stem
                .split(|c: char| !c.is_ascii_alphabetic())
                .any(|s| s == "logo")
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
        let layer = layers
            .get(&key)
            .filter(|_| !external && !sheet && layers.len() >= 3);
        work_items.push(WorkItem {
            name,
            source,
            rank,
            sheet,
            layer,
            from_pkg: !external,
        });
    };
    for entry in package.entries {
        if !active() {
            return Err(invalid("Selection expired"));
        }
        enqueue(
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
    for entry in fs::read_dir(&folder)?.flatten().take(if external { usize::MAX } else { 0 }) {
        if !active() {
            return Err(invalid("Selection expired"));
        }
        let Ok(meta) = fs::symlink_metadata(entry.path()) else {
            continue;
        };
        if !meta.is_file() {
            continue;
        }
        enqueue(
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

    let mut result = Vec::new();
    let mut canvas: Option<images::Canvas> = None;
    let mut limit_error = None;
    let mut reduce = |work: &WorkItem<'_>, outcome: io::Result<Inspected>| match outcome {
        Ok(Inspected::Candidate { item, base_pic }) => {
            let item = *item;
            let source = item.source.clone();
            if !work.sheet || item.extension == "gif" {
                result.push(item);
            }
            if let (Some(layout), Some(pic)) = (work.layer, base_pic) {
                canvas = Some(images::Canvas::new(layout, *pic, source));
            }
        }
        Ok(Inspected::Cutout(cutout)) => {
            if let (Some(layout), Some(base_canvas)) = (work.layer, canvas.as_mut()) {
                base_canvas.overlay(layout, &cutout);
            }
        }
        Ok(Inspected::None) => {}
        Err(e) if e.to_string().contains("budget") || e.to_string().contains("64 MiB") => {
            limit_error = Some(e);
        }
        Err(_) => {}
    };

    if work_items.len() <= 1 {
        let mut pkg_reader = Some(file);
        for work in &work_items {
            if !active() {
                return Err(invalid("Selection expired"));
            }
            let outcome = inspect_work(work, &base, &mut pkg_reader);
            reduce(work, outcome);
        }
    } else {
        drop(file);
        let workers = std::thread::available_parallelism()
            .map_or(1, usize::from)
            .min(MAX_SCAN_WORKERS)
            .min(work_items.len());
        let next_job = AtomicUsize::new(0);
        let cancelled = AtomicBool::new(false);
        let expired = std::thread::scope(|scope| {
            let (tx, rx) = mpsc::channel();
            for _ in 0..workers {
                let tx = tx.clone();
                let work_ref = &work_items;
                let base_ref = &base;
                let next_ref = &next_job;
                let cancel_ref = &cancelled;
                scope.spawn(move || {
                    let mut pkg_reader = None;
                    loop {
                        if cancel_ref.load(Ordering::Relaxed) {
                            break;
                        }
                        let idx = next_ref.fetch_add(1, Ordering::Relaxed);
                        if idx >= work_ref.len() {
                            break;
                        }
                        let outcome = inspect_work(&work_ref[idx], base_ref, &mut pkg_reader);
                        if tx.send((idx, outcome)).is_err() {
                            break;
                        }
                    }
                });
            }
            drop(tx);
            let mut ready: Vec<Option<io::Result<Inspected>>> =
                (0..work_items.len()).map(|_| None).collect();
            let mut next_reduce = 0;
            let mut remaining = work_items.len();
            while remaining > 0 {
                if !active() {
                    cancelled.store(true, Ordering::Relaxed);
                    return true;
                }
                match rx.recv_timeout(Duration::from_millis(25)) {
                    Ok((idx, outcome)) => {
                        ready[idx] = Some(outcome);
                        remaining -= 1;
                        while next_reduce < work_items.len() {
                            let Some(done) = ready[next_reduce].take() else {
                                break;
                            };
                            reduce(&work_items[next_reduce], done);
                            next_reduce += 1;
                        }
                    }
                    Err(RecvTimeoutError::Timeout) => {}
                    Err(RecvTimeoutError::Disconnected) => break,
                }
            }
            false
        });
        if expired {
            return Err(invalid("Selection expired"));
        }
    }

    if !active() {
        return Err(invalid("Selection expired"));
    }
    if let Some(item) = canvas.and_then(|c| c.finish().ok().flatten()) {
        result.insert(0, item);
    }
    if result.is_empty() {
        if let Some(error) = limit_error {
            return Err(error);
        }
    }
    result.sort_by_key(|item| {
        (
            item.composite.is_none(),
            item.rank,
            std::cmp::Reverse(u64::from(item.width) * u64::from(item.height)),
        )
    });
    let mut seen = HashSet::new();
    result.retain(|item| seen.insert(item.digest));
    Ok(result)
}

#[cfg(test)]
#[test]
fn content_hash_is_independent_of_chunk_boundaries() {
    let data: Vec<u8> = (0..1000).map(|i| (i * 37 % 251) as u8).collect();
    let mut whole = ContentHash::new();
    whole.update(&data);
    let expected = whole.finalize();
    for size in [1, 7, 13, 31, 32, 33, 64, 100] {
        let mut chunked = ContentHash::new();
        for piece in data.chunks(size) {
            chunked.update(piece);
        }
        assert_eq!(chunked.finalize(), expected);
    }
}

mod purify;
use crate::{
    binary::{invalid, SectionReader},
    package::read_package,
};
use serde_json::Value;
use std::{
    collections::HashMap,
    fs::File,
    io::{self, BufReader, Read, Seek, SeekFrom},
    path::{Path, PathBuf},
    sync::{Mutex, OnceLock},
    time::SystemTime,
};

#[derive(Clone)]
pub struct Asset {
    path: PathBuf,
    offset: u64,
    pub len: u64,
    modified: SystemTime,
    size: u64,
}
impl Asset {
    pub fn check(&self) -> io::Result<File> {
        if self.path.canonicalize()? != self.path {
            return Err(invalid("Source moved"));
        }
        let f = File::open(&self.path)?;
        let m = f.metadata()?;
        if m.modified()? != self.modified
            || m.len() != self.size
            || m.len() < self.offset + self.len
        {
            return Err(invalid("Source changed"));
        }
        Ok(f)
    }
    fn section<T>(
        &self,
        read: impl FnOnce(&mut SectionReader<'_, BufReader<File>>) -> io::Result<T>,
    ) -> io::Result<T> {
        let mut f = BufReader::new(self.check()?);
        read(&mut SectionReader::new(&mut f, self.offset, self.len)?)
    }
    pub fn read_video<T>(
        &self,
        read: impl FnOnce(&mut dyn crate::background::VideoReader) -> T,
    ) -> io::Result<T> {
        self.section(|reader| Ok(read(reader)))
    }

    pub fn bytes(&self, limit: u64) -> io::Result<Vec<u8>> {
        if self.len > limit {
            return Err(invalid("Asset too large"));
        }
        self.section(|r| {
            let mut v = vec![0; self.len as usize];
            r.read_exact(&mut v)?;
            Ok(v)
        })
    }
    pub fn file(path: &Path) -> io::Result<Self> {
        let path = path.canonicalize()?;
        let m = path.metadata()?;
        if !m.is_file() {
            return Err(invalid("Expected file"));
        }
        Ok(Self {
            path,
            offset: 0,
            len: m.len(),
            modified: m.modified()?,
            size: m.len(),
        })
    }
    pub fn path(&self) -> &Path {
        &self.path
    }
    fn same_backing(&self, other: &Self) -> bool {
        self.path == other.path && self.modified == other.modified && self.size == other.size
    }
    pub fn version(&self) -> String {
        format!("{:?}-{}", self.modified, self.len)
    }
}
pub enum SceneTexture {
    Image(Vec<u8>),
    Video {
        media: Asset,
        width: u32,
        height: u32,
    },
}
pub enum SceneAsset {
    Bytes(Vec<u8>),
    Video { width: u32, height: u32 },
}

#[derive(Clone)]
struct VideoEntry {
    media: Asset,
    width: u32,
    height: u32,
}

enum ProbedTex {
    Video(VideoEntry),
    Image(Vec<u8>),
    Raw,
}

pub struct SceneArchive {
    pub source: Asset,
    entries: HashMap<String, (u64, u64)>,
    assets: Option<PathBuf>,
    properties: OnceLock<Option<Value>>,
    videos: Mutex<HashMap<String, Option<VideoEntry>>>,
}
fn is_tex(name: &str) -> bool {
    name.len() >= 4 && name.as_bytes()[name.len() - 4..].eq_ignore_ascii_case(b".tex")
}
fn is_allowed_asset(name: &str) -> bool {
    matches!(
        name.rsplit('.')
            .next()
            .unwrap_or("")
            .to_ascii_lowercase()
            .as_str(),
        "tex"
            | "json"
            | "mdl"
            | "vert"
            | "frag"
            | "h"
            | "glsl"
            | "ttf"
            | "otf"
            | "woff"
            | "woff2"
            | "png"
            | "jpg"
            | "jpeg"
            | "webp"
            | "gif"
            | "bmp"
            | "tga"
            | "dds"
            | "mp4"
            | "webm"
            | "mp3" | "ogg" | "wav" | "flac"
            | "bin"
    )
}
fn probe_tex(
    asset: &Asset,
    reader: &mut SectionReader<'_, BufReader<File>>,
    video_only: bool,
) -> io::Result<ProbedTex> {
    use crate::tex_types::{FreeImageFormat, MipmapFormat, TexFlags};
    let Ok((mut tex, offset)) = crate::tex_reader::background_header(reader) else {
        return Ok(ProbedTex::Raw);
    };
    if tex.animation.is_some()
        || tex.images.len() != 1
        || tex.header.flags.contains(TexFlags::UNKNOWN_6)
    {
        return Ok(ProbedTex::Raw);
    }
    let mip = &tex.images[0].mipmaps[0];
    let len = mip.stored_length as u64;
    if len == 0 || offset > asset.len || len > asset.len - offset {
        return Ok(ProbedTex::Raw);
    }
    reader.seek(SeekFrom::Start(offset))?;
    if mip.format == MipmapFormat::Mp4 || tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE) {
        if mip.lz4 || len < 12 {
            return Ok(ProbedTex::Raw);
        }
        let mut signature = [0; 12];
        if reader.read_exact(&mut signature).is_err() || !crate::binary::is_mp4(&signature) {
            return Ok(ProbedTex::Raw);
        }
        let media = Asset {
            offset: asset.offset + offset,
            len,
            ..asset.clone()
        };
        return Ok(ProbedTex::Video(VideoEntry {
            media,
            width: mip.width,
            height: mip.height,
        }));
    }
    // WebWallGL decodes only the first embedded image and builds its own mip chain.
    if video_only
        || asset.len < 256 * 1024
        || len > 256 << 20
        || tex.images[0].mipmaps.len() < 2
        || !matches!(
            tex.image_format,
            FreeImageFormat::Png | FreeImageFormat::Jpeg
        )
    {
        return Ok(ProbedTex::Raw);
    }
    tex.images[0].mipmaps.truncate(1);
    let mut data = vec![0; len as usize];
    reader.read_exact(&mut data)?;
    tex.images[0].mipmaps[0].bytes = Some(data);
    let mut bytes = Vec::with_capacity(len as usize + 128);
    crate::tex_writer::write_tex(&mut bytes, &tex)?;
    Ok(ProbedTex::Image(bytes))
}
fn safe(name: &str) -> bool {
    !name.is_empty()
        && name.len() < 1024
        && name
            .split('/')
            .all(|p| !p.is_empty() && !p.ends_with(['.', ' ']) && !p.contains([':', '\\', '\0']))
}
impl SceneArchive {
    pub fn open(path: &Path, assets: Option<PathBuf>) -> io::Result<Self> {
        let source = Asset::file(path)?;
        if !matches!(
            source
                .path
                .extension()
                .and_then(|s| s.to_str())
                .unwrap_or("")
                .to_lowercase()
                .as_str(),
            "pkg" | "mpkg"
        ) {
            return Err(invalid("Invalid package path"));
        }
        let package = read_package(&mut BufReader::new(source.check()?), false)?;
        if !package.magic.starts_with("PKG") {
            return Err(invalid("Invalid package"));
        }
        let mut entries = HashMap::new();
        for e in package.entries {
            entries
                .entry(e.path.replace('\\', "/").to_lowercase())
                .or_insert((package.data_start + e.offset as u64, e.length as u64));
        }
        if !entries.contains_key("scene.json") {
            return Err(invalid("Missing scene.json"));
        }
        Ok(Self {
            source,
            entries,
            properties: OnceLock::new(),
            videos: Mutex::new(HashMap::new()),
            assets: assets.and_then(|p| p.canonicalize().ok()),
        })
    }
    pub fn has_dynamic_features(&self) -> bool {
        self.scene()
            .ok()
            .and_then(|doc| {
                doc["objects"].as_array().map(|layers| {
                    layers
                        .iter()
                        .any(|o| o.get("particle").is_some() || o.get("image").is_some())
                })
            })
            .unwrap_or(false)
    }
    fn resolve(&self, name: &str) -> Option<Asset> {
        if !safe(name) {
            return None;
        }
        let lower = name.to_lowercase();
        if let Some(&(offset, len)) = self.entries.get(&lower) {
            return Some(Asset {
                offset,
                len,
                ..self.source.clone()
            });
        }
        if !matches!(
            lower.split('/').next(),
            Some(
                "materials" | "models" | "effects" | "particles" | "shaders" | "fonts" | "scripts" | "sounds" | "sound" | "audio"
            )
        ) {
            return None;
        }
        // WebWallGL treats all directory entries as authored sprites. Stock RG88
        // and R8 atlases need its built-in particle path to recover opacity.
        let stock = self
            .assets
            .as_deref()
            .filter(|_| !lower.starts_with("materials/particle/"));
        for root in [self.source.path.parent(), stock].into_iter().flatten() {
            if let Ok(asset) = Asset::file(&root.join(name)) {
                if asset.path.starts_with(root) {
                    return Some(asset);
                }
            }
        }
        None
    }

    // Keep the entry point fixed and expose only authored property defaults.
    pub fn properties(&self) -> Option<&Value> {
        self.properties
            .get_or_init(|| self.load_properties())
            .as_ref()
    }

    fn load_properties(&self) -> Option<Value> {
        let asset = self.resolve("project.json").or_else(|| {
            let dir = self.source.path.parent()?;
            let file = Asset::file(&dir.join("project.json")).ok()?;
            (file.path.parent()? == dir).then_some(file)
        })?;
        let bytes = asset.bytes(4 << 20).ok()?;
        let mut project: Value =
            serde_json::from_slice(bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes)).ok()?;
        let properties = project.get_mut("general")?.get_mut("properties")?;
        properties.is_object().then(|| properties.take())
    }

    fn scene(&self) -> io::Result<Value> {
        let bytes = self
            .resolve("scene.json")
            .ok_or_else(|| invalid("Missing scene"))?
            .bytes(16 << 20)?;
        let scene: Value =
            serde_json::from_slice(bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(&bytes))?;
        let objects = scene["objects"]
            .as_array()
            .ok_or_else(|| invalid("No objects"))?;
        if objects.len() > 4096 || !objects.iter().all(Value::is_object) {
            return Err(invalid("Invalid scene objects"));
        }
        Ok(scene)
    }

    fn cache_video(&self, key: String, entry: Option<VideoEntry>) {
        if let Ok(mut cache) = self.videos.lock() {
            if cache.len() < 256 || cache.contains_key(&key) {
                cache.insert(key, entry);
            }
        }
    }

    fn verify_source_for(&self, asset: &Asset) -> io::Result<()> {
        if asset.same_backing(&self.source) {
            Ok(())
        } else {
            self.source.check().map(|_| ())
        }
    }

    // A failed probe always falls back to the original asset for ordinary reads.
    pub fn texture(&self, name: &str, video_only: bool) -> Option<SceneTexture> {
        if !is_tex(name) {
            return None;
        }
        let normalized = name.replace('\\', "/");
        let key = normalized.to_lowercase();
        if video_only {
            if let Ok(cache) = self.videos.lock() {
                if let Some(cached) = cache.get(&key) {
                    let entry = cached.clone()?;
                    drop(cache);
                    self.verify_source_for(&entry.media).ok()?;
                    entry.media.check().ok()?;
                    return Some(SceneTexture::Video {
                        media: entry.media,
                        width: entry.width,
                        height: entry.height,
                    });
                }
            }
        }
        let asset = self.resolve(&normalized)?;
        self.verify_source_for(&asset).ok()?;
        let probed = asset
            .section(|reader| probe_tex(&asset, reader, video_only))
            .ok()?;
        match probed {
            ProbedTex::Video(entry) => {
                self.cache_video(key, Some(entry.clone()));
                Some(SceneTexture::Video {
                    media: entry.media,
                    width: entry.width,
                    height: entry.height,
                })
            }
            ProbedTex::Image(bytes) => {
                self.cache_video(key, None);
                Some(SceneTexture::Image(bytes))
            }
            ProbedTex::Raw => {
                self.cache_video(key, None);
                None
            }
        }
    }

    pub fn read_asset(&self, name: &str) -> io::Result<Option<SceneAsset>> {
        if name.eq_ignore_ascii_case("scene.json") {
            return self.read(name).map(|opt| opt.map(SceneAsset::Bytes));
        }
        let normalized = name.replace('\\', "/");
        if !is_allowed_asset(&normalized) {
            return Ok(None);
        }
        let tex_asset = is_tex(&normalized);
        let key = if tex_asset {
            let key = normalized.to_lowercase();
            if let Ok(cache) = self.videos.lock() {
                if let Some(Some(entry)) = cache.get(&key) {
                    let entry = entry.clone();
                    drop(cache);
                    self.verify_source_for(&entry.media)?;
                    entry.media.check()?;
                    return Ok(Some(SceneAsset::Video {
                        width: entry.width,
                        height: entry.height,
                    }));
                }
            }
            Some(key)
        } else {
            None
        };
        let Some(asset) = self.resolve(&normalized) else {
            return Ok(None);
        };
        self.verify_source_for(&asset)?;
        if !tex_asset {
            return asset.bytes(256 << 20).map(|b| Some(SceneAsset::Bytes(b)));
        }
        let mut cached_video = None;
        let result = asset.section(|reader| match probe_tex(&asset, reader, false)? {
            ProbedTex::Video(entry) => {
                let (width, height) = (entry.width, entry.height);
                cached_video = Some(Some(entry));
                Ok(SceneAsset::Video { width, height })
            }
            ProbedTex::Image(bytes) => {
                cached_video = Some(None);
                Ok(SceneAsset::Bytes(bytes))
            }
            ProbedTex::Raw => {
                cached_video = Some(None);
                if asset.len > 256 << 20 {
                    return Err(invalid("Asset too large"));
                }
                reader.seek(SeekFrom::Start(0))?;
                let mut bytes = vec![0; asset.len as usize];
                reader.read_exact(&mut bytes)?;
                Ok(SceneAsset::Bytes(bytes))
            }
        })?;
        if let (Some(key), Some(entry)) = (key, cached_video) {
            self.cache_video(key, entry);
        }
        Ok(Some(result))
    }

    pub fn read_video_asset<T>(
        &self,
        name: &str,
        read: impl FnOnce(&mut dyn crate::background::VideoReader, u64) -> T,
    ) -> Option<T> {
        if !is_tex(name) {
            return None;
        }
        let normalized = name.replace('\\', "/");
        let key = normalized.to_lowercase();
        if let Ok(cache) = self.videos.lock() {
            if let Some(cached) = cache.get(&key) {
                let entry = cached.clone()?;
                drop(cache);
                self.verify_source_for(&entry.media).ok()?;
                return entry
                    .media
                    .section(|reader| Ok(read(reader, entry.media.len)))
                    .ok();
            }
        }
        let asset = self.resolve(&normalized)?;
        self.verify_source_for(&asset).ok()?;
        let mut file = BufReader::new(asset.check().ok()?);
        let probed = {
            let mut section = SectionReader::new(&mut file, asset.offset, asset.len).ok()?;
            probe_tex(&asset, &mut section, true).ok()?
        };
        let ProbedTex::Video(entry) = probed else {
            self.cache_video(key, None);
            return None;
        };
        self.cache_video(key, Some(entry.clone()));
        let mut section = SectionReader::new(&mut file, entry.media.offset, entry.media.len).ok()?;
        Some(read(&mut section, entry.media.len))
    }

    pub fn read(&self, name: &str) -> io::Result<Option<Vec<u8>>> {
        if name.eq_ignore_ascii_case("scene.json") {
            let mut scene = self.scene()?;
            purify::prepare(
                scene["objects"].as_array_mut().unwrap(),
                self.properties().unwrap_or(&Value::Null),
            );
            return Ok(Some(serde_json::to_vec(&scene)?));
        }
        let name = name.replace('\\', "/");
        if !is_allowed_asset(&name) {
            return Ok(None);
        }
        let Some(asset) = self.resolve(&name) else {
            return Ok(None);
        };
        self.verify_source_for(&asset)?;
        asset.bytes(256 << 20).map(Some)
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn rejects_escape() {
        for p in ["../a", "/a", "C:/x", "a\\b", "a/./b", "a/.. /x"] {
            assert!(!safe(p))
        }
    }
    #[test]
    fn subject_preserves_effects_and_project_defaults() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("scene.pkg");
        let scene = json!({"objects":[
            {"name":"Spectrum","visible":{"user":{"name":"display","condition":"1"},"value":true}},
            {"image":"models/main.json","effects":[{"file":"effects/water.json"}]},
            {"particle":"particles/petals.json"}
        ]});
        crate::package::write_package(
            &mut File::create(&path).unwrap(),
            &mut crate::package::Package {
                magic: "PKGV0005".into(),
                data_start: 0,
                entries: vec![crate::package::PackageEntry::new(
                    "scene.json".into(),
                    serde_json::to_vec(&scene).unwrap(),
                )],
            },
        )
        .unwrap();
        let archive = SceneArchive::open(&path, None).unwrap();
        assert!(archive.load_properties().is_none());
        let properties = json!({"display":{"type":"combo","value":"1"}});
        std::fs::write(
            dir.path().join("project.json"),
            json!({"general":{"properties":properties},"file":"other.json"}).to_string(),
        )
        .unwrap();
        assert_eq!(archive.properties(), Some(&properties));
        let filtered: Value =
            serde_json::from_slice(&archive.read("scene.json").unwrap().unwrap()).unwrap();
        assert_eq!(filtered["objects"][0]["visible"], false);
        assert_eq!(filtered["objects"][1], scene["objects"][1]);
        assert_eq!(filtered["objects"][2], scene["objects"][2]);
    }

    #[test]
    fn stock_particle_atlases_use_webwallgl_fallback() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().join("assets");
        let sprite = "materials/particle/smoke/smoke2.tex";
        let file = root.join(sprite);
        std::fs::create_dir_all(file.parent().unwrap()).unwrap();
        std::fs::write(file, b"stock").unwrap();
        let path = dir.path().join("scene.pkg");
        crate::package::write_package(
            &mut File::create(&path).unwrap(),
            &mut crate::package::Package {
                magic: "PKGV0005".into(),
                data_start: 0,
                entries: vec![crate::package::PackageEntry::new(
                    "scene.json".into(),
                    b"{}".to_vec(),
                )],
            },
        )
        .unwrap();
        let scene = SceneArchive::open(&path, Some(root)).unwrap();
        assert!(scene.read(sprite).unwrap().is_none());
    }

    #[test]
    fn invalidates_source() {
        let f = tempfile::NamedTempFile::new().unwrap();
        let a = Asset::file(f.path()).unwrap();
        std::fs::write(f.path(), b"x").unwrap();
        assert!(a.check().is_err());
    }
}

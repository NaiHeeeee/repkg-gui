use crate::binary::{invalid, is_mp4, read_bytes, SectionReader};
use crate::package::{read_package, EntryType, Package};
use crate::tex_converter::{convert_tex, decode_preview_image};
use crate::tex_reader::{can_animate_preview, load_preview_tex_from_headers, read_tex_headers, MAX_STATIC_PREVIEW_PIXELS};
use crate::tex_types::TexFlags;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fs::File;
use std::io::{self, BufReader, Cursor, Read, Seek, SeekFrom};
use std::path::Path;

#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct Selection {
    pub version: String,
    pub indices: Vec<usize>,
}

#[derive(Serialize)]
pub struct Directory {
    pub version: String,
    pub entries: Vec<Entry>,
}

#[derive(Serialize)]
pub struct Entry {
    pub path: String,
    pub size: u32,
    pub kind: &'static str,
}

fn version(file: &File, package: &Package) -> io::Result<String> {
    let meta = file.metadata()?;
    let mut hash = Sha256::new();
    hash.update(meta.len().to_le_bytes());
    hash.update(
        meta.modified()?
            .duration_since(std::time::UNIX_EPOCH)
            .map_err(io::Error::other)?
            .as_nanos()
            .to_le_bytes(),
    );
    hash.update(package.data_start.to_le_bytes());
    for e in &package.entries {
        hash.update((e.path.len() as u64).to_le_bytes());
        hash.update(e.path.as_bytes());
        hash.update(e.offset.to_le_bytes());
        hash.update(e.length.to_le_bytes());
    }
    Ok(format!("{:x}", hash.finalize()))
}

pub(crate) fn verify(file: &File, package: &Package, expected: &str) -> io::Result<()> {
    if version(file, package)? != expected {
        return Err(invalid("Package changed. Reopen the browser."));
    }
    Ok(())
}

fn kind(path: &str) -> &'static str {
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

fn open(path: &Path) -> io::Result<(BufReader<File>, Package)> {
    if !matches!(crate::extension(path).as_str(), "pkg" | "mpkg")
        || !path.is_absolute()
        || !path.symlink_metadata()?.is_file()
    {
        return Err(invalid("Expected a regular package"));
    }
    let mut reader = BufReader::new(File::open(path)?);
    let package = read_package(&mut reader, false)?;
    Ok((reader, package))
}

pub fn list(path: &Path) -> io::Result<Directory> {
    let (reader, package) = open(path)?;
    Ok(Directory {
        version: version(reader.get_ref(), &package)?,
        entries: package
            .entries
            .into_iter()
            .map(|e| Entry {
                kind: kind(&e.path),
                path: e.path.replace('\\', "/"),
                size: e.length,
            })
            .collect(),
    })
}

pub struct Media {
    file: File,
    pub start: u64,
    pub length: u64,
    pub mime: &'static str,
}

impl Media {
    pub fn read<T>(
        &mut self,
        callback: impl FnOnce(&mut dyn crate::background::VideoReader) -> T,
    ) -> io::Result<T> {
        let mut section = SectionReader::new(&mut self.file, self.start, self.length)?;
        Ok(callback(&mut section))
    }
}

pub fn open_tex_video(path: &Path) -> io::Result<Option<Media>> {
    if !path.is_absolute() || !crate::extension(path).eq_ignore_ascii_case("tex") || !path.symlink_metadata()?.is_file() {
        return Ok(None);
    }
    let mut file = File::open(path)?;
    let length = file.metadata()?.len();
    let Some((start, length)) = texture_video_range(&mut file, 0, length)? else { return Ok(None); };
    let mut section = SectionReader::new(&mut file, start, length)?;
    validate_video(&mut section, "mp4")?;
    Ok(Some(Media { file, start, length, mime: "video/mp4" }))
}

pub fn open_media(path: &Path, expected: &str, index: usize) -> io::Result<Option<Media>> {
    let (reader, package) = open(path)?;
    media(reader.into_inner(), package, expected, index)
}

pub fn media_from_file(mut file: File, expected: &str, index: usize) -> io::Result<Option<Media>> {
    file.rewind()?;
    let package = read_package(&mut BufReader::new(&file), false)?;
    media(file, package, expected, index)
}

fn media(
    mut file: File,
    package: Package,
    expected: &str,
    index: usize,
) -> io::Result<Option<Media>> {
    verify(&file, &package, expected)?;
    let e = package
        .entries
        .get(index)
        .ok_or_else(|| invalid("Invalid entry"))?;
    let mut start = package.data_start + u64::from(e.offset);
    let mut length = u64::from(e.length);
    let mime = match crate::extension(Path::new(&e.path)).as_str() {
        "tex" => {
            let Some((offset, size)) = texture_video_range(&mut file, start, length)? else {
                return Ok(None);
            };
            start += offset;
            length = size;
            "video/mp4"
        }
        "mp4" | "m4v" => "video/mp4",
        "webm" => "video/webm",
        "mov" => "video/quicktime",
        "mkv" => "video/x-matroska",
        "avi" => "video/x-msvideo",
        "3gp" => "video/3gpp",
        "mp3" => "audio/mpeg",
        "wav" => "audio/wav",
        "m4a" => "audio/mp4",
        "aac" => "audio/aac",
        "ogg" | "opus" => "audio/ogg",
        "weba" => "audio/webm",
        "flac" => "audio/flac",
        _ => return Ok(None),
    };
    if length == 0 {
        return Err(invalid("Empty media"));
    }
    Ok(Some(Media {
        file,
        start,
        length,
        mime,
    }))
}

fn texture_video_range(
    reader: &mut (impl Read + Seek),
    start: u64,
    length: u64,
) -> io::Result<Option<(u64, u64)>> {
    use crate::tex_types::FreeImageFormat;
    let mut section = SectionReader::new(reader, start, length)?;
    let (tex, offset) = crate::tex_reader::background_header(&mut section)?;
    if !tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
        && tex.image_format != FreeImageFormat::Mp4
    {
        return Ok(None);
    }
    let mip = &tex.images[0].mipmaps[0];
    if mip.lz4 {
        return Ok(None);
    }
    if offset > length || mip.stored_length as u64 > length - offset {
        return Err(invalid("Invalid embedded video range"));
    }
    Ok(Some((offset, mip.stored_length as u64)))
}

const RESOURCE_LIMIT: u64 = crate::background::LIMIT;
const RESOURCE_GIF_FRAMES: usize = 120;

fn check_size(length: u64) -> io::Result<()> {
    if length == 0 || length > RESOURCE_LIMIT {
        return Err(invalid("Resource is empty or exceeds 64 MiB"));
    }
    Ok(())
}

fn png(image: image::DynamicImage) -> io::Result<Vec<u8>> {
    let mut output = Cursor::new(Vec::new());
    image
        .write_to(&mut output, image::ImageFormat::Png)
        .map_err(io::Error::other)?;
    let bytes = output.into_inner();
    check_size(bytes.len() as u64)?;
    Ok(bytes)
}

fn image_extension(format: image::ImageFormat) -> Option<&'static str> {
    match format {
        image::ImageFormat::Png => Some("png"),
        image::ImageFormat::Jpeg => Some("jpg"),
        image::ImageFormat::Gif => Some("gif"),
        image::ImageFormat::WebP => Some("webp"),
        image::ImageFormat::Bmp => Some("bmp"),
        _ => None,
    }
}

fn resource_image(bytes: Vec<u8>, texture: bool) -> io::Result<(&'static str, Vec<u8>)> {
    check_size(bytes.len() as u64)?;
    let format = image::guess_format(&bytes).map_err(io::Error::other)?;
    let extension = image_extension(format).ok_or_else(|| invalid("Unsupported image format"))?;
    let decoded = decode_preview_image(&bytes, MAX_STATIC_PREVIEW_PIXELS)?;
    if extension == "bmp" || (texture && !matches!(extension, "png" | "gif")) {
        return Ok(("png", png(decoded)?));
    }
    Ok((extension, bytes))
}

fn resource_texture(reader: &mut (impl Read + Seek)) -> io::Result<(&'static str, Vec<u8>)> {
    decode_resource_texture(reader, false)
}

pub fn standalone_background_texture(reader: &mut (impl Read + Seek)) -> io::Result<(&'static str, Vec<u8>)> {
    decode_resource_texture(reader, true)
}

fn decode_resource_texture(reader: &mut (impl Read + Seek), standalone: bool) -> io::Result<(&'static str, Vec<u8>)> {
    let (tex, offsets) = read_tex_headers(reader)?;
    let raw_static = tex.image_format == crate::tex_types::FreeImageFormat::Unknown
        && !tex.header.flags.contains(TexFlags::IS_GIF)
        && !tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE);
    let edge = if standalone && raw_static {
        // Prefer the largest mipmap whose decoded pixels fit the existing static budget.
        tex.images[0].mipmaps.iter()
            .filter(|mip| mip.width > 0 && mip.height > 0 && u64::from(mip.width) * u64::from(mip.height) <= MAX_STATIC_PREVIEW_PIXELS)
            .map(|mip| mip.width.max(mip.height))
            .max().ok_or_else(|| invalid("Texture exceeds preview pixel budget"))?
    } else {
        u32::MAX
    };
    let (mut tex, mipmap) = load_preview_tex_from_headers(
        reader, tex, offsets, edge, RESOURCE_GIF_FRAMES, RESOURCE_LIMIT as usize,
    )?;
    if tex.header.flags.contains(TexFlags::IS_GIF)
        && !tex
            .animation
            .as_ref()
            .is_some_and(|animation| can_animate_preview(animation, u32::MAX, RESOURCE_GIF_FRAMES))
    {
        return Err(invalid("Texture animation exceeds preview budget"));
    }
    if standalone && raw_static && (mipmap != 0 || u64::from(tex.header.image_width) * u64::from(tex.header.image_height) > MAX_STATIC_PREVIEW_PIXELS) {
        let mip = &tex.images[0].mipmaps[mipmap];
        let active = |size: u32, texture: u32, image: u32| {
            if texture > image && image > 0 {
                ((u64::from(size) * u64::from(image) + u64::from(texture) / 2) / u64::from(texture))
                    .clamp(1, u64::from(size)) as u32
            } else {
                size
            }
        };
        tex.header.image_width = active(mip.width, tex.header.texture_width, tex.header.image_width);
        tex.header.image_height = active(mip.height, tex.header.texture_height, tex.header.image_height);
        tex.header.texture_width = mip.width;
        tex.header.texture_height = mip.height;
    }
    if !tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
        && tex.image_format != crate::tex_types::FreeImageFormat::Mp4
        && u64::from(tex.header.image_width) * u64::from(tex.header.image_height)
            > MAX_STATIC_PREVIEW_PIXELS
    {
        return Err(invalid("Texture exceeds preview pixel budget"));
    }
    if mipmap != 0 {
        tex.images[0].mipmaps.swap(0, mipmap);
    }
    let converted = convert_tex(&tex)?;
    let extension = converted.extension;
    let bytes = converted.bytes.into_owned();
    drop(tex);
    check_size(bytes.len() as u64)?;
    if extension == "mp4" {
        return Ok((extension, bytes));
    }
    resource_image(bytes, true)
}

fn validate_video(input: &mut (impl Read + Seek), extension: &str) -> io::Result<()> {
    let mut header = [0; 12];
    input.read_exact(&mut header)?;
    input.rewind()?;
    let valid = match extension {
        "mp4" => header.get(4..8) == Some(b"ftyp"),
        "mov" => matches!(&header[4..8], b"ftyp" | b"moov" | b"mdat" | b"wide"),
        "webm" => header.starts_with(&[0x1a, 0x45, 0xdf, 0xa3]),
        "avi" => header.starts_with(b"RIFF") && &header[8..12] == b"AVI ",
        _ => false,
    };
    if !valid {
        return Err(invalid("Invalid background video"));
    }
    Ok(())
}

// Package contents are addressed by a verified index. Only a validated file name
// reaches the cache writer, which chooses its own content-hashed destination.
pub fn with_resource_background<T>(
    path: &Path,
    expected: &str,
    index: usize,
    write: impl FnOnce(&str, &str, &mut dyn Read) -> io::Result<T>,
) -> io::Result<T> {
    if !path.is_absolute()
        || path
            .components()
            .any(|part| matches!(part, std::path::Component::ParentDir))
    {
        return Err(invalid("Invalid package path"));
    }
    for ancestor in path.ancestors() {
        let metadata = ancestor.symlink_metadata()?;
        #[cfg(windows)]
        {
            use std::os::windows::fs::MetadataExt;
            if metadata.file_attributes() & 0x400 != 0 {
                return Err(invalid("Linked package path"));
            }
        }
        if metadata.file_type().is_symlink() {
            return Err(invalid("Linked package path"));
        }
    }
    let (mut reader, package) = open(path)?;
    verify(reader.get_ref(), &package, expected)?;
    let entry = package
        .entries
        .get(index)
        .ok_or_else(|| invalid("Invalid entry"))?;
    let safe = crate::safe_archive_path(&entry.path)?;
    let stem = safe
        .file_stem()
        .and_then(|name| name.to_str())
        .ok_or_else(|| invalid("Invalid resource name"))?;
    let extension = crate::extension(&safe);
    let start = package.data_start + u64::from(entry.offset);
    let length = u64::from(entry.length);
    check_size(length)?;

    let result = if entry.kind == EntryType::Tex {
        if let Some((offset, size)) = texture_video_range(&mut reader, start, length)? {
            check_size(size)?;
            let mut input = SectionReader::new(&mut reader, start + offset, size)?;
            validate_video(&mut input, "mp4")?;
            write(stem, "mp4", &mut input)?
        } else {
            let mut input = SectionReader::new(&mut reader, start, length)?;
            let (extension, bytes) = resource_texture(&mut input)?;
            write(stem, extension, &mut bytes.as_slice())?
        }
    } else if matches!(extension.as_str(), "mp4" | "webm" | "mov" | "avi") {
        let mut input = SectionReader::new(&mut reader, start, length)?;
        validate_video(&mut input, &extension)?;
        write(stem, &extension, &mut input)?
    } else if matches!(extension.as_str(), "jpg" | "jpeg" | "png" | "gif" | "webp") {
        let mut input = SectionReader::new(&mut reader, start, length)?;
        let bytes = read_bytes(&mut input, length as usize)?;
        let (actual, bytes) = resource_image(bytes, false)?;
        if actual != extension && !(extension == "jpeg" && actual == "jpg") {
            return Err(invalid("Image format does not match resource extension"));
        }
        write(stem, &extension, &mut bytes.as_slice())?
    } else {
        return Err(invalid("Unsupported background format"));
    };
    verify(reader.get_ref(), &package, expected)?;
    Ok(result)
}

pub fn preview(path: &Path, expected: &str, index: usize) -> io::Result<Vec<u8>> {
    let (mut reader, package) = open(path)?;
    verify(reader.get_ref(), &package, expected)?;
    let e = package
        .entries
        .get(index)
        .ok_or_else(|| invalid("Invalid entry"))?;
    let start = package.data_start + u64::from(e.offset);
    if e.kind == EntryType::Tex {
        let mut section = SectionReader::new(&mut reader, start, e.length.into())?;
        check_size(u64::from(e.length))?;
        return Ok(resource_texture(&mut section)?.1);
    }
    let kind = kind(&e.path);
    if kind == "other" || (kind != "text" && u64::from(e.length) > RESOURCE_LIMIT) {
        return Err(invalid("Preview unavailable"));
    }
    reader.seek(SeekFrom::Start(start))?;
    let len = if kind == "text" {
        e.length.min(128 * 1024)
    } else {
        e.length
    };
    let bytes = read_bytes(&mut reader, len as usize)?;
    match kind {
        "text" => Ok(bytes),
        "video" if is_mp4(&bytes) => Ok(bytes),
        "image" => Ok(resource_image(bytes, false)?.1),
        _ => Err(invalid("Preview unavailable")),
    }
}

use crate::binary::{invalid, is_mp4, read_bytes, SectionReader};
use crate::package::{read_package, EntryType, Package};
use crate::tex_converter::{render_image_preview, render_tex_preview};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::fs::File;
use std::io::{self, BufReader, Seek, SeekFrom};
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
    use crate::tex_types::{FreeImageFormat, TexFlags};
    verify(&file, &package, expected)?;
    let e = package
        .entries
        .get(index)
        .ok_or_else(|| invalid("Invalid entry"))?;
    let mut start = package.data_start + u64::from(e.offset);
    let mut length = u64::from(e.length);
    let mime = match crate::extension(Path::new(&e.path)).as_str() {
        "tex" => {
            let mut section = SectionReader::new(&mut file, start, length)?;
            let (tex, offset) = crate::tex_reader::background_header(&mut section)?;
            if !tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
                && tex.image_format != FreeImageFormat::Mp4
            {
                return Ok(None);
            }
            let mip = &tex.images[0].mipmaps[0];
            if mip.lz4 {
                // The bounded preview decoder handles compressed video.
                return Ok(None);
            }
            if offset > length || mip.stored_length as u64 > length - offset {
                return Err(invalid("Invalid embedded video range"));
            }
            start += offset;
            length = mip.stored_length as u64;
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
        return Ok(render_tex_preview(&mut section, 960)?.bytes);
    }
    let kind = kind(&e.path);
    if kind == "other" || (kind != "text" && e.length > 32 * 1024 * 1024) {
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
        "image" => {
            Ok(render_image_preview(bytes, &crate::extension(Path::new(&e.path)), 960)?.bytes)
        }
        _ => Err(invalid("Preview unavailable")),
    }
}

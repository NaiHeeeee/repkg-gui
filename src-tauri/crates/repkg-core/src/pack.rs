use super::binary::{invalid, is_mp4};
use super::package::{write_package_header, EntryType, Package, PackageEntry, MAX_PACKAGE_ENTRY_PATH_BYTES};
use super::path_safety::valid_file_name;
use super::tex_types::*;
use super::tex_writer::{compress_mipmap, write_tex};
use image::codecs::gif::GifDecoder;
use image::{AnimationDecoder, ImageDecoder, RgbaImage};
use std::borrow::Cow;
use std::fs::{self, File};
use std::io::{self, BufReader, BufWriter, Read, Write, Seek, SeekFrom};
use std::sync::atomic::{AtomicBool, Ordering};
use std::collections::HashMap;
use std::path::{Path, PathBuf};

pub const PKG_MAGIC: &str = "PKGV0005";
pub const MPKG_MAGIC: &str = "PKGM0019";

const UNSUPPORTED_VIDEO_EXTENSIONS: &[&str] = &["webm", "avi", "mov", "mkv", "flv", "wmv"];
const DEFAULT_VIDEO_WIDTH: u32 = 1920;
const DEFAULT_VIDEO_HEIGHT: u32 = 1080;

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct PackPackageOptions {
    pub magic: Option<String>,
    pub mpkg: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize)]
pub struct PackPackageReport {
    pub magic: String,
    pub entries: usize,
    pub payload_bytes: u64,
    pub output_bytes: u64,
    pub verified: bool,
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PackageVerification {
    pub magic: String,
    pub entries: usize,
    pub bytes: u64,
    pub sha256: String,
}

pub fn verify_package(path: &Path) -> io::Result<PackageVerification> {
    use sha2::{Digest, Sha256};
    let mut file = File::open(path)?;
    let before = file.metadata()?;
    let package = crate::package::read_package(&mut BufReader::new(&file), false)?;
    if !package.magic.starts_with("PKG") { return Err(invalid("Unknown package signature")); }
    let mut paths = std::collections::HashSet::new();
    for entry in &package.entries {
        let normalized = entry.path.replace('\\', "/");
        if !normalized.split('/').all(valid_file_name) || !paths.insert(normalized.to_lowercase()) {
            return Err(invalid(format!("Unsafe or duplicate package entry: {}", entry.path)));
        }
    }
    file.seek(SeekFrom::Start(0))?;
    let mut digest = Sha256::new();
    let bytes = io::copy(&mut file, &mut digest)?;
    let after = file.metadata()?;
    if bytes != before.len() || before.len() != after.len() || before.modified()? != after.modified()? {
        return Err(invalid("Package changed during verification"));
    }
    Ok(PackageVerification { magic: package.magic, entries: package.entries.len(), bytes, sha256: format!("{:x}", digest.finalize()) })
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PackTexOptions {
    pub format: TexFormat,
    pub lz4: bool,
    pub no_gif: bool,
    pub video_width: Option<u32>,
    pub video_height: Option<u32>,
}

impl Default for PackTexOptions {
    fn default() -> Self {
        Self {
            format: TexFormat::Rgba8888,
            lz4: false,
            no_gif: false,
            video_width: None,
            video_height: None,
        }
    }
}

pub fn is_video_path(path: &Path) -> bool {
    path.extension()
        .and_then(|ext| ext.to_str())
        .is_some_and(|ext| ext.eq_ignore_ascii_case("mp4"))
}

pub fn image_to_tex(image: &RgbaImage, format: TexFormat, lz4: bool) -> io::Result<Tex> {
    let (image_width, image_height) = image.dimensions();
    let tex_width = next_power_of_two(image_width)?;
    let tex_height = next_power_of_two(image_height)?;
    let padded = pad_rgba(image, tex_width, tex_height)?;
    let (mipmap_format, pixel_data) = encode_raw_pixels(&padded, tex_width, tex_height, format)?;
    let mut mipmap = TexMipmap {
        width: tex_width,
        height: tex_height,
        format: mipmap_format,
        lz4: false,
        decompressed_length: pixel_data.len(),
        stored_length: pixel_data.len(),
        condition_json: None,
        bytes: Some(pixel_data),
    };
    if lz4 {
        compress_mipmap(&mut mipmap)?;
    }
    Ok(Tex {
        header: TexHeader {
            format,
            flags: TexFlags::NONE,
            texture_width: tex_width,
            texture_height: tex_height,
            image_width,
            image_height,
            unknown: 0,
        },
        version: TexImageContainerVersion::V2,
        image_format: FreeImageFormat::Unknown,
        images: vec![TexImage {
            mipmaps: vec![mipmap],
        }],
        animation: None,
    })
}

pub fn gif_file_to_tex(path: &Path, lz4: bool) -> io::Result<Tex> {
    let decoder = GifDecoder::new(BufReader::new(File::open(path)?))
        .map_err(|error| invalid(format!("Failed to decode GIF: {error}")))?;
    let (gif_width, gif_height) = decoder.dimensions();
    let tex_width = next_power_of_two(gif_width)?;
    let tex_height = next_power_of_two(gif_height)?;
    let frame_bytes = pixel_bytes(tex_width, tex_height, 4)?;
    let mut images = Vec::new();
    let mut frame_infos = Vec::new();

    for (index, frame) in decoder.into_frames().enumerate() {
        if index >= MAXIMUM_IMAGE_COUNT {
            return Err(invalid("GIF frame count exceeds TEX image limit"));
        }
        if index >= MAXIMUM_MIPMAP_BYTE_COUNT / frame_bytes {
            return Err(invalid("GIF frames exceed TEX pixel byte limit"));
        }
        let frame = frame.map_err(|error| invalid(format!("Failed to decode GIF frame: {error}")))?;
        let (num, den) = frame.delay().numer_denom_ms();
        let time = if den == 0 {
            0.0
        } else {
            (num as f32 / den as f32) / 1000.0
        };
        let buffer = frame.into_buffer();
        if buffer.dimensions() != (gif_width, gif_height) {
            return Err(invalid("GIF frame dimensions differ from canvas"));
        }
        let pixels = pad_rgba(&buffer, tex_width, tex_height)?.into_owned();
        let mut mipmap = TexMipmap {
            width: tex_width,
            height: tex_height,
            format: MipmapFormat::Rgba8888,
            lz4: false,
            decompressed_length: pixels.len(),
            stored_length: pixels.len(),
            condition_json: None,
            bytes: Some(pixels),
        };
        if lz4 {
            compress_mipmap(&mut mipmap)?;
        }
        images.push(TexImage {
            mipmaps: vec![mipmap],
        });
        frame_infos.push(TexFrameInfo {
            image_id: index,
            time,
            x: 0.0,
            y: 0.0,
            width: gif_width as f32,
            width_y: 0.0,
            height_x: 0.0,
            height: gif_height as f32,
        });
    }

    if images.is_empty() {
        return Err(invalid("GIF contains no frames"));
    }
    Ok(Tex {
        header: TexHeader {
            format: TexFormat::Rgba8888,
            flags: TexFlags::IS_GIF,
            texture_width: tex_width,
            texture_height: tex_height,
            image_width: gif_width,
            image_height: gif_height,
            unknown: 0,
        },
        version: TexImageContainerVersion::V3,
        image_format: FreeImageFormat::Unknown,
        images,
        animation: Some(TexFrameInfoContainer {
            version: FrameVersion::V3,
            width: gif_width,
            height: gif_height,
            frames: frame_infos,
        }),
    })
}

pub fn video_bytes_to_tex(
    video_bytes: Vec<u8>,
    width: Option<u32>,
    height: Option<u32>,
) -> io::Result<Tex> {
    if video_bytes.len() > MAXIMUM_MIPMAP_STORED_LENGTH {
        return Err(invalid("Video payload exceeds TEX size limit"));
    }
    if !is_mp4(&video_bytes) {
        return Err(invalid("Expected MP4 magic header"));
    }
    let probed = if width.is_none_or(|w| w == 0) || height.is_none_or(|h| h == 0) {
        probe_mp4_dimensions(&video_bytes)
    } else {
        None
    };
    let width = width
        .filter(|&w| w > 0)
        .or_else(|| probed.map(|(w, _)| w))
        .unwrap_or(DEFAULT_VIDEO_WIDTH);
    let height = height
        .filter(|&h| h > 0)
        .or_else(|| probed.map(|(_, h)| h))
        .unwrap_or(DEFAULT_VIDEO_HEIGHT);
    let tex_width = next_power_of_two(width)?;
    let tex_height = next_power_of_two(height)?;
    let length = video_bytes.len();

    Ok(Tex {
        header: TexHeader {
            format: TexFormat::Rgba8888,
            flags: TexFlags::IS_VIDEO_TEXTURE,
            texture_width: tex_width,
            texture_height: tex_height,
            image_width: width,
            image_height: height,
            unknown: 0,
        },
        version: TexImageContainerVersion::V4,
        image_format: FreeImageFormat::Mp4,
        images: vec![TexImage {
            mipmaps: vec![TexMipmap {
                width: tex_width,
                height: tex_height,
                format: MipmapFormat::Mp4,
                lz4: false,
                decompressed_length: length,
                stored_length: length,
                condition_json: Some(String::new()),
                bytes: Some(video_bytes),
            }],
        }],
        animation: None,
    })
}

pub fn video_file_to_tex(
    path: &Path,
    width: Option<u32>,
    height: Option<u32>,
) -> io::Result<Tex> {
    let limit = MAXIMUM_MIPMAP_STORED_LENGTH as u64;
    let file = File::open(path)?;
    if !(1..=limit).contains(&file.metadata()?.len()) {
        return Err(invalid("Video payload is empty or exceeds TEX size limit"));
    }
    let mut bytes = Vec::new();
    file.take(limit + 1).read_to_end(&mut bytes)?;
    video_bytes_to_tex(bytes, width, height)
}

pub fn image_file_to_tex(path: &Path, options: &PackTexOptions) -> io::Result<Tex> {
    if is_video_path(path) {
        return video_file_to_tex(path, options.video_width, options.video_height);
    }
    let extension = path.extension().and_then(|ext| ext.to_str()).unwrap_or("");
    if UNSUPPORTED_VIDEO_EXTENSIONS.iter().any(|ext| extension.eq_ignore_ascii_case(ext)) {
        return Err(invalid("Only MP4 video can be packed into TEX"));
    }
    let is_gif = extension.eq_ignore_ascii_case("gif");
    if is_gif && !options.no_gif {
        return gif_file_to_tex(path, options.lz4);
    }
    let image = image::open(path)
        .map_err(|error| invalid(format!("Failed to decode image: {error}")))?
        .into_rgba8();
    image_to_tex(&image, options.format, options.lz4)
}

pub fn pack_tex_file(input: &Path, output: &Path, options: &PackTexOptions) -> io::Result<()> {
    pack_tex_file_with_overwrite(input, output, options, true)
}

pub fn pack_tex_file_with_overwrite(input: &Path, output: &Path, options: &PackTexOptions, overwrite: bool) -> io::Result<()> {
    let source = input.canonicalize()?;
    if canonical_existing_path(output)?.as_ref() == Some(&source) {
        return Err(invalid("Input and output refer to the same file"));
    }
    let tex = image_file_to_tex(input, options)?;
    write_atomically(output, overwrite, |writer| {
        write_tex(writer, &tex)?;
        writer.flush()?;
        let file = writer.get_mut();
        file.seek(SeekFrom::Start(0))?;
        crate::tex_reader::read_tex_headers(file)?;
        Ok(())
    })
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Deserialize, serde::Serialize)]
#[serde(rename_all = "lowercase")]
pub enum ConflictPolicy { Skip, Overwrite, Rename }

#[derive(Default, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PackMediaReport {
    pub completed: usize,
    pub skipped: usize,
    pub errors: Vec<String>,
    pub cancelled: bool,
    pub input_bytes: u64,
    pub output_bytes: u64,
}

pub fn pack_media_batch(inputs: &[PathBuf], output_dir: &Path, options: &PackTexOptions, conflict: ConflictPolicy,
    cancel: Option<&AtomicBool>, on_progress: &mut dyn FnMut(PackProgress<'_>)) -> io::Result<PackMediaReport> {
    fs::create_dir_all(output_dir)?;
    let mut report = PackMediaReport::default();
    for (index, path) in inputs.iter().enumerate() {
        if check_cancel(cancel).is_err() { report.cancelled = true; break; }
        on_progress(PackProgress { current: index, total: inputs.len(), entry_path: &path.to_string_lossy() });
        let Some(stem) = path.file_stem() else { report.skipped += 1; continue; };
        let mut suffix = 0usize;
        loop {
            if check_cancel(cancel).is_err() { report.cancelled = true; break; }
            let name = if suffix == 0 { format!("{}.tex", stem.to_string_lossy()) } else { format!("{}_{suffix}.tex", stem.to_string_lossy()) };
            let output = output_dir.join(name);
            if output.exists() && !matches!(conflict, ConflictPolicy::Overwrite) {
                if matches!(conflict, ConflictPolicy::Skip) { report.skipped += 1; break; }
                suffix += 1;
                continue;
            }
            let result = pack_tex_file_with_overwrite(path, &output, options, matches!(conflict, ConflictPolicy::Overwrite));
            match result {
                Ok(()) => {
                    report.completed += 1;
                    report.input_bytes += fs::metadata(path).map(|m| m.len()).unwrap_or_default();
                    report.output_bytes += fs::metadata(&output).map(|m| m.len()).unwrap_or_default();
                }
                Err(e) if e.kind() == io::ErrorKind::AlreadyExists && matches!(conflict, ConflictPolicy::Rename) => { suffix += 1; continue; }
                Err(e) if e.kind() == io::ErrorKind::AlreadyExists && matches!(conflict, ConflictPolicy::Skip) => report.skipped += 1,
                Err(e) => report.errors.push(format!("{}: {e}", path.display())),
            }
            break;
        }
        if report.cancelled { break; }
    }
    report.cancelled |= check_cancel(cancel).is_err();
    Ok(report)
}

pub struct PackProgress<'a> {
    pub current: usize,
    pub total: usize,
    pub entry_path: &'a str,
}

fn check_cancel(cancel: Option<&AtomicBool>) -> io::Result<()> {
    if cancel.is_some_and(|flag| flag.load(Ordering::Relaxed)) {
        return Err(io::Error::new(io::ErrorKind::Interrupted, "Packing cancelled"));
    }
    Ok(())
}

fn copy_exact(input: &mut impl Read, output: &mut impl Write, length: u64, cancel: Option<&AtomicBool>) -> io::Result<()> {
    let mut remaining = length;
    let mut buffer = vec![0u8; 1024 * 1024];
    while remaining > 0 {
        check_cancel(cancel)?;
        let count = (remaining as usize).min(buffer.len());
        input.read_exact(&mut buffer[..count])?;
        output.write_all(&buffer[..count])?;
        remaining -= count as u64;
    }
    Ok(())
}

pub fn pack_directory(
    input_dir: &Path, output: &Path, options: &PackPackageOptions,
) -> io::Result<PackPackageReport> {
    pack_directory_with_hooks(input_dir, output, options, None, &mut |_| {})
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PackDirectoryInfo {
    pub file_count: usize,
    pub total_bytes: u64,
    pub has_scene_json: bool,
    pub has_project_json: bool,
}

pub fn inspect_directory(input_dir: &Path) -> io::Result<PackDirectoryInfo> {
    let metadata = fs::symlink_metadata(input_dir)?;
    if !metadata.is_dir() || is_link(&metadata) { return Err(invalid("Invalid directory")); }
    let mut files = Vec::new();
    collect_directory_files(&input_dir.canonicalize()?, "", None, &mut files)?;
    Ok(PackDirectoryInfo {
        file_count: files.len(), total_bytes: files.iter().map(|file| file.2 as u64).sum(),
        has_scene_json: files.iter().any(|file| file.0 == "scene.json"),
        has_project_json: files.iter().any(|file| file.0 == "project.json"),
    })
}

pub fn pack_directory_with_hooks(
    input_dir: &Path,
    output: &Path,
    options: &PackPackageOptions,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(PackProgress<'_>),
) -> io::Result<PackPackageReport> {
    check_cancel(cancel)?;
    let metadata = fs::symlink_metadata(input_dir)?;
    if !metadata.is_dir() || is_link(&metadata) {
        return Err(invalid("Input path must be a directory without a symbolic link or reparse point"));
    }
    let output_path = canonical_existing_path(output)?;
    let mut files = Vec::new();
    collect_directory_files(&input_dir.canonicalize()?, "", output_path.as_deref(), &mut files)?;
    if files.is_empty() {
        return Err(invalid("No files found in input directory"));
    }
    files.iter().try_fold(0i32, |total, (_, _, length)| {
        total.checked_add(*length as i32).ok_or_else(|| invalid("Package exceeds offset limit"))
    })?;
    files.sort_by(|left, right| left.0.cmp(&right.0));

    let magic = resolve_package_magic(output, options);
    let (entries, sources) = files.into_iter().map(|(path, source, length)| {
        (PackageEntry { path, kind: EntryType::Binary, offset: 0, length, bytes: None }, source)
    }).unzip::<_, _, Vec<_>, Vec<_>>();

    let mut package = Package {
        magic,
        entries,
        data_start: 0,
    };
    write_atomically(output, true, |writer| {
        write_package_header(writer, &mut package)?;
        for (index, (entry, source)) in package.entries.iter().zip(sources).enumerate() {
            check_cancel(cancel)?;
            on_progress(PackProgress { current: index, total: package.entries.len(), entry_path: &entry.path });
            if is_link(&fs::symlink_metadata(&source)?) {
                return Err(invalid(format!("Package source became a link: {}", entry.path)));
            }
            let length = u64::from(entry.length);
            let mut file = File::open(source)?;
            copy_exact(&mut file, writer, length, cancel)?;
            if file.read(&mut [0])? != 0 {
                return Err(invalid(format!("Package source changed size: {}", entry.path)));
            }
        }
        check_cancel(cancel)?;
        verify_written_package(writer, &package)
    })?;
    Ok(PackPackageReport {
        magic: package.magic,
        entries: package.entries.len(),
        payload_bytes: package.entries.iter().map(|entry| u64::from(entry.length)).sum(),
        output_bytes: fs::metadata(output)?.len(),
        verified: true,
    })
}

pub enum EntryReplacement {
    RawFile(PathBuf),
    EncodeTex { source: PathBuf, options: PackTexOptions },
}
pub struct RepackRequest {
    pub source_package: PathBuf,
    pub expected_version: String,
    pub output_path: PathBuf,
    pub staging_dir: Option<PathBuf>,
    pub replacements: Vec<(usize, EntryReplacement)>,
}
pub fn repack_with_replacements(request: &RepackRequest, cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(PackProgress<'_>)) -> io::Result<PackPackageReport> {
    let source = request.source_package.canonicalize()?;
    if canonical_existing_path(&request.output_path)?.as_ref() == Some(&source) {
        return Err(invalid("Choose a new output package"));
    }
    if is_link(&fs::symlink_metadata(&request.source_package)?) {
        return Err(invalid("Source package is a link"));
    }
    let mut input = BufReader::new(File::open(source)?);
    let original = crate::package::read_package(&mut input, false)?;
    crate::browser::verify(input.get_ref(), &original, &request.expected_version)?;
    let mut prepared = HashMap::new();
    let mut entries = original.entries.iter().map(|e| PackageEntry {
        path: e.path.clone(), kind: e.kind, offset: 0, length: e.length, bytes: None,
    }).collect::<Vec<_>>();
    for (index, replacement) in &request.replacements {
        check_cancel(cancel)?;
        let entry = entries.get_mut(*index).ok_or_else(|| invalid("Invalid replacement index"))?;
        if prepared.contains_key(index) { return Err(invalid("Duplicate replacement index")); }
        let path = match replacement { EntryReplacement::RawFile(p) => p, EntryReplacement::EncodeTex { source, .. } => source };
        let metadata = fs::symlink_metadata(path)?;
        if !metadata.is_file() || is_link(&metadata) { return Err(invalid("Replacement must be a regular file")); }
        let file = match replacement {
            EntryReplacement::RawFile(path) => File::open(path)?,
            EntryReplacement::EncodeTex { source, options } => {
                if entry.kind != EntryType::Tex { return Err(invalid("Target is not a TEX entry")); }
                let staging = request.staging_dir.as_deref().or_else(|| request.output_path.parent().filter(|p| p.is_dir()));
                let mut temporary = match staging {
                    Some(dir) => tempfile::tempfile_in(dir)?,
                    None => tempfile::tempfile()?,
                };
                let tex = image_file_to_tex(source, options)?;
                write_tex(&mut temporary, &tex)?;
                temporary.seek(SeekFrom::Start(0))?;
                temporary
            }
        };
        entry.length = i32::try_from(file.metadata()?.len()).map_err(|_| invalid("Replacement too large"))? as u32;
        prepared.insert(*index, file);
    }
    let mut package = Package { magic: original.magic.clone(), entries, data_start: 0 };
    write_atomically(&request.output_path, true, |writer| {
        write_package_header(writer, &mut package)?;
        for (index, entry) in package.entries.iter().enumerate() {
            check_cancel(cancel)?;
            on_progress(PackProgress { current: index, total: package.entries.len(), entry_path: &entry.path });
            if let Some(file) = prepared.get_mut(&index) {
                copy_exact(file, writer, entry.length.into(), cancel)?;
                if file.read(&mut [0])? != 0 { return Err(invalid("Replacement changed")); }
            } else {
                input.seek(SeekFrom::Start(original.data_start + u64::from(original.entries[index].offset)))?;
                copy_exact(&mut input, writer, entry.length.into(), cancel)?;
            }
        }
        crate::browser::verify(input.get_ref(), &original, &request.expected_version)?;
        check_cancel(cancel)?;
        verify_written_package(writer, &package)
    })?;
    Ok(PackPackageReport { magic: package.magic, entries: package.entries.len(),
        payload_bytes: package.entries.iter().map(|entry| u64::from(entry.length)).sum(),
        output_bytes: fs::metadata(&request.output_path)?.len(), verified: true })
}

fn verify_written_package(writer: &mut BufWriter<&mut File>, expected: &Package) -> io::Result<()> {
    writer.flush()?;
    let file = writer.get_mut();
    file.seek(SeekFrom::Start(0))?;
    let package = crate::package::read_package(&mut **file, false)?;
    let valid = package.magic == expected.magic && package.data_start == expected.data_start &&
        package.entries.len() == expected.entries.len() && package.entries.iter().zip(&expected.entries)
        .all(|(actual, expected)| actual.path == expected.path && actual.length == expected.length && actual.offset == expected.offset);
    let size = package.data_start + package.entries.iter().map(|entry| u64::from(entry.length)).sum::<u64>();
    if !valid || file.metadata()?.len() != size { return Err(invalid("Written package integrity verification failed")); }
    Ok(())
}

fn resolve_package_magic(output: &Path, options: &PackPackageOptions) -> String {
    if let Some(magic) = options.magic.as_deref().filter(|magic| !magic.is_empty()) {
        return magic.to_owned();
    }
    let is_mpkg = options.mpkg
        || output
            .extension()
            .and_then(|ext| ext.to_str())
            .is_some_and(|ext| ext.eq_ignore_ascii_case("mpkg"));
    if is_mpkg {
        MPKG_MAGIC.to_owned()
    } else {
        PKG_MAGIC.to_owned()
    }
}

fn collect_directory_files(
    dir: &Path,
    prefix: &str,
    output: Option<&Path>,
    out: &mut Vec<(String, PathBuf, u32)>,
) -> io::Result<()> {
    for entry in fs::read_dir(dir)? {
        let entry = entry?;
        let path = entry.path();
        let metadata = fs::symlink_metadata(&path)?;
        if output == Some(path.as_path()) || is_link(&metadata) {
            continue;
        }
        let name = entry
            .file_name()
            .into_string()
            .map_err(|_| invalid("Non-UTF-8 file name in input directory"))?;
        if !valid_file_name(&name) {
            return Err(invalid(format!("Unsafe package entry name: {name}")));
        }
        let relative = if prefix.is_empty() {
            name
        } else {
            format!("{prefix}/{name}")
        };
        if relative.len() > MAX_PACKAGE_ENTRY_PATH_BYTES {
            return Err(invalid(format!(
                "Package entry path exceeds {MAX_PACKAGE_ENTRY_PATH_BYTES} UTF-8 bytes: {relative}"
            )));
        }
        if metadata.is_dir() {
            collect_directory_files(&path, &relative, output, out)?;
        } else if metadata.is_file() {
            let length = i32::try_from(metadata.len()).map_err(|_| invalid("Package entry too large"))?;
            out.push((relative, path, length as u32));
        }
    }
    Ok(())
}

fn is_link(metadata: &fs::Metadata) -> bool {
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        const FILE_ATTRIBUTE_REPARSE_POINT: u32 = 0x0400;
        if metadata.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0 {
            return true;
        }
    }
    metadata.file_type().is_symlink()
}

fn canonical_existing_path(path: &Path) -> io::Result<Option<PathBuf>> {
    match path.canonicalize() {
        Ok(path) => Ok(Some(path)),
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(None),
        Err(error) => Err(error),
    }
}

fn write_atomically(
    output: &Path,
    overwrite: bool,
    write: impl FnOnce(&mut BufWriter<&mut File>) -> io::Result<()>,
) -> io::Result<()> {
    let parent = output.parent()
        .filter(|parent| !parent.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    fs::create_dir_all(parent)?;
    let mut temporary = tempfile::NamedTempFile::new_in(parent)?;
    {
        let mut writer = BufWriter::new(temporary.as_file_mut());
        write(&mut writer)?;
        writer.flush()?;
    }
    if overwrite { temporary.persist(output) } else { temporary.persist_noclobber(output) }.map_err(|error| error.error)?;
    Ok(())
}

fn next_power_of_two(dimension: u32) -> io::Result<u32> {
    if dimension == 0 {
        return Err(invalid("Image dimension must be greater than zero"));
    }
    dimension
        .checked_next_power_of_two()
        .filter(|&size| size <= i32::MAX as u32)
        .ok_or_else(|| invalid("Texture dimension exceeds TEX limit"))
}

fn pad_rgba(image: &RgbaImage, tex_width: u32, tex_height: u32) -> io::Result<Cow<'_, [u8]>> {
    let total = pixel_bytes(tex_width, tex_height, 4)?;
    let (width, height) = image.dimensions();
    if width == tex_width && height == tex_height {
        return Ok(Cow::Borrowed(image.as_raw()));
    }
    let mut canvas = vec![0u8; total];
    let src_stride = width as usize * 4;
    let dst_stride = tex_width as usize * 4;
    let src = image.as_raw();
    for row in 0..height as usize {
        let src_start = row * src_stride;
        let dst_start = row * dst_stride;
        canvas[dst_start..dst_start + src_stride]
            .copy_from_slice(&src[src_start..src_start + src_stride]);
    }
    Ok(Cow::Owned(canvas))
}

fn encode_raw_pixels(
    rgba: &[u8],
    tex_width: u32,
    tex_height: u32,
    format: TexFormat,
) -> io::Result<(MipmapFormat, Vec<u8>)> {
    match format {
        TexFormat::Rgba8888 => Ok((MipmapFormat::Rgba8888, rgba.to_vec())),
        TexFormat::Rgb888 => {
            let count = pixel_bytes(tex_width, tex_height, 3)?;
            let mut data = Vec::with_capacity(count);
            for px in rgba.chunks_exact(4) {
                data.push(px[0]);
                data.push(px[1]);
                data.push(px[2]);
            }
            Ok((MipmapFormat::Rgb888, data))
        }
        TexFormat::R8 => {
            let count = pixel_bytes(tex_width, tex_height, 1)?;
            let mut data = Vec::with_capacity(count);
            for px in rgba.chunks_exact(4) {
                let lum = (u32::from(px[0]) * 299 + u32::from(px[1]) * 587 + u32::from(px[2]) * 114)
                    / 1000;
                data.push(lum as u8);
            }
            Ok((MipmapFormat::R8, data))
        }
        TexFormat::Rg88 => {
            let count = pixel_bytes(tex_width, tex_height, 2)?;
            let mut data = Vec::with_capacity(count);
            for px in rgba.chunks_exact(4) {
                data.push(px[0]);
                data.push(px[1]);
            }
            Ok((MipmapFormat::Rg88, data))
        }
        other => Err(invalid(format!(
            "Unsupported TEX packing format {other:?}; supported: RGBA8888, RGB888, R8, RG88"
        ))),
    }
}

pub(crate) fn probe_mp4_dimensions(bytes: &[u8]) -> Option<(u32, u32)> {
    find_box_payloads(bytes, b"moov", |moov| {
        find_box_payloads(moov, b"trak", |trak| {
            find_box_payloads(trak, b"mdia", |mdia| {
                find_box_payloads(mdia, b"hdlr", |hdlr| {
                    (hdlr.get(8..12) == Some(b"vide")).then_some(())
                })
            })?;
            find_box_payloads(trak, b"tkhd", parse_tkhd_dimensions)
        })
    })
}

fn find_box_payloads<T>(
    mut data: &[u8],
    target: &[u8; 4],
    mut visit: impl FnMut(&[u8]) -> Option<T>,
) -> Option<T> {
    while data.len() >= 8 {
        let size32 = u32::from_be_bytes(data[0..4].try_into().ok()?);
        let kind: &[u8; 4] = data[4..8].try_into().ok()?;
        let (header_len, box_len) = match size32 {
            0 => (8usize, data.len()),
            1 => {
                if data.len() < 16 {
                    return None;
                }
                let size64 = u64::from_be_bytes(data[8..16].try_into().ok()?);
                let len = usize::try_from(size64).ok()?;
                if len < 16 {
                    return None;
                }
                (16usize, len)
            }
            size => {
                let len = size as usize;
                if len < 8 {
                    return None;
                }
                (8usize, len)
            }
        };
        if box_len > data.len() {
            return None;
        }
        if kind == target {
            if let Some(found) = visit(&data[header_len..box_len]) {
                return Some(found);
            }
        }
        data = &data[box_len..];
    }
    None
}

fn parse_tkhd_dimensions(payload: &[u8]) -> Option<(u32, u32)> {
    let version = *payload.first()?;
    let offset = match version {
        0 => 76,
        1 => 88,
        _ => return None,
    };
    if payload.len() < offset + 8 {
        return None;
    }
    let width = u32::from_be_bytes(payload[offset..offset + 4].try_into().ok()?) >> 16;
    let height = u32::from_be_bytes(payload[offset + 4..offset + 8].try_into().ok()?) >> 16;
    (width > 0 && height > 0).then_some((width, height))
}

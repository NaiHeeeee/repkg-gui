mod binary;
mod dxt;
mod ffi;
pub mod info;
pub mod package;
pub mod path_safety;
mod protocol;
pub mod tex_converter;
pub mod tex_reader;
pub mod tex_types;
pub mod tex_writer;

use binary::{invalid, read_bytes};
use package::{read_package, EntryType};
use path_safety::valid_file_name;
pub use protocol::{ExtractRequest, FilterMode};
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, Cursor, Read, Seek, SeekFrom, Write};
use std::path::{Component, Path, PathBuf};
use tex_converter::{convert_tex, converted_extension, tex_json};
use tex_reader::read_conversion_tex;
use tex_types::Tex;

const MEDIA_EXTENSIONS: &[&str] = &[
    "png", "jpg", "jpeg", "gif", "mp4", "webm", "bmp", "tif", "tiff", "webp", "avi", "mov", "mkv",
];

fn allows(filter: &FilterMode, extension: &str, raw_tex_media: bool) -> bool {
    let listed = |extensions: &[String]| {
        extensions
            .iter()
            .any(|item| item.eq_ignore_ascii_case(extension))
    };
    match filter {
        FilterMode::All => true,
        FilterMode::Media => {
            MEDIA_EXTENSIONS.contains(&extension) || (raw_tex_media && extension == "tex")
        }
        FilterMode::OnlyExts(extensions) => listed(extensions),
        FilterMode::IgnoreExts(extensions) => !listed(extensions),
    }
}

pub fn extract_file(request: &ExtractRequest) -> io::Result<()> {
    let mut input = BufReader::new(File::open(&request.input)?);
    fs::create_dir_all(&request.output)?;
    let root = request.output.canonicalize()?;
    match extension(&request.input).as_str() {
        "tex" => {
            let name = request
                .input
                .file_name()
                .ok_or_else(|| invalid("Missing TEX file name"))?;
            let path = safe_archive_path(&name.to_string_lossy())?;
            let tex = read_conversion_tex(&mut input)?;
            write_texture(request, &root, &path, &tex, true)
        }
        "pkg" => {
            let package = read_package(&mut input, false)?;
            let paths = package
                .entries
                .iter()
                .map(|entry| safe_archive_path(&entry.path))
                .collect::<io::Result<Vec<_>>>()?;
            for (entry, path) in package.entries.iter().zip(paths) {
                let ext = extension(&path);
                let convert = entry.kind == EntryType::Tex && !request.no_tex_convert;
                let raw = (!convert || request.keep_raw_tex)
                    && allows(&request.filter, &ext, request.no_tex_convert);
                if !convert && !raw {
                    continue;
                }
                input.seek(SeekFrom::Start(
                    package.data_start + u64::from(entry.offset),
                ))?;
                if raw {
                    let mut bytes = input.by_ref().take(u64::from(entry.length));
                    write_output(&root, &path, request.overwrite, |file| {
                        if io::copy(&mut bytes, file)? != u64::from(entry.length) {
                            return Err(io::ErrorKind::UnexpectedEof.into());
                        }
                        Ok(())
                    })?;
                }
                if convert {
                    input.seek(SeekFrom::Start(
                        package.data_start + u64::from(entry.offset),
                    ))?;
                    let bytes = read_bytes(&mut input, entry.length as usize)?;
                    match read_conversion_tex(&mut Cursor::new(bytes)) {
                        Ok(tex) => write_texture(request, &root, &path, &tex, false)?,
                        Err(_) => continue,
                    }
                }
            }
            Ok(())
        }
        extension => Err(invalid(format!("Unsupported input extension: {extension}"))),
    }
}

fn write_texture(
    request: &ExtractRequest,
    root: &Path,
    path: &Path,
    tex: &Tex,
    standalone: bool,
) -> io::Result<()> {
    let products = (|| {
        let converted = if standalone || allows(&request.filter, converted_extension(tex)?, false) {
            Some(convert_tex(tex)?)
        } else {
            None
        };
        let metadata = if request.write_tex_json
            && (standalone || allows(&request.filter, "tex-json", false))
        {
            Some(tex_json(tex)?)
        } else {
            None
        };
        Ok::<_, io::Error>((converted, metadata))
    })();
    let (converted, metadata) = match products {
        Ok(products) => products,
        Err(_) if !standalone => return Ok(()),
        Err(error) => return Err(error),
    };
    if let Some(converted) = converted {
        write_output(
            root,
            &path.with_extension(converted.extension),
            request.overwrite,
            |file| file.write_all(&converted.bytes),
        )?;
    }
    if let Some(metadata) = metadata {
        write_output(
            root,
            &path.with_extension("tex-json"),
            request.overwrite,
            |file| file.write_all(&metadata),
        )?;
    }
    Ok(())
}

fn extension(path: &Path) -> String {
    path.extension()
        .unwrap_or_default()
        .to_string_lossy()
        .to_ascii_lowercase()
}

fn safe_archive_path(path: &str) -> io::Result<PathBuf> {
    let mut safe = PathBuf::new();
    for part in path.split(['/', '\\']) {
        if !valid_file_name(part) {
            return Err(invalid(format!("Unsafe package entry path: {path}")));
        }
        safe.push(part);
    }
    Ok(safe)
}

fn write_output(
    root: &Path,
    path: &Path,
    overwrite: bool,
    write: impl FnOnce(&mut File) -> io::Result<()>,
) -> io::Result<()> {
    let mut directory = root.to_owned();
    for part in path.parent().into_iter().flat_map(Path::components) {
        let Component::Normal(name) = part else {
            return Err(invalid("Unsafe output directory"));
        };
        directory.push(name);
        match fs::create_dir(&directory) {
            Ok(()) => {}
            Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {}
            Err(error) => return Err(error),
        }
        if !fs::symlink_metadata(&directory)?.is_dir()
            || !directory.canonicalize()?.starts_with(root)
        {
            return Err(invalid("Output directory escapes extraction root"));
        }
    }
    let target = directory.join(
        path.file_name()
            .ok_or_else(|| invalid("Missing output name"))?,
    );
    match fs::symlink_metadata(&target) {
        Ok(metadata) if !metadata.is_file() => return Err(invalid("Invalid extraction target")),
        Ok(_) | Err(_) if !overwrite => {
            return match OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&target)
            {
                Ok(mut file) => write(&mut file),
                Err(error) if error.kind() == io::ErrorKind::AlreadyExists => Ok(()),
                Err(error) => Err(error),
            };
        }
        Ok(_) => {}
        Err(error) if error.kind() == io::ErrorKind::NotFound => {}
        Err(error) => return Err(error),
    }
    write(&mut File::create(target)?)
}

#[cfg(test)]
mod tests;

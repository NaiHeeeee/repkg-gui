pub mod analyze;
pub mod scene;
pub mod background;
pub mod browser;
mod binary;
mod dxt;
mod ffi;
pub mod info;
pub mod pack;
pub mod package;
pub mod path_safety;
mod protocol;
pub mod tex_converter;
pub mod tex_reader;
pub mod tex_types;
pub mod tex_writer;

use binary::{invalid, SectionReader};
use package::{read_package, EntryType};
use path_safety::valid_file_name;
pub use protocol::{ExtractRequest, FilterMode};
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, Read, Seek, SeekFrom, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use tex_converter::{convert_tex, converted_extension, tex_json};
use tex_reader::read_conversion_tex;
use tex_types::Tex;
#[cfg(test)]
use {binary::read_bytes, std::io::Cursor};

#[derive(Debug, Clone)]
pub struct ExtractProgress<'a> {
    pub current: usize,
    pub total: usize,
    pub entry_path: &'a str,
}

#[derive(Debug, Default, Clone)]
pub struct ExtractSummary {
    pub extracted_files: Vec<PathBuf>,
}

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
        FilterMode::All | FilterMode::Selected { .. } => true,
        FilterMode::Media => {
            MEDIA_EXTENSIONS.contains(&extension) || (raw_tex_media && extension == "tex")
        }
        FilterMode::OnlyExts(extensions) => listed(extensions),
        FilterMode::IgnoreExts(extensions) => !listed(extensions),
    }
}

fn check_cancelled(cancel: Option<&AtomicBool>) -> io::Result<()> {
    if cancel.is_some_and(|flag| flag.load(Ordering::Relaxed)) {
        return Err(io::Error::new(
            io::ErrorKind::Interrupted,
            "Extraction cancelled",
        ));
    }
    Ok(())
}

pub fn extract_file(request: &ExtractRequest) -> io::Result<()> {
    extract_file_with_hooks(request, None, &mut |_| {}).map(|_| ())
}

pub fn extract_file_with_hooks(
    request: &ExtractRequest,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(ExtractProgress<'_>),
) -> io::Result<ExtractSummary> {
    check_cancelled(cancel)?;
    extract_with_hooks(
        request,
        File::open(&request.input)?,
        cancel,
        on_progress,
        false,
    )
}

/// Extracts original entries before generated artifacts so originals can claim their names first.
pub fn extract_file_preserving_entries(
    request: &ExtractRequest,
    input: File,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(ExtractProgress<'_>),
) -> io::Result<ExtractSummary> {
    extract_with_hooks(request, input, cancel, on_progress, true)
}

fn extract_with_hooks(
    request: &ExtractRequest,
    input: File,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(ExtractProgress<'_>),
    originals_first: bool,
) -> io::Result<ExtractSummary> {
    check_cancelled(cancel)?;
    let mut input = BufReader::new(input);
    fs::create_dir_all(&request.output)?;
    let root = request.output.canonicalize()?;
    let mut summary = ExtractSummary::default();
    match extension(&request.input).as_str() {
        "tex" if matches!(request.filter, FilterMode::Selected { .. }) => return Err(invalid("Expected package")),
        "tex" => {
            let name = request
                .input
                .file_name()
                .ok_or_else(|| invalid("Missing TEX file name"))?;
            let name_str = name.to_string_lossy();
            let path = safe_archive_path(&name_str)?;
            on_progress(ExtractProgress {
                current: 1,
                total: 1,
                entry_path: &name_str,
            });
            check_cancelled(cancel)?;
            let tex = read_conversion_tex(&mut input)?;
            write_texture(
                request,
                &root,
                &path,
                &tex,
                true,
                &mut summary.extracted_files,
            )?;
            Ok(summary)
        }
        "pkg" | "mpkg" => {
            let mut package = read_package(&mut input, false)?;
            if let FilterMode::Selected { version, indices } = &request.filter {
                browser::verify(input.get_ref(), &package, version)?;
                let selected: std::collections::HashSet<_> = indices.iter().copied().collect();
                if selected.is_empty() || selected.len() != indices.len()
                    || selected.iter().any(|&i| i >= package.entries.len()) {
                    return Err(invalid("Invalid selection"));
                }
                package.entries = package.entries.into_iter().enumerate()
                    .filter_map(|(i, entry)| selected.contains(&i).then_some(entry)).collect();
            }
            let paths = package
                .entries
                .iter()
                .map(|entry| safe_archive_path(&entry.path))
                .collect::<io::Result<Vec<_>>>()?;
            let mut entries: Vec<_> = package.entries.iter().zip(paths).collect();
            if originals_first && !request.no_tex_convert {
                entries.sort_by_key(|(entry, _)| entry.kind == EntryType::Tex);
            }
            let total = entries.len();
            for (index, (entry, path)) in entries.iter().enumerate() {
                check_cancelled(cancel)?;
                on_progress(ExtractProgress {
                    current: index + 1,
                    total,
                    entry_path: &entry.path,
                });
                check_cancelled(cancel)?;
                let ext = extension(path);
                let convert = entry.kind == EntryType::Tex && !request.no_tex_convert;
                let raw = (!convert || request.keep_raw_tex)
                    && allows(&request.filter, &ext, request.no_tex_convert);
                if !convert && !raw {
                    continue;
                }
                let start = package.data_start + u64::from(entry.offset);
                if raw {
                    input.seek(SeekFrom::Start(start))?;
                    let mut bytes = input.by_ref().take(u64::from(entry.length));
                    if let Some(written) = write_output(&root, path, request, |file| {
                        let mut buffer = [0; 64 * 1024];
                        while bytes.limit() > 0 {
                            check_cancelled(cancel)?;
                            let count = bytes.read(&mut buffer)?;
                            if count == 0 {
                                return Err(io::ErrorKind::UnexpectedEof.into());
                            }
                            file.write_all(&buffer[..count])?;
                        }
                        check_cancelled(cancel)?;
                        Ok(())
                    })? {
                        summary.extracted_files.push(written);
                    }
                }
                if convert {
                    check_cancelled(cancel)?;
                    let mut section =
                        SectionReader::new(&mut input, start, u64::from(entry.length))?;
                    match read_conversion_tex(&mut section) {
                        Ok(tex) => write_texture(
                            request,
                            &root,
                            path,
                            &tex,
                            false,
                            &mut summary.extracted_files,
                        )?,
                        Err(e) if matches!(request.filter, FilterMode::Selected { .. }) => return Err(e),
                        Err(_) => continue,
                    }
                }
            }
            Ok(summary)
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
    extracted_files: &mut Vec<PathBuf>,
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
        Err(_) if !standalone && !matches!(request.filter, FilterMode::Selected { .. }) => return Ok(()),
        Err(error) => return Err(error),
    };
    if let Some(converted) = converted {
        if let Some(written) = write_output(
            root,
            &path.with_extension(converted.extension),
            request,
            |file| file.write_all(&converted.bytes),
        )? {
            extracted_files.push(written);
        }
    }
    if let Some(metadata) = metadata {
        if let Some(written) = write_output(
            root,
            &path.with_extension("tex-json"),
            request,
            |file| file.write_all(&metadata),
        )? {
            extracted_files.push(written);
        }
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
    request: &ExtractRequest,
    write: impl FnOnce(&mut File) -> io::Result<()>,
) -> io::Result<Option<PathBuf>> {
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
    let mut target = directory.join(
        path.file_name()
            .ok_or_else(|| invalid("Missing output name"))?,
    );
    // A selection may contain duplicate names or a converted texture and its original PNG.
    let selected = matches!(request.filter, FilterMode::Selected { .. });
    if selected && target.try_exists()? {
        let stem = path.file_stem().unwrap_or_default().to_string_lossy();
        let suffix = path.extension().map(|s| format!(".{}", s.to_string_lossy())).unwrap_or_default();
        for n in 1.. {
            target = directory.join(format!("{stem}_{n}{suffix}"));
            if !target.try_exists()? {
                break;
            }
        }
    }
    match fs::symlink_metadata(&target) {
        Ok(metadata) if !metadata.is_file() => return Err(invalid("Invalid extraction target")),
        Ok(_) | Err(_) if selected || !request.overwrite => {
            return match OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&target)
            {
                Ok(mut file) => {
                    write(&mut file)?;
                    Ok(Some(target))
                }
                Err(error) if error.kind() == io::ErrorKind::AlreadyExists => Ok(None),
                Err(error) => Err(error),
            };
        }
        Ok(_) => {}
        Err(error) if error.kind() == io::ErrorKind::NotFound => {}
        Err(error) => return Err(error),
    }
    write(&mut File::create(&target)?)?;
    Ok(Some(target))
}

#[cfg(test)]
mod tests;

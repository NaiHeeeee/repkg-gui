use super::binary::*;
use std::fs::{self, File};
use std::io::{self, BufReader, Read, Seek, SeekFrom, Write};
use std::path::Path;

pub const MAX_PACKAGE_ENTRY_PATH_BYTES: usize = 4096;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EntryType {
    Tex,
    Binary,
}

#[derive(Debug)]
pub struct Package {
    pub magic: String,
    pub entries: Vec<PackageEntry>,
    pub data_start: u64,
}

#[derive(Debug)]
pub struct PackageEntry {
    pub path: String,
    pub kind: EntryType,
    pub offset: u32,
    pub length: u32,
    pub bytes: Option<Vec<u8>>,
}

impl PackageEntry {
    pub fn new(path: String, bytes: Vec<u8>) -> Self {
        Self {
            kind: entry_type(&path),
            path,
            offset: 0,
            length: 0,
            bytes: Some(bytes),
        }
    }
}

fn entry_type(path: &str) -> EntryType {
    if path
        .rsplit_once('.')
        .is_some_and(|(_, ext)| ext.eq_ignore_ascii_case("tex"))
    {
        EntryType::Tex
    } else {
        EntryType::Binary
    }
}

pub fn read_package(
    reader: &mut (impl Read + Seek),
    read_entry_bytes: bool,
) -> io::Result<Package> {
    let start = reader.stream_position()?;
    let end = reader.seek(SeekFrom::End(0))?;
    reader.seek(SeekFrom::Start(start))?;
    let magic = read_string_i32_size(reader, 32)?;
    let remaining = end.saturating_sub(reader.stream_position()?);
    let count = read_count(
        reader,
        usize::try_from(remaining / 12).unwrap_or(usize::MAX),
    )?;
    let mut entries = Vec::new();
    for _ in 0..count {
        let path = read_string_i32_size(reader, MAX_PACKAGE_ENTRY_PATH_BYTES)?;
        entries.push(PackageEntry {
            kind: entry_type(&path),
            path,
            offset: read_count(reader, i32::MAX as usize)? as u32,
            length: read_count(reader, i32::MAX as usize)? as u32,
            bytes: None,
        });
    }
    let data_start = reader.stream_position()?;
    for entry in &mut entries {
        let entry_end = data_start
            .checked_add(u64::from(entry.offset) + u64::from(entry.length))
            .ok_or_else(|| invalid("Package entry offset overflows"))?;
        if entry_end > end {
            return Err(invalid(format!(
                "Package entry outside input: {}",
                entry.path
            )));
        }
        if read_entry_bytes {
            reader.seek(SeekFrom::Start(data_start + u64::from(entry.offset)))?;
            entry.bytes = Some(read_bytes(reader, entry.length as usize)?);
        }
    }
    Ok(Package {
        magic,
        entries,
        data_start,
    })
}

pub fn write_package(writer: &mut impl Write, package: &mut Package) -> io::Result<()> {
    for entry in &mut package.entries {
        let bytes = entry
            .bytes
            .as_ref()
            .ok_or_else(|| invalid("Missing package entry bytes"))?;
        entry.length = u32::try_from(bytes.len()).map_err(|_| invalid("Package entry too large"))?;
    }
    write_package_header(writer, package)?;
    for entry in &package.entries {
        writer.write_all(entry.bytes.as_deref().expect("entry was validated"))?;
    }
    Ok(())
}

pub(crate) fn write_package_header(writer: &mut impl Write, package: &mut Package) -> io::Result<()> {
    if package.magic.len() > 32 || package.entries.len() > i32::MAX as usize {
        return Err(invalid("Package header exceeds format limit"));
    }
    let mut offset = 0i32;
    let mut header_size = 8 + package.magic.len() as u64;
    for entry in &mut package.entries {
        if entry.path.len() > MAX_PACKAGE_ENTRY_PATH_BYTES {
            return Err(invalid("Package entry path exceeds format limit"));
        }
        let length = i32::try_from(entry.length).map_err(|_| invalid("Package entry too large"))?;
        entry.kind = entry_type(&entry.path);
        entry.offset = offset as u32;
        offset = offset
            .checked_add(length)
            .ok_or_else(|| invalid("Package exceeds offset limit"))?;
        header_size += 12 + entry.path.len() as u64;
    }
    write_string_i32_size(writer, &package.magic, 32)?;
    write_count(writer, package.entries.len(), i32::MAX as usize)?;
    for entry in &package.entries {
        write_string_i32_size(writer, &entry.path, MAX_PACKAGE_ENTRY_PATH_BYTES)?;
        write_u32_le(writer, entry.offset)?;
        write_u32_le(writer, entry.length)?;
    }
    package.data_start = header_size;
    Ok(())
}

pub fn read_package_entry_by_name(
    path: &Path,
    entry_name: &str,
    max_bytes: usize,
) -> io::Result<Option<Vec<u8>>> {
    let mut reader = BufReader::new(File::open(path)?);
    let package = read_package(&mut reader, false)?;
    let Some(entry) = package
        .entries
        .iter()
        .find(|entry| entry.path.eq_ignore_ascii_case(entry_name))
    else {
        return Ok(None);
    };
    let length = entry.length as usize;
    if length > max_bytes {
        return Err(invalid("Embedded package entry exceeds size limit"));
    }
    reader.seek(SeekFrom::Start(
        package.data_start + u64::from(entry.offset),
    ))?;
    Ok(Some(read_bytes(&mut reader, length)?))
}

pub fn extract_package_entry_to_file(
    package_path: &Path,
    entry_name: &str,
    out_path: &Path,
    max_bytes: usize,
) -> io::Result<bool> {
    let Some(bytes) = read_package_entry_by_name(package_path, entry_name, max_bytes)? else {
        return Ok(false);
    };
    let parent = out_path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    fs::create_dir_all(parent)?;
    let mut temp = tempfile::NamedTempFile::new_in(parent)?;
    temp.write_all(&bytes)?;
    temp.flush()?;
    temp.persist(out_path).map_err(|err| err.error)?;
    Ok(true)
}

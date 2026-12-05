use super::binary::*;
use std::io::{self, Read, Seek, SeekFrom, Write};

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
        let path = read_string_i32_size(reader, 255)?;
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
    let mut offset = 0i32;
    let mut header_size = 8 + package.magic.len() as u64;
    for entry in &mut package.entries {
        let bytes = entry
            .bytes
            .as_ref()
            .ok_or_else(|| invalid("Missing package entry bytes"))?;
        let length = i32::try_from(bytes.len()).map_err(|_| invalid("Package entry too large"))?;
        entry.kind = entry_type(&entry.path);
        entry.offset = offset as u32;
        entry.length = length as u32;
        offset = offset
            .checked_add(length)
            .ok_or_else(|| invalid("Package exceeds offset limit"))?;
        header_size += 12 + entry.path.len() as u64;
    }
    write_string_i32_size(writer, &package.magic, 32)?;
    write_count(writer, package.entries.len(), i32::MAX as usize)?;
    for entry in &package.entries {
        write_string_i32_size(writer, &entry.path, 255)?;
        write_u32_le(writer, entry.offset)?;
        write_u32_le(writer, entry.length)?;
    }
    for entry in &package.entries {
        writer.write_all(entry.bytes.as_deref().expect("entry was validated"))?;
    }
    package.data_start = header_size;
    Ok(())
}

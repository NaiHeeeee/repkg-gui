use std::io::{self, Read, Seek, SeekFrom, Write};

pub(crate) fn is_mp4(bytes: &[u8]) -> bool {
    const BRANDS: [&[u8; 4]; 12] = [
        b"isom", b"msnv", b"mp42", b"mp41", b"iso2", b"iso3", b"iso4", b"iso5", b"iso6",
        b"avc1", b"M4V ", b"dash",
    ];
    bytes.get(4..8) == Some(b"ftyp")
        && bytes.get(8..12).is_some_and(|brand| {
            BRANDS.iter().any(|known| brand.eq_ignore_ascii_case(*known))
        })
}

pub(crate) struct SectionReader<'a, R> {
    inner: &'a mut R,
    start: u64,
    len: u64,
    position: u64,
}

impl<'a, R: Seek> SectionReader<'a, R> {
    pub(crate) fn new(inner: &'a mut R, start: u64, len: u64) -> io::Result<Self> {
        inner.seek(SeekFrom::Start(start))?;
        Ok(Self { inner, start, len, position: 0 })
    }
}

impl<R: Read> Read for SectionReader<'_, R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let limit = (buf.len() as u64).min(self.len - self.position) as usize;
        if limit == 0 {
            return Ok(0);
        }
        let count = self.inner.read(&mut buf[..limit])?;
        self.position += count as u64;
        Ok(count)
    }
}

impl<R: Seek> Seek for SectionReader<'_, R> {
    fn seek(&mut self, from: SeekFrom) -> io::Result<u64> {
        let position = match from {
            SeekFrom::Start(position) => Some(position),
            SeekFrom::End(offset) => self.len.checked_add_signed(offset),
            SeekFrom::Current(offset) => self.position.checked_add_signed(offset),
        }
        .filter(|&position| position <= self.len)
        .ok_or_else(|| invalid("Seek outside package entry"))?;
        self.inner.seek(SeekFrom::Start(self.start + position))?;
        self.position = position;
        Ok(position)
    }

    fn stream_position(&mut self) -> io::Result<u64> {
        Ok(self.position)
    }
}

pub fn invalid(message: impl Into<String>) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, message.into())
}

pub fn read_i32_le(reader: &mut impl Read) -> io::Result<i32> {
    Ok(read_u32_le(reader)? as i32)
}

pub fn read_u32_le(reader: &mut impl Read) -> io::Result<u32> {
    let mut bytes = [0; 4];
    reader.read_exact(&mut bytes)?;
    Ok(u32::from_le_bytes(bytes))
}

pub fn read_f32_le(reader: &mut impl Read) -> io::Result<f32> {
    Ok(f32::from_bits(read_u32_le(reader)?))
}

pub fn read_count(reader: &mut impl Read, max: usize) -> io::Result<usize> {
    let count = read_i32_le(reader)?;
    usize::try_from(count)
        .ok()
        .filter(|&count| count <= max)
        .ok_or_else(|| invalid(format!("Invalid count {count}, maximum {max}")))
}

pub fn read_bytes(reader: &mut impl Read, length: usize) -> io::Result<Vec<u8>> {
    // Read incrementally so a truncated input cannot force a full allocation.
    let mut bytes = Vec::new();
    reader.take(length as u64).read_to_end(&mut bytes)?;
    if bytes.len() != length {
        return Err(io::ErrorKind::UnexpectedEof.into());
    }
    Ok(bytes)
}

pub fn read_n_string(reader: &mut impl Read, max: usize) -> io::Result<String> {
    let mut bytes = Vec::new();
    loop {
        let mut byte = [0];
        reader.read_exact(&mut byte)?;
        if byte[0] == 0 {
            return String::from_utf8(bytes).map_err(|error| invalid(error.to_string()));
        }
        if bytes.len() == max {
            return Err(invalid("Unterminated or oversized string"));
        }
        bytes.push(byte[0]);
    }
}

pub fn read_string_i32_size(reader: &mut impl Read, max: usize) -> io::Result<String> {
    let count = read_count(reader, max)?;
    String::from_utf8(read_bytes(reader, count)?).map_err(|error| invalid(error.to_string()))
}

pub fn write_i32_le(writer: &mut impl Write, value: i32) -> io::Result<()> {
    writer.write_all(&value.to_le_bytes())
}

pub fn write_u32_le(writer: &mut impl Write, value: u32) -> io::Result<()> {
    writer.write_all(&value.to_le_bytes())
}

pub fn write_f32_le(writer: &mut impl Write, value: f32) -> io::Result<()> {
    write_u32_le(writer, value.to_bits())
}

pub fn write_count(writer: &mut impl Write, length: usize, max: usize) -> io::Result<()> {
    let length = i32::try_from(length)
        .ok()
        .filter(|&length| length as usize <= max)
        .ok_or_else(|| invalid("Count exceeds format limit"))?;
    write_i32_le(writer, length)
}

pub fn write_n_string(writer: &mut impl Write, value: &str) -> io::Result<()> {
    if value.contains('\0') {
        return Err(invalid("Embedded NUL in string"));
    }
    writer.write_all(value.as_bytes())?;
    writer.write_all(&[0])
}

pub fn write_string_i32_size(writer: &mut impl Write, value: &str, max: usize) -> io::Result<()> {
    write_count(writer, value.len(), max)?;
    writer.write_all(value.as_bytes())
}

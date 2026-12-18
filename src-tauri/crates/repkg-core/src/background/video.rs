use std::io::{Read, Seek, SeekFrom};

pub(super) fn dimensions(input: &mut (impl Read + Seek), ext: &str) -> Option<(u32, u32)> {
    if matches!(ext, "mp4" | "mov") {
        let end = input.seek(SeekFrom::End(0)).ok()?;
        let mut offset = 0;
        for _ in 0..4096 {
            input.seek(SeekFrom::Start(offset)).ok()?;
            let mut header = [0; 8];
            input.read_exact(&mut header).ok()?;
            let mut length = u32::from_be_bytes(header[..4].try_into().ok()?) as u64;
            if length == 1 {
                let mut size = [0; 8];
                input.read_exact(&mut size).ok()?;
                length = u64::from_be_bytes(size);
            }
            if length < 8 || length > end.checked_sub(offset)? {
                return None;
            }
            if &header[4..] == b"moov" && length <= 16 * 1024 * 1024 {
                input.seek(SeekFrom::Start(offset)).ok()?;
                let mut bytes = vec![0; length as usize];
                input.read_exact(&mut bytes).ok()?;
                return crate::pack::probe_mp4_dimensions(&bytes);
            }
            offset += length;
        }
        return None;
    }
    let mut bytes = Vec::new();
    input.take(1024 * 1024).read_to_end(&mut bytes).ok()?;
    if ext == "avi" && bytes.starts_with(b"RIFF") && bytes.get(8..12)? == b"AVI " {
        let start = bytes.windows(4).position(|w| w == b"avih")? + 40;
        let size = bytes.get(start..start + 8)?;
        return Some((
            u32::from_le_bytes(size[..4].try_into().ok()?),
            u32::from_le_bytes(size[4..].try_into().ok()?),
        ));
    }
    if !bytes.starts_with(&[0x1a, 0x45, 0xdf, 0xa3]) {
        return None;
    }
    // WebM Video element contains PixelWidth and PixelHeight as unsigned EBML integers.
    for (index, _) in bytes.iter().enumerate().filter(|(_, b)| **b == 0xe0) {
        if let Some((size, rest)) = vint(&bytes[index + 1..]) {
            if let Some(video) = rest.get(..size) {
                if let (Some(w), Some(h)) = (field(video, 0xb0), field(video, 0xba)) {
                    return Some((w, h));
                }
            }
        }
    }
    None
}

fn vint(bytes: &[u8]) -> Option<(usize, &[u8])> {
    let n = bytes.first()?.leading_zeros() as usize + 1;
    if n > 4 {
        return None;
    }
    let value = bytes
        .get(..n)?
        .iter()
        .fold(0usize, |v, b| v * 256 + *b as usize);
    Some((value & ((1 << (7 * n)) - 1), &bytes[n..]))
}

fn field(mut bytes: &[u8], key: u8) -> Option<u32> {
    while !bytes.is_empty() {
        let id = bytes[0];
        let (size, payload) = vint(vint(bytes)?.1)?;
        if id == key && (1..=4).contains(&size) {
            return Some(
                payload
                    .get(..size)?
                    .iter()
                    .fold(0u32, |v, b| v * 256 + *b as u32),
            );
        }
        bytes = payload.get(size..)?;
    }
    None
}

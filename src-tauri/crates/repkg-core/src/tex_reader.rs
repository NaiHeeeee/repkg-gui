use super::binary::*;
use super::dxt;
use super::tex_types::*;
use std::io::{self, Read, Seek, SeekFrom};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DecompressMode {
    All,
    First,
    None,
}

#[derive(Clone, Copy)]
enum MipmapBytes {
    All,
    First,
    None,
}

pub fn read_tex(
    reader: &mut (impl Read + Seek),
    read_mipmap_bytes: bool,
    decompress: DecompressMode,
) -> io::Result<Tex> {
    let bytes = if read_mipmap_bytes {
        MipmapBytes::All
    } else {
        MipmapBytes::None
    };
    read_tex_with_mipmaps(reader, bytes, decompress)
}

pub(super) fn read_conversion_tex(reader: &mut (impl Read + Seek)) -> io::Result<Tex> {
    read_tex_with_mipmaps(reader, MipmapBytes::First, DecompressMode::First)
}

fn read_tex_with_mipmaps(
    reader: &mut (impl Read + Seek),
    mipmap_bytes: MipmapBytes,
    decompress: DecompressMode,
) -> io::Result<Tex> {
    let start = reader.stream_position()?;
    let end = reader.seek(SeekFrom::End(0))?;
    reader.seek(SeekFrom::Start(start))?;
    if read_n_string(reader, 16)? != "TEXV0005" || read_n_string(reader, 16)? != "TEXI0001" {
        return Err(invalid("Unknown TEX header"));
    }
    let header = TexHeader {
        format: read_i32_le(reader)?.try_into()?,
        flags: TexFlags(read_u32_le(reader)?),
        texture_width: read_dimension(reader)?,
        texture_height: read_dimension(reader)?,
        image_width: read_dimension(reader)?,
        image_height: read_dimension(reader)?,
        unknown: read_u32_le(reader)?,
    };
    use TexImageContainerVersion::*;
    let version = match read_n_string(reader, 16)?.as_str() {
        "TEXB0001" => V1,
        "TEXB0002" => V2,
        "TEXB0003" => V3,
        "TEXB0004" => V4,
        _ => return Err(invalid("Unknown TEX image container")),
    };
    let image_count = read_count(reader, MAXIMUM_IMAGE_COUNT)?;
    let mut image_format = match version {
        V1 | V2 => FreeImageFormat::Unknown,
        V3 | V4 => read_i32_le(reader)?.try_into()?,
    };
    if version == V4 && read_i32_le(reader)? == 1 && image_format == FreeImageFormat::Unknown {
        image_format = FreeImageFormat::Mp4;
    }
    let mipmap_version = if version == V4 && image_format != FreeImageFormat::Mp4 {
        V3
    } else {
        version
    };
    let format = MipmapFormat::from_tex(header.format, image_format);
    let is_video = format == MipmapFormat::Mp4 || header.flags.contains(TexFlags::IS_VIDEO_TEXTURE);
    let mut images = Vec::with_capacity(image_count);
    for _ in 0..image_count {
        let mipmap_count = read_count(reader, MAXIMUM_MIPMAP_COUNT)?;
        let mut mipmaps = Vec::with_capacity(mipmap_count);
        for index in 0..mipmap_count {
            let read_mipmap_bytes = match mipmap_bytes {
                MipmapBytes::All => true,
                MipmapBytes::First => index == 0,
                MipmapBytes::None => false,
            };
            let mut mipmap = read_mipmap(reader, mipmap_version, format, is_video, end, read_mipmap_bytes)?;
            if read_mipmap_bytes
                && (decompress == DecompressMode::All
                    || (decompress == DecompressMode::First && index == 0))
            {
                decompress_mipmap(&mut mipmap)?;
            }
            mipmaps.push(mipmap);
        }
        images.push(TexImage { mipmaps });
    }
    let animation = if header.flags.contains(TexFlags::IS_GIF) {
        Some(read_frames(reader, image_count)?)
    } else {
        None
    };
    Ok(Tex {
        header,
        version,
        image_format,
        images,
        animation,
    })
}

fn read_dimension(reader: &mut impl Read) -> io::Result<u32> {
    Ok(read_count(reader, i32::MAX as usize)? as u32)
}

fn read_mipmap(
    reader: &mut (impl Read + Seek),
    version: TexImageContainerVersion,
    format: MipmapFormat,
    is_video: bool,
    end: u64,
    read_mipmap_bytes: bool,
) -> io::Result<TexMipmap> {
    let condition_json = if version == TexImageContainerVersion::V4 {
        if read_i32_le(reader)? != 1 || read_i32_le(reader)? != 2 {
            return Err(invalid("Invalid TEX V4 mipmap prefix"));
        }
        let condition = read_n_string(reader, MAXIMUM_CONDITION_JSON_LENGTH)?;
        if read_i32_le(reader)? != 1 {
            return Err(invalid("Invalid TEX V4 mipmap condition marker"));
        }
        Some(condition)
    } else {
        None
    };
    let width = read_dimension(reader)?;
    let height = read_dimension(reader)?;
    let lz4 = version != TexImageContainerVersion::V1 && read_i32_le(reader)? == 1;
    let max_length = if is_video && !lz4 {
        MAXIMUM_MIPMAP_STORED_LENGTH
    } else {
        MAXIMUM_MIPMAP_BYTE_COUNT
    };
    let decompressed_length = if version == TexImageContainerVersion::V1 {
        0
    } else {
        read_count(reader, max_length)?
    };
    let stored_length = read_count(reader, max_length)?;
    let start = reader.stream_position()?;
    let data_end = start
        .checked_add(stored_length as u64)
        .filter(|&offset| offset <= end)
        .ok_or_else(|| invalid("TEX mipmap extends beyond input"))?;
    let bytes = if read_mipmap_bytes {
        Some(read_bytes(reader, stored_length)?)
    } else {
        reader.seek(SeekFrom::Start(data_end))?;
        None
    };
    Ok(TexMipmap {
        width,
        height,
        format,
        lz4,
        decompressed_length,
        stored_length,
        condition_json,
        bytes,
    })
}

fn read_frames(reader: &mut impl Read, image_count: usize) -> io::Result<TexFrameInfoContainer> {
    let version = match read_n_string(reader, 16)?.as_str() {
        "TEXS0001" => FrameVersion::V1,
        "TEXS0002" => FrameVersion::V2,
        "TEXS0003" => FrameVersion::V3,
        _ => return Err(invalid("Unknown TEX frame container")),
    };
    let count = read_count(reader, MAXIMUM_FRAME_COUNT)?;
    let (mut width, mut height) = if version == FrameVersion::V3 {
        (read_dimension(reader)?, read_dimension(reader)?)
    } else {
        (0, 0)
    };
    let mut frames = Vec::new();
    for _ in 0..count {
        let image_id = read_count(reader, image_count.saturating_sub(1))?;
        let time = read_f32_le(reader)?;
        let mut coordinate = || {
            if version == FrameVersion::V1 {
                Ok(read_i32_le(reader)? as f32)
            } else {
                read_f32_le(reader)
            }
        };
        frames.push(TexFrameInfo {
            image_id,
            time,
            x: coordinate()?,
            y: coordinate()?,
            width: coordinate()?,
            width_y: coordinate()?,
            height_x: coordinate()?,
            height: coordinate()?,
        });
    }
    if width == 0 || height == 0 {
        let first = frames
            .first()
            .ok_or_else(|| invalid("Missing first animation frame"))?;
        width = first.width as u32;
        height = first.height as u32;
    }
    Ok(TexFrameInfoContainer {
        version,
        width,
        height,
        frames,
    })
}

pub fn decompress_mipmap(mipmap: &mut TexMipmap) -> io::Result<()> {
    let bytes = mipmap
        .bytes
        .as_ref()
        .ok_or_else(|| invalid("Mipmap bytes were not loaded"))?;
    let expanded = if mipmap.lz4 {
        if mipmap.decompressed_length > MAXIMUM_MIPMAP_BYTE_COUNT {
            return Err(invalid("LZ4 output exceeds TEX limit"));
        }
        let expanded = lz4_flex::block::decompress(bytes, mipmap.decompressed_length)
            .map_err(|error| invalid(error.to_string()))?;
        if expanded.len() != mipmap.decompressed_length {
            return Err(invalid("LZ4 mipmap length mismatch"));
        }
        Some(expanded)
    } else {
        None
    };
    if let MipmapFormat::Dxt(format) = mipmap.format {
        mipmap.bytes = Some(dxt::decode(
            expanded.as_deref().unwrap_or(bytes),
            mipmap.width,
            mipmap.height,
            format,
        )?);
        mipmap.format = MipmapFormat::Rgba8888;
    } else if let MipmapFormat::Etc2(format) = mipmap.format {
        mipmap.bytes = Some(decode_etc2(
            expanded.as_deref().unwrap_or(bytes),
            mipmap.width,
            mipmap.height,
            format,
        )?);
        mipmap.format = MipmapFormat::Rgba8888;
    } else if let Some(expanded) = expanded {
        mipmap.bytes = Some(expanded);
    }
    mipmap.lz4 = false;
    Ok(())
}

fn decode_etc2(
    bytes: &[u8],
    width: u32,
    height: u32,
    format: Etc2Format,
) -> io::Result<Vec<u8>> {
    let output_len = pixel_bytes(width, height, 4)?;
    let blocks_wide = width.div_ceil(4) as usize;
    let blocks_high = height.div_ceil(4) as usize;
    let block_size = match format {
        Etc2Format::Rgb8 => 8,
        Etc2Format::Rgba8 => 16,
    };
    let expected = blocks_wide
        .checked_mul(blocks_high)
        .and_then(|blocks| blocks.checked_mul(block_size))
        .ok_or_else(|| invalid("Invalid ETC2 dimensions"))?;
    if bytes.len() != expected {
        return Err(invalid("Invalid ETC2 byte count"));
    }
    let mut bgra = vec![0u32; width as usize * height as usize];
    let result = match format {
        Etc2Format::Rgb8 => {
            texture2ddecoder::decode_etc2_rgb(bytes, width as usize, height as usize, &mut bgra)
        }
        Etc2Format::Rgba8 => {
            texture2ddecoder::decode_etc2_rgba8(bytes, width as usize, height as usize, &mut bgra)
        }
    };
    result.map_err(|error| invalid(format!("Failed to decode ETC2 texture: {error}")))?;
    let mut rgba = Vec::with_capacity(output_len);
    for pixel in bgra {
        let [b, g, r, a] = pixel.to_le_bytes();
        rgba.extend_from_slice(&[r, g, b, a]);
    }
    Ok(rgba)
}

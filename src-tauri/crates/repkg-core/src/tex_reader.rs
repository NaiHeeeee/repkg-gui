use super::binary::*;
use super::dxt;
use super::tex_types::*;
use std::io::{self, Read, Seek, SeekFrom};

const MAX_PREVIEW_MIPMAP_BYTES: u64 = 64 * 1024 * 1024;
const MAX_PREVIEW_TOTAL_BYTES: u64 = 96 * 1024 * 1024;
pub(super) const MAX_PREVIEW_PIXELS: u64 = 16 * 1024 * 1024;
const MAX_PREVIEW_TOTAL_PIXELS: u64 = 24 * 1024 * 1024;
pub(super) const MAX_STATIC_PREVIEW_PIXELS: u64 = 36 * 1024 * 1024;
const MAX_STATIC_PREVIEW_MIPMAP_BYTES: u64 = MAX_STATIC_PREVIEW_PIXELS * 4;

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
    read_tex_with_mipmaps(reader, bytes, decompress, None)
}

pub(crate) fn background_header(reader: &mut (impl Read + Seek)) -> io::Result<(Tex, u64)> {
    let (tex, offsets) = read_tex_headers(reader)?;
    Ok((tex, offsets[0][0]))
}

pub(crate) fn read_tex_headers(reader: &mut (impl Read + Seek)) -> io::Result<(Tex, Vec<Vec<u64>>)> {
    let mut offsets = Vec::new();
    let tex = read_tex_with_mipmaps(
        reader,
        MipmapBytes::None,
        DecompressMode::None,
        Some(&mut offsets),
    )?;
    if offsets.first().and_then(|m| m.first()).is_none() {
        return Err(invalid("Missing texture"));
    }
    Ok((tex, offsets))
}

pub(crate) fn load_preview_tex_from_headers(
    reader: &mut (impl Read + Seek),
    mut tex: Tex,
    offsets: Vec<Vec<u64>>,
    max_edge: u32,
    max_gif_frames: usize,
    max_video_bytes: usize,
) -> io::Result<(Tex, usize)> {
    let is_video = tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
        || tex.image_format == FreeImageFormat::Mp4;
    let mut selected = vec![false; tex.images.len()];
    if let Some(first) = selected.first_mut() {
        *first = true;
    }
    let mut mipmap_index = 0;
    if !is_video {
        if let Some(animation) = tex.animation.as_ref().filter(|anim| !anim.frames.is_empty()) {
            let frames = if can_animate_preview(animation, max_edge, max_gif_frames) {
                &animation.frames[..]
            } else {
                &animation.frames[..1]
            };
            selected.fill(false);
            for frame in frames {
                *selected
                    .get_mut(frame.image_id)
                    .ok_or_else(|| invalid("Invalid GIF frame image ID"))? = true;
            }
        } else if tex.image_format == FreeImageFormat::Unknown {
            mipmap_index = tex
                .images
                .first()
                .and_then(|image| {
                    let nonempty = image.mipmaps.iter().enumerate().filter(|(_, mip)| {
                        mip.width > 0 && mip.height > 0
                    });
                    let edge = |mip: &TexMipmap| mip.width.max(mip.height);
                    nonempty
                        .clone()
                        .filter(|(_, mip)| edge(mip) >= max_edge)
                        .min_by_key(|(_, mip)| edge(mip))
                        .or_else(|| nonempty.max_by_key(|(_, mip)| edge(mip)))
                        .map(|(index, _)| index)
                })
                .unwrap_or(0);
        }
    }
    validate_preview_mipmaps(&tex, &selected, mipmap_index, is_video.then_some(max_video_bytes))?;
    for ((image, offsets), load) in tex.images.iter_mut().zip(offsets).zip(selected) {
        if load {
            let mipmap = &mut image.mipmaps[mipmap_index];
            reader.seek(SeekFrom::Start(offsets[mipmap_index]))?;
            mipmap.bytes = Some(read_bytes(reader, mipmap.stored_length)?);
            decompress_mipmap(mipmap)?;
        }
    }
    Ok((tex, mipmap_index))
}

/// Fast path for static DXT background textures whose mip0 matches texture dimensions:
/// decodes only the active `image_width x image_height` crop without allocating or decoding
/// padded power-of-two blocks outside the visible image.
pub(crate) fn load_cropped_dxt_background(
    reader: &mut (impl Read + Seek),
    tex: &Tex,
    offsets: &[Vec<u64>],
) -> io::Result<Option<Vec<u8>>> {
    if tex.animation.is_some()
        || tex.images.len() != 1
        || tex.image_format != FreeImageFormat::Unknown
        || tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
        || tex.header.flags.contains(TexFlags::IS_GIF)
    {
        return Ok(None);
    }
    let Some(mip) = tex.images[0].mipmaps.first() else {
        return Ok(None);
    };
    let MipmapFormat::Dxt(dxt_format) = mip.format else {
        return Ok(None);
    };
    let (w, h) = (tex.header.image_width, tex.header.image_height);
    if w == 0
        || h == 0
        || mip.width != tex.header.texture_width
        || mip.height != tex.header.texture_height
        || w > mip.width
        || h > mip.height
    {
        return Ok(None);
    }
    validate_preview_mipmaps(tex, &[true], 0, None)?;
    reader.seek(SeekFrom::Start(offsets[0][0]))?;
    let stored = read_bytes(reader, mip.stored_length)?;
    let raw = if mip.lz4 {
        if mip.decompressed_length > MAXIMUM_MIPMAP_BYTE_COUNT {
            return Err(invalid("LZ4 output exceeds TEX limit"));
        }
        let expanded = lz4_flex::block::decompress(&stored, mip.decompressed_length)
            .map_err(|error| invalid(error.to_string()))?;
        if expanded.len() != mip.decompressed_length {
            return Err(invalid("LZ4 mipmap length mismatch"));
        }
        expanded
    } else {
        stored
    };
    dxt::decode_region(&raw, mip.width, mip.height, w, h, dxt_format).map(Some)
}

pub(super) fn read_conversion_tex(reader: &mut (impl Read + Seek)) -> io::Result<Tex> {
    read_tex_with_mipmaps(reader, MipmapBytes::First, DecompressMode::First, None)
}

/// Reads and decompresses only the mipmap needed for a thumbnail capped around `max_edge`,
/// avoiding full 4K/8K decompression when smaller mipmaps are already stored in the TEX file.
/// For large GIF atlases (exceeding `max_gif_frames` or `max_edge`), loads only frame 0's image.
/// Rejects video payloads exceeding `max_video_bytes` before allocating.
pub fn read_preview_tex(
    reader: &mut (impl Read + Seek),
    max_edge: u32,
    max_gif_frames: usize,
    max_video_bytes: usize,
) -> io::Result<(Tex, usize)> {
    let mut offsets = Vec::new();
    let tex = read_tex_with_mipmaps(
        reader,
        MipmapBytes::None,
        DecompressMode::None,
        Some(&mut offsets),
    )?;
    load_preview_tex_from_headers(reader, tex, offsets, max_edge, max_gif_frames, max_video_bytes)
}

pub(super) fn can_animate_preview(
    animation: &TexFrameInfoContainer,
    max_edge: u32,
    max_frames: usize,
) -> bool {
    animation.frames.len() <= max_frames
        && animation.width.max(animation.height) <= max_edge
        && (u64::from(animation.width) * u64::from(animation.height))
            .saturating_mul(animation.frames.len() as u64)
            <= MAX_PREVIEW_TOTAL_PIXELS
}

fn validate_preview_mipmaps(
    tex: &Tex,
    selected: &[bool],
    mipmap: usize,
    max_video_bytes: Option<usize>,
) -> io::Result<()> {
    let mut total_stored = 0;
    let mut total_decoded = 0;
    let mut total_pixels = 0;
    let is_static = max_video_bytes.is_none()
        && !tex.header.flags.contains(TexFlags::IS_GIF)
        && tex.image_format != FreeImageFormat::Gif;
    let (item_pixels, item_bytes, total_pixels_limit, total_bytes_limit) = if is_static {
        // Static previews load exactly one mipmap.
        (
            MAX_STATIC_PREVIEW_PIXELS,
            MAX_STATIC_PREVIEW_MIPMAP_BYTES,
            MAX_STATIC_PREVIEW_PIXELS,
            MAX_STATIC_PREVIEW_MIPMAP_BYTES,
        )
    } else {
        (
            MAX_PREVIEW_PIXELS,
            max_video_bytes.map_or(MAX_PREVIEW_MIPMAP_BYTES, |limit| {
                (limit as u64).min(MAX_PREVIEW_MIPMAP_BYTES)
            }),
            MAX_PREVIEW_TOTAL_PIXELS,
            MAX_PREVIEW_TOTAL_BYTES,
        )
    };
    for (image, &load) in tex.images.iter().zip(selected) {
        if !load {
            continue;
        }
        let mip = image
            .mipmaps
            .get(mipmap)
            .ok_or_else(|| invalid("Missing preview mipmap"))?;
        let stored = mip.stored_length as u64;
        let mut decoded = if mip.lz4 { mip.decompressed_length as u64 } else { stored };
        let block_compressed = matches!(mip.format, MipmapFormat::Dxt(_) | MipmapFormat::Etc2(_));
        let pixels = if max_video_bytes.is_some() && !block_compressed {
            0
        } else {
            u64::from(mip.width) * u64::from(mip.height)
        };
        if pixels > item_pixels {
            return Err(invalid("TEX mipmap exceeds preview budget"));
        }
        if block_compressed {
            decoded = decoded.max(pixels * 4);
        }
        if stored > item_bytes || decoded > item_bytes {
            return Err(invalid("TEX mipmap exceeds preview budget"));
        }
        total_stored += stored;
        total_decoded += decoded;
        total_pixels += pixels;
        if total_stored > total_bytes_limit
            || total_decoded > total_bytes_limit
            || total_pixels > total_pixels_limit
        {
            return Err(invalid("TEX mipmaps exceed cumulative preview budget"));
        }
    }
    Ok(())
}

fn read_tex_with_mipmaps(
    reader: &mut (impl Read + Seek),
    mipmap_bytes: MipmapBytes,
    decompress: DecompressMode,
    mut preview_offsets: Option<&mut Vec<Vec<u64>>>,
) -> io::Result<Tex> {
    let start = reader.stream_position()?;
    let end = reader.seek(SeekFrom::End(0))?;
    reader.seek(SeekFrom::Start(start))?;
    let (header, version, image_count, image_format) = read_tex_prefix(reader)?;
    let mipmap_version = if version == TexImageContainerVersion::V4 && image_format != FreeImageFormat::Mp4 {
        TexImageContainerVersion::V3
    } else {
        version
    };
    let format = MipmapFormat::from_tex(header.format, image_format);
    let is_video = format == MipmapFormat::Mp4 || header.flags.contains(TexFlags::IS_VIDEO_TEXTURE);
    let mut images = Vec::with_capacity(image_count);
    let retain_conditions = preview_offsets.is_none();
    for _ in 0..image_count {
        let mipmap_count = read_count(reader, MAXIMUM_MIPMAP_COUNT)?;
        let mut mipmaps = Vec::with_capacity(mipmap_count);
        let mut image_offsets = preview_offsets.as_mut().map(|offsets| {
            offsets.push(Vec::with_capacity(mipmap_count));
            offsets.last_mut().unwrap()
        });
        for index in 0..mipmap_count {
            let read_mipmap_bytes = match mipmap_bytes {
                MipmapBytes::All => true,
                MipmapBytes::First => index == 0,
                MipmapBytes::None => false,
            };
            let (mut mipmap, offset) = read_mipmap(
                reader,
                mipmap_version,
                format,
                is_video,
                end,
                read_mipmap_bytes,
                retain_conditions,
            )?;
            if let Some(offsets) = image_offsets.as_mut() {
                offsets.push(offset);
            }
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

/// Classifies raw channel maps without reading any mipmap headers or payload.
pub(super) fn is_auxiliary_preview_texture(reader: &mut impl Read) -> io::Result<bool> {
    let (header, _, _, image_format) = read_tex_prefix(reader)?;
    Ok(matches!(header.format, TexFormat::R8 | TexFormat::Rg88)
        && image_format == FreeImageFormat::Unknown
        && !header.flags.contains(TexFlags::IS_VIDEO_TEXTURE))
}

fn read_tex_prefix(
    reader: &mut impl Read,
) -> io::Result<(TexHeader, TexImageContainerVersion, usize, FreeImageFormat)> {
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
    Ok((header, version, image_count, image_format))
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
    retain_conditions: bool,
) -> io::Result<(TexMipmap, u64)> {
    let condition_json = if version == TexImageContainerVersion::V4 {
        if read_i32_le(reader)? != 1 || read_i32_le(reader)? != 2 {
            return Err(invalid("Invalid TEX V4 mipmap prefix"));
        }
        let condition = read_n_string(reader, MAXIMUM_CONDITION_JSON_LENGTH)?;
        if read_i32_le(reader)? != 1 {
            return Err(invalid("Invalid TEX V4 mipmap condition marker"));
        }
        retain_conditions.then_some(condition)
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
    Ok((
        TexMipmap {
            width,
            height,
            format,
            lz4,
            decompressed_length,
            stored_length,
            condition_json,
            bytes,
        },
        start,
    ))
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

#[cfg(test)]
mod preview_budget_tests {
    use super::*;

    #[test]
    fn rejects_single_and_cumulative_stored_mipmap_bytes() {
        let mipmap = |stored_length| TexImage {
            mipmaps: vec![TexMipmap {
                width: 1,
                height: 1,
                format: MipmapFormat::Rgba8888,
                lz4: true,
                decompressed_length: 4,
                stored_length,
                condition_json: None,
                bytes: None,
            }],
        };
        let mut tex = Tex {
            header: TexHeader {
                format: TexFormat::Rgba8888,
                flags: TexFlags::IS_GIF,
                texture_width: 1,
                texture_height: 1,
                image_width: 1,
                image_height: 1,
                unknown: 0,
            },
            version: TexImageContainerVersion::V3,
            image_format: FreeImageFormat::Unknown,
            images: vec![mipmap(48 * 1024 * 1024), mipmap(48 * 1024 * 1024 + 1)],
            animation: None,
        };
        assert!(validate_preview_mipmaps(&tex, &[true, false], 0, None).is_ok());
        assert_eq!(
            validate_preview_mipmaps(&tex, &[true, true], 0, None).unwrap_err().to_string(),
            "TEX mipmaps exceed cumulative preview budget"
        );
        tex.images[0].mipmaps[0].stored_length = MAX_PREVIEW_MIPMAP_BYTES as usize + 1;
        assert_eq!(
            validate_preview_mipmaps(&tex, &[true, false], 0, None).unwrap_err().to_string(),
            "TEX mipmap exceeds preview budget"
        );
    }

    #[test]
    fn static_preview_allows_8k_while_animated_preview_keeps_smaller_budget() {
        let mut tex = Tex {
            header: TexHeader {
                format: TexFormat::Rgba8888,
                flags: TexFlags::NONE,
                texture_width: 8192,
                texture_height: 4320,
                image_width: 8192,
                image_height: 4320,
                unknown: 0,
            },
            version: TexImageContainerVersion::V1,
            image_format: FreeImageFormat::Unknown,
            images: vec![TexImage { mipmaps: vec![TexMipmap {
                width: 8192,
                height: 4320,
                format: MipmapFormat::Rgba8888,
                lz4: false,
                decompressed_length: 0,
                stored_length: 8192 * 4320 * 4,
                condition_json: None,
                bytes: None,
            }] }],
            animation: None,
        };
        assert!(validate_preview_mipmaps(&tex, &[true], 0, None).is_ok());
        let mipmap = &mut tex.images[0].mipmaps[0];
        mipmap.stored_length = MAX_STATIC_PREVIEW_MIPMAP_BYTES as usize + 1;
        assert!(validate_preview_mipmaps(&tex, &[true], 0, None).is_err());
        tex.images[0].mipmaps[0].stored_length = 8192 * 4320 * 4;
        tex.header.flags = TexFlags::IS_GIF;
        assert!(validate_preview_mipmaps(&tex, &[true], 0, None).is_err());
        assert!(validate_preview_mipmaps(&tex, &[true], 0, Some(64 * 1024 * 1024)).is_err());
    }
}

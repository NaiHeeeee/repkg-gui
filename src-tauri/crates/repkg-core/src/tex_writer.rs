use super::binary::*;
use super::tex_types::*;
use std::io::{self, Write};

pub fn write_tex(writer: &mut impl Write, tex: &Tex) -> io::Result<()> {
    use TexImageContainerVersion::*;
    if tex.version == V4 {
        return Err(invalid("Writing TEXB0004 is not supported"));
    }
    if matches!(tex.version, V1 | V2) && tex.image_format != FreeImageFormat::Unknown {
        return Err(invalid("Embedded image format requires TEXB0003"));
    }
    if tex.header.flags.contains(TexFlags::IS_GIF) != tex.animation.is_some() {
        return Err(invalid("TEX animation flag and frame container disagree"));
    }
    write_n_string(writer, "TEXV0005")?;
    write_n_string(writer, "TEXI0001")?;
    write_i32_le(writer, tex.header.format as i32)?;
    write_u32_le(writer, tex.header.flags.0)?;
    for dimension in [
        tex.header.texture_width,
        tex.header.texture_height,
        tex.header.image_width,
        tex.header.image_height,
    ] {
        write_count(writer, dimension as usize, i32::MAX as usize)?;
    }
    write_u32_le(writer, tex.header.unknown)?;
    write_n_string(writer, tex.version.magic())?;
    write_count(writer, tex.images.len(), MAXIMUM_IMAGE_COUNT)?;
    if tex.version == V3 {
        write_i32_le(writer, tex.image_format as i32)?;
    }
    let format = MipmapFormat::from_tex(tex.header.format, tex.image_format);
    for image in &tex.images {
        write_count(writer, image.mipmaps.len(), MAXIMUM_MIPMAP_COUNT)?;
        for mipmap in &image.mipmaps {
            write_mipmap(writer, mipmap, tex.version, format)?;
        }
    }
    if let Some(animation) = &tex.animation {
        write_frames(writer, animation, tex.images.len())?;
    }
    Ok(())
}

fn write_mipmap(
    writer: &mut impl Write,
    mipmap: &TexMipmap,
    version: TexImageContainerVersion,
    format: MipmapFormat,
) -> io::Result<()> {
    if mipmap.format != format {
        return Err(invalid("Mipmap encoding disagrees with TEX header"));
    }
    let bytes = mipmap
        .bytes
        .as_deref()
        .ok_or_else(|| invalid("Missing mipmap bytes"))?;
    if version == TexImageContainerVersion::V1 && mipmap.lz4 {
        return Err(invalid("LZ4 compression requires TEXB0002 or TEXB0003"));
    }
    write_count(writer, mipmap.width as usize, i32::MAX as usize)?;
    write_count(writer, mipmap.height as usize, i32::MAX as usize)?;
    if version != TexImageContainerVersion::V1 {
        write_i32_le(writer, i32::from(mipmap.lz4))?;
        write_count(
            writer,
            mipmap.decompressed_length,
            MAXIMUM_MIPMAP_BYTE_COUNT,
        )?;
    }
    write_count(writer, bytes.len(), MAXIMUM_MIPMAP_BYTE_COUNT)?;
    writer.write_all(bytes)
}

fn write_frames(
    writer: &mut impl Write,
    animation: &TexFrameInfoContainer,
    image_count: usize,
) -> io::Result<()> {
    write_n_string(writer, animation.version.magic())?;
    write_count(writer, animation.frames.len(), MAXIMUM_FRAME_COUNT)?;
    if animation.version == FrameVersion::V3 {
        write_count(writer, animation.width as usize, i32::MAX as usize)?;
        write_count(writer, animation.height as usize, i32::MAX as usize)?;
    }
    for frame in &animation.frames {
        if frame.image_id >= image_count {
            return Err(invalid("Frame image ID outside texture"));
        }
        write_count(writer, frame.image_id, MAXIMUM_IMAGE_COUNT)?;
        write_f32_le(writer, frame.time)?;
        for coordinate in [
            frame.x,
            frame.y,
            frame.width,
            frame.width_y,
            frame.height_x,
            frame.height,
        ] {
            if animation.version == FrameVersion::V1 {
                write_i32_le(writer, coordinate as i32)?;
            } else {
                write_f32_le(writer, coordinate)?;
            }
        }
    }
    Ok(())
}

pub fn compress_mipmap(mipmap: &mut TexMipmap) -> io::Result<()> {
    if mipmap.lz4 {
        return Err(invalid("Mipmap is already LZ4-compressed"));
    }
    let bytes = mipmap
        .bytes
        .as_deref()
        .ok_or_else(|| invalid("Missing mipmap bytes"))?;
    if bytes.len() > MAXIMUM_MIPMAP_BYTE_COUNT {
        return Err(invalid("Mipmap exceeds TEX size limit"));
    }
    let compressed = lz4_flex::block::compress(bytes);
    if compressed.len() > MAXIMUM_MIPMAP_BYTE_COUNT {
        return Err(invalid("Compressed mipmap exceeds TEX size limit"));
    }
    mipmap.decompressed_length = bytes.len();
    mipmap.stored_length = compressed.len();
    mipmap.bytes = Some(compressed);
    mipmap.lz4 = true;
    Ok(())
}

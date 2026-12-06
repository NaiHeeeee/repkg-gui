use super::binary::{invalid, is_mp4};
use super::tex_types::*;
use image::codecs::{gif::GifEncoder, png::PngEncoder};
use image::imageops::{resize, FilterType};
use image::{Delay, ExtendedColorType, Frame, GrayImage, ImageEncoder, RgbaImage};
use std::borrow::Cow;
use std::io;

pub struct ConvertedTexture<'a> {
    pub extension: &'static str,
    pub bytes: Cow<'a, [u8]>,
}

pub fn converted_extension(tex: &Tex) -> io::Result<&'static str> {
    if tex.header.flags.contains(TexFlags::IS_GIF) {
        return Ok("gif");
    }
    if tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE) {
        return Ok("mp4");
    }
    match first_mipmap(tex)?.format {
        MipmapFormat::Image(format) => format
            .extension()
            .ok_or_else(|| invalid("Unknown embedded image")),
        MipmapFormat::Mp4 => Ok("mp4"),
        _ => Ok("png"),
    }
}

pub fn convert_tex(tex: &Tex) -> io::Result<ConvertedTexture<'_>> {
    let extension = converted_extension(tex)?;
    if tex.header.flags.contains(TexFlags::IS_GIF) {
        return Ok(ConvertedTexture {
            extension,
            bytes: encode_gif(tex)?.into(),
        });
    }
    let mipmap = first_mipmap(tex)?;
    let bytes = decoded_bytes(mipmap)?;
    if extension == "mp4" {
        if !is_mp4(bytes) {
            return Err(invalid("Expected MP4 magic header"));
        }
    } else if !mipmap.format.is_image() {
        return Ok(ConvertedTexture {
            extension,
            bytes: encode_png(tex, mipmap)?.into(),
        });
    }
    Ok(ConvertedTexture {
        extension,
        bytes: bytes.into(),
    })
}

fn first_mipmap(tex: &Tex) -> io::Result<&TexMipmap> {
    tex.images
        .first()
        .and_then(|image| image.mipmaps.first())
        .ok_or_else(|| invalid("Texture has no first mipmap"))
}

fn decoded_bytes(mipmap: &TexMipmap) -> io::Result<&[u8]> {
    if mipmap.lz4 || matches!(mipmap.format, MipmapFormat::Dxt(_) | MipmapFormat::Etc2(_)) {
        return Err(invalid("Mipmap has not been decompressed"));
    }
    mipmap
        .bytes
        .as_deref()
        .ok_or_else(|| invalid("Missing mipmap bytes"))
}

fn raw_layout(format: MipmapFormat) -> io::Result<(usize, ExtendedColorType)> {
    match format {
        MipmapFormat::R8 => Ok((1, ExtendedColorType::L8)),
        MipmapFormat::Rgba8888 | MipmapFormat::Rgb888 | MipmapFormat::Rg88 => {
            Ok((4, ExtendedColorType::Rgba8))
        }
        _ => Err(invalid("Expected a raw pixel format")),
    }
}

fn raw_pixels(mipmap: &TexMipmap) -> io::Result<Cow<'_, [u8]>> {
    let (channels, _) = raw_layout(mipmap.format)?;
    let bytes = decoded_bytes(mipmap)?;
    if mipmap.format == MipmapFormat::Rgb888 {
        let length = pixel_bytes(mipmap.width, mipmap.height, 3)?;
        pixel_bytes(mipmap.width, mipmap.height, 4)?;
        let bytes = bytes
            .get(..length)
            .ok_or_else(|| invalid("Truncated RGB888 pixels"))?;
        return Ok(bytes
            .chunks_exact(3)
            .flat_map(|rgb| [rgb[0], rgb[1], rgb[2], 255])
            .collect::<Vec<_>>()
            .into());
    }
    if mipmap.format == MipmapFormat::Rg88 {
        let length = pixel_bytes(mipmap.width, mipmap.height, 2)?;
        pixel_bytes(mipmap.width, mipmap.height, 4)?;
        let bytes = bytes
            .get(..length)
            .ok_or_else(|| invalid("Truncated RG88 pixels"))?;
        return Ok(bytes
            .chunks_exact(2)
            // RePKG's RG88 PNG output uses G as luminance and R as alpha.
            .flat_map(|rg| [rg[1], rg[1], rg[1], rg[0]])
            .collect::<Vec<_>>()
            .into());
    }
    let length = pixel_bytes(mipmap.width, mipmap.height, channels)?;
    Ok(bytes
        .get(..length)
        .ok_or_else(|| invalid("Truncated TEX pixels"))?
        .into())
}

fn crop_raw_pixels(
    pixels: &[u8],
    source_width: u32,
    target_width: u32,
    target_height: u32,
    channels: usize,
) -> Vec<u8> {
    let stride = source_width as usize * channels;
    let row_bytes = target_width as usize * channels;
    pixels
        .chunks_exact(stride)
        .take(target_height as usize)
        .flat_map(|row| row[..row_bytes].iter().copied())
        .collect()
}

fn encode_png(tex: &Tex, mipmap: &TexMipmap) -> io::Result<Vec<u8>> {
    let (channels, color) = raw_layout(mipmap.format)?;
    let (width, height) = (tex.header.image_width, tex.header.image_height);
    pixel_bytes(width, height, channels)?;
    let pixels = raw_pixels(mipmap)?;
    let pixels = if tex.header.texture_width > width || tex.header.texture_height > height {
        let active_length = |mip: u32, texture: u32, image: u32| {
            if texture > image {
                let texture = u64::from(texture);
                ((u64::from(mip) * u64::from(image) + texture / 2) / texture)
                    .clamp(1, u64::from(mip)) as u32
            } else {
                mip
            }
        };
        let crop_w = active_length(mipmap.width, tex.header.texture_width, width);
        let crop_h = active_length(mipmap.height, tex.header.texture_height, height);
        let cropped = if crop_w < mipmap.width || crop_h < mipmap.height {
            Cow::Owned(crop_raw_pixels(&pixels, mipmap.width, crop_w, crop_h, channels))
        } else {
            pixels
        };
        if crop_w == width && crop_h == height {
            cropped
        } else {
            Cow::Owned(resize_raw_pixels(
                &cropped, crop_w, crop_h, width, height, channels,
            )?)
        }
    } else if width == mipmap.width && height == mipmap.height {
        pixels
    } else if width <= mipmap.width && height <= mipmap.height {
        Cow::Owned(crop_raw_pixels(&pixels, mipmap.width, width, height, channels))
    } else {
        Cow::Owned(resize_raw_pixels(
            &pixels,
            mipmap.width,
            mipmap.height,
            width,
            height,
            channels,
        )?)
    };
    let mut png = Vec::new();
    PngEncoder::new(&mut png)
        .write_image(&pixels, width, height, color)
        .map_err(io::Error::other)?;
    Ok(png)
}

fn resize_raw_pixels(
    pixels: &[u8],
    source_width: u32,
    source_height: u32,
    target_width: u32,
    target_height: u32,
    channels: usize,
) -> io::Result<Vec<u8>> {
    match channels {
        1 => {
            let image = GrayImage::from_raw(source_width, source_height, pixels.to_vec())
                .ok_or_else(|| invalid("Invalid grayscale mipmap buffer"))?;
            Ok(resize(&image, target_width, target_height, FilterType::CatmullRom).into_raw())
        }
        4 => {
            let image = RgbaImage::from_raw(source_width, source_height, pixels.to_vec())
                .ok_or_else(|| invalid("Invalid RGBA mipmap buffer"))?;
            Ok(resize(&image, target_width, target_height, FilterType::CatmullRom).into_raw())
        }
        _ => Err(invalid("Unsupported raw channel count")),
    }
}

fn validate_crop(mipmap: &TexMipmap, x: u32, y: u32, width: u32, height: u32) -> io::Result<()> {
    if width == 0
        || height == 0
        || x.checked_add(width).is_none_or(|edge| edge > mipmap.width)
        || y.checked_add(height)
            .is_none_or(|edge| edge > mipmap.height)
    {
        return Err(invalid("TEX crop lies outside mipmap"));
    }
    Ok(())
}

fn encode_gif(tex: &Tex) -> io::Result<Vec<u8>> {
    let animation = tex
        .animation
        .as_ref()
        .ok_or_else(|| invalid("Missing GIF frames"))?;
    if animation.frames.is_empty() {
        return Err(invalid("Empty GIF animation"));
    }
    let mut gif = Vec::new();
    {
        let mut encoder = GifEncoder::new(&mut gif);
        encoder
            .set_repeat(image::codecs::gif::Repeat::Infinite)
            .map_err(io::Error::other)?;
        for frame in &animation.frames {
            let mipmap = tex
                .images
                .get(frame.image_id)
                .and_then(|image| image.mipmaps.first())
                .ok_or_else(|| invalid("Invalid GIF frame image ID"))?;
            let pixels = gif_frame(mipmap, frame)?;
            if pixels.dimensions() != (animation.width, animation.height) {
                return Err(invalid("GIF frame dimensions differ from the canvas"));
            }
            let hundredths = (frame.time * 100.0).round_ties_even();
            if !hundredths.is_finite() || !(0.0..=f32::from(u16::MAX)).contains(&hundredths) {
                return Err(invalid("Invalid GIF frame delay"));
            }
            let delay = Delay::from_numer_denom_ms(hundredths as u32 * 10, 1);
            encoder
                .encode_frame(Frame::from_parts(pixels, 0, 0, delay))
                .map_err(io::Error::other)?;
        }
    }
    Ok(gif)
}

fn gif_frame(mipmap: &TexMipmap, frame: &TexFrameInfo) -> io::Result<RgbaImage> {
    let width = if frame.width != 0.0 {
        frame.width
    } else {
        frame.height_x
    };
    let height = if frame.height != 0.0 {
        frame.height
    } else {
        frame.width_y
    };
    let x = frame.x.min(frame.x + width);
    let y = frame.y.min(frame.y + height);
    if ![frame.x, frame.y, x, y, width, height]
        .iter()
        .all(|value| value.is_finite())
        || x < 0.0
        || y < 0.0
    {
        return Err(invalid("Invalid GIF frame coordinates"));
    }
    let (x, y, w, h) = (x as u32, y as u32, width.abs() as u32, height.abs() as u32);
    validate_crop(mipmap, x, y, w, h)?;
    let pixels = raw_pixels(mipmap)?;
    let (channels, _) = raw_layout(mipmap.format)?;
    let crop = RgbaImage::from_fn(w, h, |column, row| {
        let index = ((y + row) as usize * mipmap.width as usize + (x + column) as usize) * channels;
        if channels == 1 {
            let value = pixels[index];
            image::Rgba([value, value, value, 255])
        } else {
            image::Rgba(pixels[index..index + channels].try_into().unwrap())
        }
    });
    Ok(
        match (width.is_sign_positive(), height.is_sign_positive()) {
            (true, true) => crop,
            (true, false) => image::imageops::rotate90(&crop),
            (false, true) => image::imageops::rotate270(&crop),
            (false, false) => image::imageops::rotate180(&crop),
        },
    )
}

pub fn tex_json(tex: &Tex) -> io::Result<Vec<u8>> {
    let first = tex
        .images
        .first()
        .ok_or_else(|| invalid("Texture has no first image"))?;
    let header = &tex.header;
    let format = match header.format {
        TexFormat::Rgba8888 => "rgba8888",
        TexFormat::Rgb888 => "rgb888",
        TexFormat::Etc2Rgb8 => "etc2_rgb8",
        TexFormat::Etc2Rgba8 => "etc2_rgba8",
        TexFormat::R8 => "r8",
        TexFormat::Rg88 => "rg88",
        TexFormat::Dxt1 | TexFormat::Dxt1a => "dxt1",
        TexFormat::Dxt3 => "dxt3",
        TexFormat::Dxt5 => "dxt5",
    };
    let mut json = serde_json::json!({
        "bleedtransparentcolors": true,
        "clampuvs": header.flags.contains(TexFlags::CLAMP_UVS),
        "format": format,
        "nomip": (first.mipmaps.len() == 1).to_string(),
        "nointerpolation": header.flags.contains(TexFlags::NO_INTERPOLATION).to_string(),
        "nonpoweroftwo": (!(header.image_width.is_power_of_two() && header.image_height.is_power_of_two())).to_string()
    });
    if let Some(animation) = &tex.animation {
        json["spritesheetsequences"] = serde_json::json!([{
            "duration": 1, "frames": animation.frames.len(),
            "width": animation.width, "height": animation.height
        }]);
    }
    serde_json::to_vec_pretty(&json).map_err(io::Error::other)
}

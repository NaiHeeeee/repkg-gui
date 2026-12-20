use super::binary::{invalid, is_mp4, read_bytes, SectionReader};
use super::package::{read_package, EntryType};
use super::tex_reader::{
    can_animate_preview, read_preview_tex, MAX_PREVIEW_PIXELS, MAX_STATIC_PREVIEW_PIXELS,
};
use super::tex_types::*;
use image::codecs::{gif::GifEncoder, jpeg::JpegEncoder, png::PngEncoder};
use image::imageops::{resize, FilterType};
use image::{Delay, ExtendedColorType, Frame, GrayImage, ImageEncoder, RgbaImage};
use std::borrow::Cow;
use std::fs::File;
use std::io::{self, BufReader, Cursor, Read, Seek, SeekFrom};
use std::path::Path;

pub struct PreviewImage {
    pub extension: &'static str,
    pub bytes: Vec<u8>,
}

const MAX_ANIMATED_GIF_PREVIEW_FRAMES: usize = 48;
const MAX_PASSTHROUGH_IMAGE_BYTES: usize = 8 * 1024 * 1024;
const MAX_VIDEO_PREVIEW_BYTES: usize = 64 * 1024 * 1024;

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

/// Decodes a standalone `.tex` stream into a thumbnail capped at `max_edge` pixels on the longer side.
/// Returns `mp4` bytes for video textures (caller can extract a frame with platform APIs),
/// animated `gif` for reasonably sized GIF textures, or `jpg`/`png` for static textures.
pub fn render_tex_preview(
    reader: &mut (impl Read + Seek),
    max_edge: u32,
) -> io::Result<PreviewImage> {
    let max_edge = max_edge.clamp(64, 4096);
    let (mut tex, mipmap_index) = read_preview_tex(
        reader,
        max_edge,
        MAX_ANIMATED_GIF_PREVIEW_FRAMES,
        MAX_VIDEO_PREVIEW_BYTES,
    )?;
    let is_video = tex.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE)
        || tex.image_format == FreeImageFormat::Mp4;

    if is_video {
        let mipmap = tex
            .images
            .first_mut()
            .and_then(|img| img.mipmaps.first_mut())
            .ok_or_else(|| invalid("Texture has no first mipmap"))?;
        let bytes = take_preview_bytes(mipmap)?;
        if !is_mp4(&bytes) {
            return Err(invalid("Expected MP4 magic header"));
        }
        return Ok(PreviewImage {
            extension: "mp4",
            bytes,
        });
    }

    if let Some(animation) = tex.animation.as_ref().filter(|animation| {
        tex.header.flags.contains(TexFlags::IS_GIF) && !animation.frames.is_empty()
    }) {
        if can_animate_preview(animation, max_edge, MAX_ANIMATED_GIF_PREVIEW_FRAMES) {
            if let Ok(bytes) = encode_gif(&tex) {
                return Ok(PreviewImage {
                    extension: "gif",
                    bytes,
                });
            }
        }
        let frame = &animation.frames[0];
        let mipmap = tex
            .images
            .get(frame.image_id)
            .and_then(|img| img.mipmaps.first())
            .ok_or_else(|| invalid("Invalid GIF frame image ID"))?;
        return encode_rgba_preview(gif_frame(mipmap, frame)?, max_edge);
    }

    let mipmap = tex
        .images
        .first_mut()
        .and_then(|img| img.mipmaps.get_mut(mipmap_index))
        .ok_or_else(|| invalid("Selected TEX mipmap missing"))?;
    let MipmapFormat::Image(format) = mipmap.format else {
        return encode_raw_mipmap_preview(&tex.header, mipmap, max_edge);
    };
    let bytes = take_preview_bytes(mipmap)?;
    let pixel_limit = if format == FreeImageFormat::Gif {
        MAX_PREVIEW_PIXELS
    } else {
        MAX_STATIC_PREVIEW_PIXELS
    };
    let decoded = decode_preview_image(&bytes, pixel_limit)?;
    if decoded.width().max(decoded.height()) <= max_edge && bytes.len() <= MAX_PASSTHROUGH_IMAGE_BYTES
    {
        let extension = match format {
            FreeImageFormat::Gif => Some("gif"),
            FreeImageFormat::Jpeg => Some("jpg"),
            FreeImageFormat::Png => Some("png"),
            _ => None,
        };
        if let Some(extension) = extension {
            return Ok(PreviewImage { extension, bytes });
        }
    }
    encode_rgba_preview(decoded.to_rgba8(), max_edge)
}

fn take_preview_bytes(mipmap: &mut TexMipmap) -> io::Result<Vec<u8>> {
    if mipmap.lz4 {
        return Err(invalid("Mipmap has not been decompressed"));
    }
    mipmap
        .bytes
        .take()
        .ok_or_else(|| invalid("Missing mipmap bytes"))
}

/// Renders an entry inside a `.pkg`/`.mpkg` archive (either a `.tex` texture via zero-copy
/// `SectionReader`, or an embedded image entry) into a thumbnail capped at `max_edge`.
pub fn render_package_entry_preview(
    pkg_path: &Path,
    entry_name: &str,
    max_edge: u32,
    max_bytes: usize,
) -> io::Result<PreviewImage> {
    if entry_name == crate::info::COMPOSITE_SCENE_PREVIEW_ENTRY {
        return crate::background::render_scene_composite_preview(pkg_path, max_edge)?
            .ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "No composite scene preview"));
    }
    let mut reader = BufReader::new(File::open(pkg_path)?);
    let package = read_package(&mut reader, false)?;
    let entry = package
        .entries
        .iter()
        .find(|e| e.path.eq_ignore_ascii_case(entry_name))
        .ok_or_else(|| invalid(format!("Package entry not found: {entry_name}")))?;

    let length = entry.length as usize;
    if length == 0 {
        return Err(invalid("Package preview entry size out of bounds"));
    }
    let start = package.data_start + u64::from(entry.offset);
    if entry.kind == EntryType::Tex {
        let mut section = SectionReader::new(&mut reader, start, u64::from(entry.length))?;
        return render_tex_preview(&mut section, max_edge);
    }

    if length > max_bytes {
        return Err(invalid("Package preview entry size out of bounds"));
    }
    reader.seek(SeekFrom::Start(start))?;
    let bytes = read_bytes(&mut reader, length)?;
    let ext = entry
        .path
        .rsplit_once('.')
        .map(|(_, e)| e.to_ascii_lowercase())
        .unwrap_or_default();
    render_image_preview(bytes, &ext, max_edge)
}

pub fn render_image_preview(bytes: Vec<u8>, extension: &str, max_edge: u32) -> io::Result<PreviewImage> {
    let decoded = decode_preview_image(&bytes, MAX_PREVIEW_PIXELS)?;
    let max_edge = max_edge.clamp(64, 4096);
    if decoded.width().max(decoded.height()) > max_edge {
        return encode_rgba_preview(decoded.to_rgba8(), max_edge);
    }
    let static_ext = match extension {
        "png" => "png",
        "jpg" | "jpeg" => "jpg",
        "gif" if bytes.len() <= MAX_PASSTHROUGH_IMAGE_BYTES => "gif",
        "webp" if bytes.len() <= MAX_PASSTHROUGH_IMAGE_BYTES => "webp",
        _ => return encode_rgba_preview(decoded.to_rgba8(), max_edge),
    };
    Ok(PreviewImage {
        extension: static_ext,
        bytes,
    })
}

/// A declared local cover may be much larger than a packaged resource preview.
pub fn render_large_cover(bytes: &[u8], max_edge: u32) -> io::Result<PreviewImage> {
    const MAX_COVER_PIXELS: u64 = 64 * 1024 * 1024;
    let max_edge = max_edge.clamp(64, 1024);
    #[cfg(windows)]
    if bytes.starts_with(b"\xff\xd8\xff") {
        if let Ok(thumbnail) = decode_scaled_jpeg(bytes, max_edge, MAX_COVER_PIXELS) {
            return encode_rgba_preview(thumbnail, max_edge);
        }
    }
    let decoded = decode_preview_image(bytes, MAX_COVER_PIXELS)?;
    let thumbnail = decoded.resize(max_edge, max_edge, FilterType::Triangle);
    encode_rgba_preview(thumbnail.to_rgba8(), max_edge)
}

pub fn cover_dimensions(path: &Path) -> io::Result<(u32, u32)> {
    image::ImageReader::open(path)?.with_guessed_format()?.into_dimensions().map_err(io::Error::other)
}

#[cfg(windows)]
fn decode_scaled_jpeg(bytes: &[u8], max_edge: u32, max_pixels: u64) -> io::Result<RgbaImage> {
    use windows::core::Interface;
    use windows::Win32::Graphics::Imaging::*;
    use windows::Win32::System::Com::*;

    // COM is initialized on the thumbnail worker and balanced even on decode errors.
    unsafe { CoInitializeEx(None, COINIT_MULTITHREADED).ok() }.map_err(io::Error::other)?;
    struct ComGuard;
    impl Drop for ComGuard {
        fn drop(&mut self) { unsafe { CoUninitialize() }; }
    }
    let _com = ComGuard;
    let image = unsafe {
        let factory: IWICImagingFactory = CoCreateInstance(&CLSID_WICImagingFactory, None, CLSCTX_INPROC_SERVER).map_err(io::Error::other)?;
        let stream = factory.CreateStream().map_err(io::Error::other)?;
        stream.InitializeFromMemory(bytes).map_err(io::Error::other)?;
        let decoder = factory.CreateDecoderFromStream(&stream, std::ptr::null(), WICDecodeMetadataCacheOnDemand).map_err(io::Error::other)?;
        let frame = decoder.GetFrame(0).map_err(io::Error::other)?;
        let (mut width, mut height) = (0, 0);
        frame.GetSize(&mut width, &mut height).map_err(io::Error::other)?;
        if u64::from(width) * u64::from(height) > max_pixels {
            return Err(invalid("Cover exceeds preview pixel budget"));
        }
        let transform: IWICBitmapSourceTransform = frame.cast().map_err(io::Error::other)?;
        (width, height) = fit_dimensions(width, height, max_edge);
        transform.GetClosestSize(&mut width, &mut height).map_err(io::Error::other)?;
        let mut format = GUID_WICPixelFormat24bppBGR;
        transform.GetClosestPixelFormat(&mut format).map_err(io::Error::other)?;
        if width == 0 || height == 0 || width.max(height) > 4096 || format != GUID_WICPixelFormat24bppBGR {
            return Err(invalid("Unsupported scaled JPEG output"));
        }
        let mut pixels = vec![0; (width * height * 3) as usize];
        transform.CopyPixels(std::ptr::null(), width, height, &format, WICBitmapTransformRotate0, width * 3, &mut pixels).map_err(io::Error::other)?;
        RgbaImage::from_fn(width, height, |x, y| {
            let i = ((y * width + x) * 3) as usize;
            image::Rgba([pixels[i + 2], pixels[i + 1], pixels[i], 255])
        })
    };
    Ok(image)
}

#[cfg(test)]
#[test]
fn large_cover_is_resized_and_compressed_even_when_source_is_small() {
    let mut jpeg = Vec::new();
    let source = image::RgbImage::from_pixel(2048, 1024, image::Rgb([220, 80, 20]));
    JpegEncoder::new_with_quality(&mut jpeg, 95).encode_image(&source).unwrap();
    assert!(jpeg.len() < 2 * 1024 * 1024);
    #[cfg(windows)]
    {
        let scaled = decode_scaled_jpeg(&jpeg, 768, 64 * 1024 * 1024).unwrap();
        assert!(scaled.width() < source.width());
        let pixel = scaled.get_pixel(0, 0);
        assert!(pixel[0] > 200 && pixel[2] < 40);
    }
    let preview = render_large_cover(&jpeg, 768).unwrap();
    assert_eq!(preview.extension, "jpg");
    assert!(preview.bytes.len() < jpeg.len());
    let thumbnail = image::load_from_memory(&preview.bytes).unwrap();
    assert_eq!((thumbnail.width(), thumbnail.height()), (768, 384));
}

#[cfg(all(test, windows))]
#[test]
fn scaled_jpeg_real_cover_comparison() {
    let Some(folder) = std::env::var_os("REPKG_TEST_LARGE_COVER") else { return; };
    let folder = Path::new(&folder);
    let project: serde_json::Value = serde_json::from_reader(File::open(folder.join("project.json")).unwrap()).unwrap();
    let bytes = std::fs::read(folder.join(project["preview"].as_str().unwrap())).unwrap();
    let start = std::time::Instant::now();
    let scaled = decode_scaled_jpeg(&bytes, 768, 64 * 1024 * 1024).unwrap();
    let thumbnail = encode_rgba_preview(scaled, 768).unwrap();
    let scaled_time = start.elapsed();
    let start = std::time::Instant::now();
    let full = decode_preview_image(&bytes, 64 * 1024 * 1024).unwrap();
    let resized = full.resize(768, 768, FilterType::Triangle);
    let original = encode_rgba_preview(resized.to_rgba8(), 768).unwrap();
    let full_time = start.elapsed();
    let decoded = image::load_from_memory(&thumbnail.bytes).unwrap();
    let reference = image::load_from_memory(&original.bytes).unwrap();
    assert_eq!((decoded.width(), decoded.height()), (reference.width(), reference.height()));
    eprintln!("scaled JPEG: {scaled_time:?}, full decode: {full_time:?}, thumbnail: {} bytes", thumbnail.bytes.len());
}

fn fit_dimensions(width: u32, height: u32, max_edge: u32) -> (u32, u32) {
    let longest = width.max(height);
    if longest <= max_edge || longest == 0 {
        return (width.max(1), height.max(1));
    }
    let scaled_w = ((u64::from(width) * u64::from(max_edge) + u64::from(longest) / 2)
        / u64::from(longest))
    .max(1) as u32;
    let scaled_h = ((u64::from(height) * u64::from(max_edge) + u64::from(longest) / 2)
        / u64::from(longest))
    .max(1) as u32;
    (scaled_w, scaled_h)
}

pub(crate) fn decode_preview_image(bytes: &[u8], max_pixels: u64) -> io::Result<image::DynamicImage> {
    let reader = image::ImageReader::new(Cursor::new(bytes)).with_guessed_format()?;
    let mut decoder = reader.into_decoder().map_err(io::Error::other)?;
    let (width, height) = image::ImageDecoder::dimensions(&decoder);
    if u64::from(width) * u64::from(height) > max_pixels {
        return Err(invalid("Embedded image exceeds preview pixel budget"));
    }
    let mut limits = image::Limits::default();
    limits.max_alloc = Some(max_pixels * 8);
    image::ImageDecoder::set_limits(&mut decoder, limits).map_err(io::Error::other)?;
    image::DynamicImage::from_decoder(decoder).map_err(io::Error::other)
}

pub(crate) fn encode_rgba_preview(rgba: RgbaImage, max_edge: u32) -> io::Result<PreviewImage> {
    let (w, h) = rgba.dimensions();
    let (target_w, target_h) = fit_dimensions(w, h, max_edge);
    let final_img = if target_w != w || target_h != h {
        resize(&rgba, target_w, target_h, FilterType::Triangle)
    } else {
        rgba
    };
    let has_transparency = final_img.pixels().any(|p| p.0[3] < 255);
    if has_transparency {
        let mut png = Vec::new();
        PngEncoder::new(&mut png)
            .write_image(final_img.as_raw(), target_w, target_h, ExtendedColorType::Rgba8)
            .map_err(io::Error::other)?;
        Ok(PreviewImage {
            extension: "png",
            bytes: png,
        })
    } else {
        let mut rgb = Vec::with_capacity((target_w as usize) * (target_h as usize) * 3);
        for pixel in final_img.pixels() {
            rgb.extend_from_slice(&pixel.0[..3]);
        }
        let mut jpg = Vec::new();
        JpegEncoder::new_with_quality(&mut jpg, 86)
            .write_image(&rgb, target_w, target_h, ExtendedColorType::Rgb8)
            .map_err(io::Error::other)?;
        Ok(PreviewImage {
            extension: "jpg",
            bytes: jpg,
        })
    }
}

fn encode_raw_mipmap_preview(
    header: &TexHeader,
    mipmap: &mut TexMipmap,
    max_edge: u32,
) -> io::Result<PreviewImage> {
    let (channels, _) = raw_layout(mipmap.format)?;
    let pixels = raw_pixels(mipmap)?;
    let active_length = |mip: u32, texture: u32, image: u32| -> u32 {
        if texture > image && texture > 0 {
            ((u64::from(mip) * u64::from(image) + u64::from(texture) / 2) / u64::from(texture))
                .clamp(1, u64::from(mip)) as u32
        } else {
            mip.min(image.max(1)).max(1)
        }
    };
    let crop_w = if header.image_width > 0 {
        active_length(mipmap.width, header.texture_width, header.image_width)
    } else {
        mipmap.width.max(1)
    };
    let crop_h = if header.image_height > 0 {
        active_length(mipmap.height, header.texture_height, header.image_height)
    } else {
        mipmap.height.max(1)
    };
    let cropped = if crop_w < mipmap.width || crop_h < mipmap.height {
        crop_raw_pixels(&pixels, mipmap.width, crop_w, crop_h, channels)
    } else {
        match pixels {
            Cow::Owned(bytes) => bytes,
            Cow::Borrowed(bytes) => {
                let pixel_length = bytes.len();
                let mut buffer = mipmap.bytes.take().ok_or_else(|| invalid("Missing TEX pixels"))?;
                buffer.truncate(pixel_length);
                buffer
            }
        }
    };
    mipmap.bytes = None;

    let (target_w, target_h) = if header.image_width > 0 && header.image_height > 0 {
        fit_dimensions(header.image_width, header.image_height, max_edge)
    } else {
        fit_dimensions(crop_w, crop_h, max_edge)
    };

    if channels == 1 {
        let gray = GrayImage::from_raw(crop_w, crop_h, cropped)
            .ok_or_else(|| invalid("Invalid grayscale mipmap buffer"))?;
        let final_img = if target_w != crop_w || target_h != crop_h {
            resize(&gray, target_w, target_h, FilterType::Triangle)
        } else {
            gray
        };
        let mut png = Vec::new();
        PngEncoder::new(&mut png)
            .write_image(final_img.as_raw(), target_w, target_h, ExtendedColorType::L8)
            .map_err(io::Error::other)?;
        return Ok(PreviewImage {
            extension: "png",
            bytes: png,
        });
    }

    let rgba = RgbaImage::from_raw(crop_w, crop_h, cropped)
        .ok_or_else(|| invalid("Invalid RGBA mipmap buffer"))?;
    let final_rgba = if target_w != crop_w || target_h != crop_h {
        resize(&rgba, target_w, target_h, FilterType::Triangle)
    } else {
        rgba
    };
    encode_rgba_preview(final_rgba, max_edge)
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
    let mut out = Vec::with_capacity(row_bytes * target_height as usize);
    for row in pixels.chunks_exact(stride).take(target_height as usize) {
        out.extend_from_slice(&row[..row_bytes]);
    }
    out
}

fn encode_png(tex: &Tex, mipmap: &TexMipmap) -> io::Result<Vec<u8>> {
    let (_, color) = raw_layout(mipmap.format)?;
    let (width, height) = (tex.header.image_width, tex.header.image_height);
    let pixels = background_pixels(tex, mipmap)?;
    let mut png = Vec::new();
    PngEncoder::new(&mut png)
        .write_image(&pixels, width, height, color)
        .map_err(io::Error::other)?;
    Ok(png)
}

pub(crate) fn background_pixels<'a>(tex: &Tex, mipmap: &'a TexMipmap) -> io::Result<Cow<'a, [u8]>> {
    let (channels, _) = raw_layout(mipmap.format)?;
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
    Ok(pixels)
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

pub(crate) fn gif_frame(mipmap: &TexMipmap, frame: &TexFrameInfo) -> io::Result<RgbaImage> {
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

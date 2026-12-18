use super::*;
use crate::tex_converter::{background_pixels, convert_tex, gif_frame};
use crate::tex_reader::{can_animate_preview, read_preview_tex, MAX_STATIC_PREVIEW_PIXELS};
use image::codecs::{gif::GifDecoder, jpeg::JpegEncoder};
use image::{AnimationDecoder, DynamicImage, ImageReader, RgbaImage};

pub const LIMIT: u64 = 64 * 1024 * 1024;
const FRAMES: usize = 120;

pub(super) struct Picture {
    pub rgba: RgbaImage,
    pub animation_digest: Option<[u8; 32]>,
    pub ext: String,
    pub original: Option<Vec<u8>>,
    pub animation: Option<Tex>,
}

fn budget(w: u32, h: u32) -> io::Result<()> {
    if u64::from(w) * u64::from(h) > MAX_STATIC_PREVIEW_PIXELS {
        return Err(invalid("Background exceeds pixel budget"));
    }
    Ok(())
}

fn opaque(pixels: &RgbaImage) -> bool {
    let (w, h) = pixels.dimensions();
    let mut holes = 0u64;
    let mut edges = [0u64; 4];
    let mut corners = [0u64; 4];
    let side = (w.min(h) / 32).max(1);
    for (x, y, p) in pixels.enumerate_pixels() {
        if p[3] >= 245 {
            continue;
        }
        holes += 1;
        if x == 0 {
            edges[0] += 1;
        }
        if x + 1 == w {
            edges[1] += 1;
        }
        if y == 0 {
            edges[2] += 1;
        }
        if y + 1 == h {
            edges[3] += 1;
        }
        if (x < side || x >= w - side) && (y < side || y >= h - side) {
            corners[(x >= side) as usize + 2 * (y >= side) as usize] += 1;
        }
    }
    holes * 50 <= u64::from(w) * u64::from(h)
        && edges
            .iter()
            .zip([h, h, w, w])
            .all(|(n, length)| n * 10 <= u64::from(length))
        && corners.iter().all(|n| n * 10 <= u64::from(side).pow(2))
}

// A frame grid has abrupt, regularly spaced seams on both axes.
fn grid(pixels: &RgbaImage) -> bool {
    let (w, h) = pixels.dimensions();
    let seams = |length: u32, span: u32, vertical: bool| {
        (2..=12).filter(|n| length % n == 0).any(|n| {
            (1..n).all(|i| {
                let pos = i * (length / n);
                if pos < 2 || pos + 1 >= length {
                    return false;
                }
                let mut jumps = 0;
                for j in 0..128 {
                    let at = j * span / 128;
                    let pixel = |x| {
                        if vertical {
                            pixels.get_pixel(x, at)
                        } else {
                            pixels.get_pixel(at, x)
                        }
                    };
                    let diff = |x| {
                        let a = pixel(x - 1);
                        let b = pixel(x);
                        (0..3)
                            .map(|c| u16::from(a[c].abs_diff(b[c])))
                            .max()
                            .unwrap()
                    };
                    let seam = diff(pos);
                    let inside = diff(pos - 1).max(diff(pos + 1));
                    if seam > 32 && (inside <= 12 || seam > 3 * inside + 24) {
                        jumps += 1;
                    }
                }
                jumps >= 96
            })
        })
    };
    seams(w, h, true) && seams(h, w, false)
}

fn native(bytes: Vec<u8>) -> io::Result<Option<Picture>> {
    if bytes.len() as u64 > LIMIT {
        return Err(invalid("Background exceeds 64 MiB"));
    }
    let reader = ImageReader::new(Cursor::new(&bytes)).with_guessed_format()?;
    let ext = match reader.format() {
        Some(image::ImageFormat::Png) => "png",
        Some(image::ImageFormat::Jpeg) => "jpg",
        Some(image::ImageFormat::WebP) => "webp",
        Some(image::ImageFormat::Gif) => "gif",
        _ => return Ok(None),
    };
    let (w, h) = reader.into_dimensions().map_err(io::Error::other)?;
    if !large(w, h) {
        return Ok(None);
    }
    budget(w, h)?;
    if ext == "gif" && u64::from(w) * u64::from(h) > 24 * 1024 * 1024 {
        return Ok(None);
    }
    let mut digest = Sha256::new();
    let rgba = if ext == "gif" {
        let frames = GifDecoder::new(Cursor::new(&bytes))
            .map_err(io::Error::other)?
            .into_frames();
        let mut first = None;
        for (i, frame) in frames.enumerate() {
            if i >= FRAMES || u64::from(w) * u64::from(h) * (i + 1) as u64 > 24 * 1024 * 1024 {
                return Ok(None);
            }
            let pixels = frame.map_err(io::Error::other)?.into_buffer();
            if !opaque(&pixels) {
                return Ok(None);
            }
            digest.update(pixels.as_raw());
            first.get_or_insert(pixels);
        }
        first.ok_or_else(|| invalid("Empty GIF"))?
    } else {
        image::load_from_memory(&bytes)
            .map_err(io::Error::other)?
            .into_rgba8()
    };
    Ok(Some(Picture {
        rgba,
        animation_digest: (ext == "gif").then(|| digest.finalize().into()),
        ext: ext.into(),
        original: Some(bytes),
        animation: None,
    }))
}

pub(super) fn load(source: &Source) -> io::Result<Option<Picture>> {
    let mut file = source.open()?;
    let mut input = SectionReader::new(&mut file, source.start, source.len)?;
    if !source.texture {
        if source.len > LIMIT {
            return Err(invalid("Background exceeds 64 MiB"));
        }
        return native(read_bytes(&mut input, source.len as usize)?);
    }
    let (header, _) = background_header(&mut input)?;
    if matches!(header.header.format, TexFormat::R8 | TexFormat::Rg88) {
        return Ok(None);
    }
    let (w, h) = (header.header.image_width, header.header.image_height);
    if let Some(anim) = &header.animation {
        if !large(anim.width, anim.height)
            || !can_animate_preview(anim, u32::MAX, FRAMES)
            || anim.frames.is_empty()
        {
            return Ok(None);
        }
    } else if !header.images[0].mipmaps[0].format.is_image() {
        if !large(w, h) || header.images.len() != 1 {
            return Ok(None);
        }
        budget(w, h)?;
    }
    input.rewind()?;
    let (mut tex, index) = read_preview_tex(&mut input, u32::MAX, FRAMES, 0)?;
    if let Some(anim) = &tex.animation {
        let mut first = None;
        let mut digest = Sha256::new();
        for frame in &anim.frames {
            let mip = tex
                .images
                .get(frame.image_id)
                .and_then(|i| i.mipmaps.first())
                .ok_or_else(|| invalid("Missing GIF frame"))?;
            let pixels = gif_frame(mip, frame)?;
            if pixels.dimensions() != (anim.width, anim.height) || !opaque(&pixels) {
                return Ok(None);
            }
            digest.update(pixels.as_raw());
            first.get_or_insert(pixels);
        }
        return Ok(Some(Picture {
            animation_digest: Some(digest.finalize().into()),
            rgba: first.unwrap(),
            ext: "gif".into(),
            original: None,
            animation: Some(tex),
        }));
    }
    let mip = &mut tex.images[0].mipmaps[index];
    if mip.format.is_image() {
        return native(mip.bytes.take().ok_or_else(|| invalid("Missing image"))?);
    }
    let pixels = background_pixels(&tex, &tex.images[0].mipmaps[index])?;
    let rgba = RgbaImage::from_raw(w, h, pixels.into_owned())
        .ok_or_else(|| invalid("Invalid background dimensions"))?;
    Ok(Some(Picture {
        rgba,
        animation_digest: None,
        ext: "png".into(),
        original: None,
        animation: None,
    }))
}

impl Picture {
    pub fn valid(&self) -> bool {
        self.ext == "gif" || (!grid(&self.rgba) && (self.ext == "jpg" || opaque(&self.rgba)))
    }

    pub fn thumbnail(&self) -> io::Result<Vec<u8>> {
        let mut bytes = Vec::new();
        let (w, h) = self.rgba.dimensions();
        let scale = (240.0 / w as f64).min(135.0 / h as f64);
        let thumb = image::imageops::thumbnail(
            &self.rgba,
            (w as f64 * scale).round().max(1.) as u32,
            (h as f64 * scale).round().max(1.) as u32,
        );
        JpegEncoder::new_with_quality(&mut bytes, 82)
            .encode_image(&DynamicImage::ImageRgba8(thumb).to_rgb8())
            .map_err(io::Error::other)?;
        Ok(bytes)
    }

    pub fn encode(self) -> io::Result<(String, Vec<u8>)> {
        if let Some(bytes) = self.original {
            return Ok((self.ext, bytes));
        }
        if let Some(tex) = self.animation {
            let gif = convert_tex(&tex)?.bytes.into_owned();
            if gif.len() as u64 > LIMIT {
                return Err(invalid("GIF exceeds 64 MiB"));
            }
            return Ok((self.ext, gif));
        }
        encode_static(self.rgba, LIMIT)
    }
}

fn encode_static(pixels: RgbaImage, limit: u64) -> io::Result<(String, Vec<u8>)> {
    let mut png = Cursor::new(Vec::new());
    pixels
        .write_to(&mut png, image::ImageFormat::Png)
        .map_err(io::Error::other)?;
    if png.position() <= limit {
        return Ok(("png".into(), png.into_inner()));
    }
    drop(png);
    let mut jpeg = Vec::new();
    JpegEncoder::new_with_quality(&mut jpeg, 92)
        .encode_image(&DynamicImage::ImageRgba8(pixels).into_rgb8())
        .map_err(io::Error::other)?;
    if jpeg.len() as u64 > limit {
        return Err(invalid("Background exceeds 64 MiB"));
    }
    Ok(("jpg".into(), jpeg))
}

#[test]
fn background_png_falls_back_to_jpeg_above_limit() {
    let pixels = RgbaImage::from_fn(640, 360, |x, y| {
        image::Rgba([(x * y) as u8, (x ^ y) as u8, (x + y) as u8, 255])
    });
    let (_, png) = encode_static(pixels.clone(), LIMIT).unwrap();
    let (ext, jpg) = encode_static(pixels.clone(), png.len() as u64 - 1).unwrap();
    assert_eq!(ext, "jpg");
    assert_eq!(image::load_from_memory(&jpg).unwrap().width(), 640);
    assert!(encode_static(pixels, 1).is_err());
}

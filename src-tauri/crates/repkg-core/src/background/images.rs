use super::*;
use crate::tex_converter::{background_pixels, convert_tex, gif_frame};
use crate::tex_reader::{
    can_animate_preview, load_cropped_dxt_background, load_preview_tex_from_headers,
    read_tex_headers, MAX_STATIC_PREVIEW_PIXELS,
};
use image::codecs::gif::GifDecoder;
use image::codecs::jpeg::JpegEncoder;
use image::codecs::png::{CompressionType, FilterType as PngFilter, PngEncoder};
use image::{AnimationDecoder, ExtendedColorType, ImageEncoder, ImageReader, RgbaImage};
use std::io::BufReader;

pub const LIMIT: u64 = 64 * 1024 * 1024;
const FRAMES: usize = 120;

pub(super) struct Picture {
    pub rgba: RgbaImage,
    pub animation_digest: Option<[u64; 2]>,
    pub ext: String,
    pub original: Option<Vec<u8>>,
    pub animation: Option<Tex>,
}

pub(super) struct Cutout {
    full_w: u32,
    full_h: u32,
    offset_x: u32,
    offset_y: u32,
    width: u32,
    height: u32,
    pixels: Vec<u8>,
}

pub(super) enum Classification {
    Valid,
    Cutout(Cutout),
    Reject,
}

fn budget(w: u32, h: u32) -> io::Result<()> {
    if u64::from(w) * u64::from(h) > MAX_STATIC_PREVIEW_PIXELS {
        return Err(invalid("Background exceeds pixel budget"));
    }
    Ok(())
}

fn opaque(pixels: &RgbaImage) -> bool {
    let (w, h) = pixels.dimensions();
    let side = (w.min(h) / 32).max(1);
    let max_holes = (u64::from(w) * u64::from(h)) / 50;
    let max_edge_v = u64::from(h) / 10;
    let max_edge_h = u64::from(w) / 10;
    let max_corner = (u64::from(side) * u64::from(side)) / 10;
    let mut holes = 0u64;
    let mut edges = [0u64; 4];
    let mut corners = [0u64; 4];
    let w_usize = w as usize;
    let side_usize = side as usize;
    let right_corner = w_usize - side_usize;
    let bottom_corner = h - side;
    let last_x = w_usize - 1;
    let last_y = h - 1;
    for (y_idx, row) in pixels.as_raw().chunks_exact(w_usize * 4).enumerate() {
        let y = y_idx as u32;
        let top = y == 0;
        let bottom = y == last_y;
        let in_y_corner = y < side || y >= bottom_corner;
        let cy_offset = 2 * usize::from(y >= side);
        if !top && !bottom && !in_y_corner {
            for (x, p) in row.chunks_exact(4).enumerate() {
                if p[3] >= 245 {
                    continue;
                }
                holes += 1;
                if holes > max_holes {
                    return false;
                }
                if x == 0 {
                    edges[0] += 1;
                    if edges[0] > max_edge_v {
                        return false;
                    }
                }
                if x == last_x {
                    edges[1] += 1;
                    if edges[1] > max_edge_v {
                        return false;
                    }
                }
            }
        } else {
            for (x, p) in row.chunks_exact(4).enumerate() {
                if p[3] >= 245 {
                    continue;
                }
                holes += 1;
                if holes > max_holes {
                    return false;
                }
                if x == 0 {
                    edges[0] += 1;
                    if edges[0] > max_edge_v {
                        return false;
                    }
                }
                if x == last_x {
                    edges[1] += 1;
                    if edges[1] > max_edge_v {
                        return false;
                    }
                }
                if top {
                    edges[2] += 1;
                    if edges[2] > max_edge_h {
                        return false;
                    }
                }
                if bottom {
                    edges[3] += 1;
                    if edges[3] > max_edge_h {
                        return false;
                    }
                }
                if in_y_corner && (x < side_usize || x >= right_corner) {
                    let c = usize::from(x >= side_usize) + cy_offset;
                    corners[c] += 1;
                    if corners[c] > max_corner {
                        return false;
                    }
                }
            }
        }
    }
    true
}

fn classify_rgba(pixels: &RgbaImage) -> Classification {
    let (w, h) = pixels.dimensions();
    let side = (w.min(h) / 32).max(1);
    let max_holes = (u64::from(w) * u64::from(h)) / 50;
    let max_edge_v = u64::from(h) / 10;
    let max_edge_h = u64::from(w) / 10;
    let max_corner = (u64::from(side) * u64::from(side)) / 10;
    let mut holes = 0u64;
    let mut edges = [0u64; 4];
    let mut corners = [0u64; 4];
    let mut has_zero = false;
    let mut has_solid = false;
    let mut min_x = w;
    let mut min_y = h;
    let mut max_x = 0u32;
    let mut max_y = 0u32;
    let w_usize = w as usize;
    let side_usize = side as usize;
    let right_corner = w_usize - side_usize;
    let bottom_corner = h - side;
    let last_x = w_usize - 1;
    let last_y = h - 1;
    let raw = pixels.as_raw();
    for (y_idx, row) in raw.chunks_exact(w_usize * 4).enumerate() {
        let y = y_idx as u32;
        let top = y == 0;
        let bottom = y == last_y;
        let in_y_corner = y < side || y >= bottom_corner;
        let cy_offset = 2 * usize::from(y >= side);
        let mut row_min = w_usize;
        let mut row_max = 0usize;
        for (x, p) in row.chunks_exact(4).enumerate() {
            let a = p[3];
            if a >= 245 {
                has_solid = true;
                if x < row_min {
                    row_min = x;
                }
                row_max = x;
                continue;
            }
            if a == 0 {
                has_zero = true;
            } else {
                if x < row_min {
                    row_min = x;
                }
                row_max = x;
            }
            holes += 1;
            if x == 0 {
                edges[0] += 1;
            }
            if x == last_x {
                edges[1] += 1;
            }
            if top {
                edges[2] += 1;
            }
            if bottom {
                edges[3] += 1;
            }
            if in_y_corner && (x < side_usize || x >= right_corner) {
                corners[usize::from(x >= side_usize) + cy_offset] += 1;
            }
        }
        if row_min <= row_max {
            min_x = min_x.min(row_min as u32);
            max_x = max_x.max(row_max as u32);
            min_y = min_y.min(y);
            max_y = y;
        }
    }
    let is_opaque = holes <= max_holes
        && edges[0] <= max_edge_v
        && edges[1] <= max_edge_v
        && edges[2] <= max_edge_h
        && edges[3] <= max_edge_h
        && corners.iter().all(|&n| n <= max_corner);
    if is_opaque {
        return Classification::Valid;
    }
    if !has_zero || !has_solid || min_x > max_x || min_y > max_y {
        return Classification::Reject;
    }
    // Expand by 1 pixel on each side (clamped to bounds) so bilinear boundary samples stay in-bounds.
    let x0 = min_x.saturating_sub(1);
    let y0 = min_y.saturating_sub(1);
    let x1 = (max_x + 1).min(w - 1);
    let y1 = (max_y + 1).min(h - 1);
    let cw = x1 - x0 + 1;
    let ch = y1 - y0 + 1;
    let stride = w_usize * 4;
    let x0_bytes = x0 as usize * 4;
    let row_bytes = cw as usize * 4;
    let mut cropped = Vec::with_capacity(row_bytes * ch as usize);
    for y in y0..=y1 {
        let start = y as usize * stride + x0_bytes;
        cropped.extend_from_slice(&raw[start..start + row_bytes]);
    }
    Classification::Cutout(Cutout {
        full_w: w,
        full_h: h,
        offset_x: x0,
        offset_y: y0,
        width: cw,
        height: ch,
        pixels: cropped,
    })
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
    let format = reader.format();
    let ext = match format {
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
    let mut digest = ContentHash::new();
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
        image::load_from_memory_with_format(&bytes, format.unwrap())
            .map_err(io::Error::other)?
            .into_rgba8()
    };
    Ok(Some(Picture {
        rgba,
        animation_digest: (ext == "gif").then(|| digest.finalize()),
        ext: ext.into(),
        original: Some(bytes),
        animation: None,
    }))
}

pub(super) fn load(source: &Source) -> io::Result<Option<Picture>> {
    let mut file = BufReader::new(source.open()?);
    load_from_reader(&mut file, source, None)
}

pub(super) fn load_from_reader<R: Read + Seek>(
    reader: &mut R,
    source: &Source,
    parsed: Option<(Tex, Vec<Vec<u64>>)>,
) -> io::Result<Option<Picture>> {
    let mut input = SectionReader::new(reader, source.start, source.len)?;
    if !source.texture {
        if source.len > LIMIT {
            return Err(invalid("Background exceeds 64 MiB"));
        }
        return native(read_bytes(&mut input, source.len as usize)?);
    }
    let (header, offsets) = match parsed {
        Some(value) => value,
        None => read_tex_headers(&mut input)?,
    };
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
    if let Some(pixels) = load_cropped_dxt_background(&mut input, &header, &offsets)? {
        let rgba = RgbaImage::from_raw(w, h, pixels)
            .ok_or_else(|| invalid("Invalid background dimensions"))?;
        return Ok(Some(Picture {
            rgba,
            animation_digest: None,
            ext: "png".into(),
            original: None,
            animation: None,
        }));
    }
    let (mut tex, index) = load_preview_tex_from_headers(
        &mut input,
        header,
        offsets,
        u32::MAX,
        FRAMES,
        0,
    )?;
    if let Some(anim) = &tex.animation {
        let mut first = None;
        let mut digest = ContentHash::new();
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
            animation_digest: Some(digest.finalize()),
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

    pub fn classify(&self, want_cutout: bool) -> Classification {
        if self.ext == "gif" {
            return Classification::Valid;
        }
        if grid(&self.rgba) {
            return Classification::Reject;
        }
        if self.ext == "jpg" {
            return Classification::Valid;
        }
        if want_cutout {
            classify_rgba(&self.rgba)
        } else if opaque(&self.rgba) {
            Classification::Valid
        } else {
            Classification::Reject
        }
    }

    pub fn thumbnail(&self) -> io::Result<Vec<u8>> {
        thumbnail_rgba(&self.rgba)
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
        encode_static_ref(&self.rgba, LIMIT)
    }
}

fn rgba_to_rgb(raw: &[u8]) -> Vec<u8> {
    let mut rgb = Vec::with_capacity((raw.len() / 4) * 3);
    for p in raw.chunks_exact(4) {
        rgb.extend_from_slice(&p[..3]);
    }
    rgb
}

fn thumbnail_rgba(rgba: &RgbaImage) -> io::Result<Vec<u8>> {
    let (w, h) = rgba.dimensions();
    let scale = (640.0 / w as f64).min(360.0 / h as f64).min(1.0);
    let tw = (w as f64 * scale).round().max(1.) as u32;
    let th = (h as f64 * scale).round().max(1.) as u32;
    let rgb = if w == tw && h == th {
        rgba_to_rgb(rgba.as_raw())
    } else if w > tw && h > th {
        let raw = rgba.as_raw();
        let step_x = (w / (tw * 4)).max(1) as usize;
        let step_y = (h / (th * 4)).max(1) as usize;
        let stride = w as usize * 4;
        let mut out = Vec::with_capacity((tw * th * 3) as usize);
        for ty in 0..th {
            let y0 = (u64::from(ty) * u64::from(h) / u64::from(th)) as usize;
            let y1 = ((u64::from(ty + 1) * u64::from(h) / u64::from(th)) as usize).max(y0 + 1);
            for tx in 0..tw {
                let x0 = (u64::from(tx) * u64::from(w) / u64::from(tw)) as usize;
                let x1 =
                    ((u64::from(tx + 1) * u64::from(w) / u64::from(tw)) as usize).max(x0 + 1);
                let (mut r, mut g, mut b, mut n) = (0u32, 0u32, 0u32, 0u32);
                let mut y = y0;
                while y < y1 {
                    let row = &raw[y * stride..];
                    let mut x = x0;
                    while x < x1 {
                        let p = x * 4;
                        r += u32::from(row[p]);
                        g += u32::from(row[p + 1]);
                        b += u32::from(row[p + 2]);
                        n += 1;
                        x += step_x;
                    }
                    y += step_y;
                }
                let half = n / 2;
                out.push(((r + half) / n) as u8);
                out.push(((g + half) / n) as u8);
                out.push(((b + half) / n) as u8);
            }
        }
        out
    } else {
        let thumb = image::imageops::thumbnail(rgba, tw, th);
        rgba_to_rgb(thumb.as_raw())
    };
    let mut bytes = Vec::new();
    JpegEncoder::new_with_quality(&mut bytes, 86)
        .write_image(&rgb, tw, th, ExtendedColorType::Rgb8)
        .map_err(io::Error::other)?;
    Ok(bytes)
}

fn crop_rgba(rgba: &RgbaImage, x: u32, y: u32, cw: u32, ch: u32) -> RgbaImage {
    let raw = rgba.as_raw();
    let stride = rgba.width() as usize * 4;
    let x_bytes = x as usize * 4;
    let row_bytes = cw as usize * 4;
    let mut out = Vec::with_capacity(row_bytes * ch as usize);
    for row_idx in y..y + ch {
        let start = row_idx as usize * stride + x_bytes;
        out.extend_from_slice(&raw[start..start + row_bytes]);
    }
    RgbaImage::from_raw(cw, ch, out).expect("valid cropped rgba buffer")
}

#[inline(always)]
fn blend_pixel(dst: &mut [u8], src: [u8; 4]) {
    let sa = src[3];
    if sa == 0 {
        return;
    }
    if sa == 255 {
        dst[0] = src[0];
        dst[1] = src[1];
        dst[2] = src[2];
        dst[3] = 255;
        return;
    }
    let da = dst[3];
    if da == 255 {
        let sa16 = u16::from(sa);
        let inv = 255 - sa16;
        dst[0] = ((u16::from(src[0]) * sa16 + u16::from(dst[0]) * inv + 127) / 255) as u8;
        dst[1] = ((u16::from(src[1]) * sa16 + u16::from(dst[1]) * inv + 127) / 255) as u8;
        dst[2] = ((u16::from(src[2]) * sa16 + u16::from(dst[2]) * inv + 127) / 255) as u8;
        return;
    }
    let sa32 = u32::from(sa);
    let da32 = u32::from(da);
    let inv = 255 - sa32;
    let out_a = sa32 * 255 + da32 * inv;
    if out_a == 0 {
        return;
    }
    let s_term = sa32 * 255;
    let d_term = da32 * inv;
    let half = out_a / 2;
    dst[0] = ((u32::from(src[0]) * s_term + u32::from(dst[0]) * d_term + half) / out_a) as u8;
    dst[1] = ((u32::from(src[1]) * s_term + u32::from(dst[1]) * d_term + half) / out_a) as u8;
    dst[2] = ((u32::from(src[2]) * s_term + u32::from(dst[2]) * d_term + half) / out_a) as u8;
    dst[3] = ((out_a + 127) / 255) as u8;
}

fn blend_cutout_unscaled(dst: &mut RgbaImage, cutout: &Cutout, place_x: i64, place_y: i64) {
    let (dst_w, dst_h) = dst.dimensions();
    let off_x = place_x + i64::from(cutout.offset_x);
    let off_y = place_y + i64::from(cutout.offset_y);
    let dst_x0 = off_x.clamp(0, i64::from(dst_w)) as usize;
    let dst_y0 = off_y.clamp(0, i64::from(dst_h)) as usize;
    let dst_x1 = (off_x + i64::from(cutout.width)).clamp(0, i64::from(dst_w)) as usize;
    let dst_y1 = (off_y + i64::from(cutout.height)).clamp(0, i64::from(dst_h)) as usize;
    if dst_x0 >= dst_x1 || dst_y0 >= dst_y1 {
        return;
    }
    let src_x0 = (dst_x0 as i64 - off_x) as usize;
    let src_y0 = (dst_y0 as i64 - off_y) as usize;
    let cols = dst_x1 - dst_x0;
    let rows = dst_y1 - dst_y0;
    let src_stride = cutout.width as usize * 4;
    let dst_stride = dst_w as usize * 4;
    let dst_raw = dst.as_mut();
    for r in 0..rows {
        let s_start = (src_y0 + r) * src_stride + src_x0 * 4;
        let d_start = (dst_y0 + r) * dst_stride + dst_x0 * 4;
        let src_row = &cutout.pixels[s_start..s_start + cols * 4];
        let dst_row = &mut dst_raw[d_start..d_start + cols * 4];
        for (d, s) in dst_row.chunks_exact_mut(4).zip(src_row.chunks_exact(4)) {
            blend_pixel(d, [s[0], s[1], s[2], s[3]]);
        }
    }
}

fn blend_cutout_scaled(
    dst: &mut RgbaImage,
    cutout: &Cutout,
    place_x: i64,
    place_y: i64,
    scaled_w: u32,
    scaled_h: u32,
) {
    let (dst_w, dst_h) = dst.dimensions();
    let step_x = cutout.full_w as f64 / scaled_w as f64;
    let step_y = cutout.full_h as f64 / scaled_h as f64;
    let max_fx = (cutout.full_w - 1) as f64;
    let max_fy = (cutout.full_h - 1) as f64;
    let cut_x_end = cutout.offset_x + cutout.width;
    let cut_y_end = cutout.offset_y + cutout.height;

    let sx_start = (-place_x).max(0) as u32;
    let sx_end = (i64::from(dst_w) - place_x).clamp(0, i64::from(scaled_w)) as u32;
    if sx_start >= sx_end {
        return;
    }
    let mut x_map: Vec<(usize, usize, usize, u32)> = Vec::new();
    for sx_i in sx_start..sx_end {
        let fx = ((sx_i as f64 + 0.5) * step_x - 0.5).clamp(0.0, max_fx);
        let x0 = fx.floor() as u32;
        let x1 = (x0 + 1).min(cutout.full_w - 1);
        if x0 < cutout.offset_x || x1 >= cut_x_end {
            continue;
        }
        let wx = ((fx - x0 as f64) * 128.0).round() as u32;
        let d_off = (place_x + i64::from(sx_i)) as usize * 4;
        let s0 = (x0 - cutout.offset_x) as usize * 4;
        let s1 = (x1 - cutout.offset_x) as usize * 4;
        x_map.push((d_off, s0, s1, wx));
    }
    if x_map.is_empty() {
        return;
    }

    let sy_start = (-place_y).max(0) as u32;
    let sy_end = (i64::from(dst_h) - place_y).clamp(0, i64::from(scaled_h)) as u32;
    if sy_start >= sy_end {
        return;
    }
    let src_stride = cutout.width as usize * 4;
    let dst_stride = dst_w as usize * 4;
    let mut y_rows: Vec<(usize, usize, usize, u32)> = Vec::new();
    for sy_i in sy_start..sy_end {
        let fy = ((sy_i as f64 + 0.5) * step_y - 0.5).clamp(0.0, max_fy);
        let y0 = fy.floor() as u32;
        let y1 = (y0 + 1).min(cutout.full_h - 1);
        if y0 < cutout.offset_y || y1 >= cut_y_end {
            continue;
        }
        let wy = ((fy - y0 as f64) * 128.0).round() as u32;
        let dst_y = (place_y + i64::from(sy_i)) as usize;
        let r0_start = (y0 - cutout.offset_y) as usize * src_stride;
        let r1_start = (y1 - cutout.offset_y) as usize * src_stride;
        y_rows.push((dst_y, r0_start, r1_start, wy));
    }
    if y_rows.is_empty() {
        return;
    }

    let blend_band = |dst_band: &mut [u8], base_y: usize, rows: &[(usize, usize, usize, u32)]| {
        for &(dst_y, r0_start, r1_start, wy) in rows {
            let wy0 = 128 - wy;
            let wy1 = wy;
            let row0 = &cutout.pixels[r0_start..r0_start + src_stride];
            let row1 = &cutout.pixels[r1_start..r1_start + src_stride];
            let local_y = dst_y - base_y;
            let dst_row = &mut dst_band[local_y * dst_stride..(local_y + 1) * dst_stride];
            for &(d_off, s0, s1, wx) in &x_map {
                let p00 = &row0[s0..s0 + 4];
                let p10 = &row0[s1..s1 + 4];
                let p01 = &row1[s0..s0 + 4];
                let p11 = &row1[s1..s1 + 4];
                let (a00, a10, a01, a11) = (p00[3], p10[3], p01[3], p11[3]);
                if (a00 | a10 | a01 | a11) == 0 {
                    continue;
                }
                let wx0 = 128 - wx;
                let w00 = wx0 * wy0;
                let w10 = wx * wy0;
                let w01 = wx0 * wy1;
                let w11 = wx * wy1;
                let d = &mut dst_row[d_off..d_off + 4];
                if (a00 & a10 & a01 & a11) == 255 {
                    d[0] = ((u32::from(p00[0]) * w00
                        + u32::from(p10[0]) * w10
                        + u32::from(p01[0]) * w01
                        + u32::from(p11[0]) * w11
                        + 8192)
                        >> 14) as u8;
                    d[1] = ((u32::from(p00[1]) * w00
                        + u32::from(p10[1]) * w10
                        + u32::from(p01[1]) * w01
                        + u32::from(p11[1]) * w11
                        + 8192)
                        >> 14) as u8;
                    d[2] = ((u32::from(p00[2]) * w00
                        + u32::from(p10[2]) * w10
                        + u32::from(p01[2]) * w01
                        + u32::from(p11[2]) * w11
                        + 8192)
                        >> 14) as u8;
                    d[3] = 255;
                } else {
                    let pa00 = u32::from(a00) * w00;
                    let pa10 = u32::from(a10) * w10;
                    let pa01 = u32::from(a01) * w01;
                    let pa11 = u32::from(a11) * w11;
                    let sa = (pa00 + pa10 + pa01 + pa11 + 8192) >> 14;
                    if sa == 0 {
                        continue;
                    }
                    let pm_r = (u32::from(p00[0]) * pa00
                        + u32::from(p10[0]) * pa10
                        + u32::from(p01[0]) * pa01
                        + u32::from(p11[0]) * pa11
                        + 8192)
                        >> 14;
                    let pm_g = (u32::from(p00[1]) * pa00
                        + u32::from(p10[1]) * pa10
                        + u32::from(p01[1]) * pa01
                        + u32::from(p11[1]) * pa11
                        + 8192)
                        >> 14;
                    let pm_b = (u32::from(p00[2]) * pa00
                        + u32::from(p10[2]) * pa10
                        + u32::from(p01[2]) * pa01
                        + u32::from(p11[2]) * pa11
                        + 8192)
                        >> 14;
                    if d[3] == 255 {
                        let inv = 255 - sa;
                        d[0] = ((pm_r + u32::from(d[0]) * inv + 127) / 255).min(255) as u8;
                        d[1] = ((pm_g + u32::from(d[1]) * inv + 127) / 255).min(255) as u8;
                        d[2] = ((pm_b + u32::from(d[2]) * inv + 127) / 255).min(255) as u8;
                    } else {
                        let half = sa / 2;
                        let sr = ((pm_r + half) / sa).min(255) as u8;
                        let sg = ((pm_g + half) / sa).min(255) as u8;
                        let sb = ((pm_b + half) / sa).min(255) as u8;
                        blend_pixel(d, [sr, sg, sb, sa as u8]);
                    }
                }
            }
        }
    };

    let dst_raw = dst.as_mut();
    let threads = std::thread::available_parallelism()
        .map_or(1, usize::from)
        .min(MAX_SCAN_WORKERS);
    if threads <= 1 || y_rows.len() * x_map.len() < 262_144 {
        blend_band(dst_raw, 0, &y_rows);
    } else {
        let first_y = y_rows[0].0;
        let last_y = y_rows.last().unwrap().0 + 1;
        let active_dst = &mut dst_raw[first_y * dst_stride..last_y * dst_stride];
        let chunk_rows = y_rows.len().div_ceil(threads);
        std::thread::scope(|scope| {
            let mut rem_dst = active_dst;
            let mut cur_y = first_y;
            let mut offset = 0;
            while offset < y_rows.len() {
                let end = (offset + chunk_rows).min(y_rows.len());
                let rows_slice = &y_rows[offset..end];
                let slice_end_y = rows_slice.last().unwrap().0 + 1;
                let byte_len = (slice_end_y - cur_y) * dst_stride;
                let (band, rest) = rem_dst.split_at_mut(byte_len);
                let band_base_y = cur_y;
                scope.spawn(move || blend_band(band, band_base_y, rows_slice));
                rem_dst = rest;
                cur_y = slice_end_y;
                offset = end;
            }
        });
    }
}

pub(super) struct Canvas {
    rgba: RgbaImage,
    base_dims: (u32, u32),
    crop: Option<(u32, u32, u32, u32)>,
    cropped: bool,
    source: Source,
    center: (f64, f64),
    size: (f64, f64),
    parts: usize,
}

impl Canvas {
    pub fn new(layout: &BackgroundLayer, base: Picture, source: Source) -> Self {
        let base_dims = base.rgba.dimensions();
        // Remove overscan used for parallax when the base covers the whole viewport.
        let crop = layout.viewport.and_then(|(vw, vh)| {
            let (w, h) = base_dims;
            let sx = w as f64 / layout.size.0;
            let sy = h as f64 / layout.size.1;
            let x = (w as f64 / 2. - layout.center.0 * sx).round();
            let y = (h as f64 / 2. + (layout.center.1 - vh) * sy).round();
            let cw = (vw * sx).round();
            let ch = (vh * sy).round();
            if x >= 0.
                && y >= 0.
                && x + cw <= w as f64
                && y + ch <= h as f64
                && large(cw as u32, ch as u32)
                && (cw as u32, ch as u32) != (w, h)
            {
                Some((x as u32, y as u32, cw as u32, ch as u32))
            } else {
                None
            }
        });
        Self {
            rgba: base.rgba,
            base_dims,
            crop,
            cropped: false,
            source,
            center: layout.center,
            size: layout.size,
            parts: 0,
        }
    }

    pub fn overlay(&mut self, layer: &BackgroundLayer, cutout: &Cutout) {
        // Only combine transparent cutouts authored on the same full-size canvas.
        if (cutout.full_w, cutout.full_h) != self.base_dims {
            return;
        }
        let sx = layer.size.0 / self.size.0;
        let sy = layer.size.1 / self.size.1;
        let dx = (layer.center.0 - self.center.0) / self.size.0;
        let dy = (self.center.1 - layer.center.1) / self.size.1;
        if !(0.9..=1.1).contains(&sx)
            || !(0.9..=1.1).contains(&sy)
            || dx.abs() > 0.1
            || dy.abs() > 0.1
        {
            return;
        }
        if !self.cropped {
            self.cropped = true;
            if let Some((cx, cy, cw, ch)) = self.crop {
                self.rgba = crop_rgba(&self.rgba, cx, cy, cw, ch);
            }
        }
        let (orig_w, orig_h) = self.base_dims;
        let (crop_x, crop_y) = self.crop.map_or((0, 0), |(x, y, _, _)| (x, y));
        let place_x = ((dx + (1. - sx) / 2.) * orig_w as f64).round() as i64 - i64::from(crop_x);
        let place_y = ((dy + (1. - sy) / 2.) * orig_h as f64).round() as i64 - i64::from(crop_y);
        let scaled_w = (orig_w as f64 * sx).round() as u32;
        let scaled_h = (orig_h as f64 * sy).round() as u32;
        if scaled_w == 0 || scaled_h == 0 {
            return;
        }
        if scaled_w == orig_w && scaled_h == orig_h {
            blend_cutout_unscaled(&mut self.rgba, cutout, place_x, place_y);
        } else {
            blend_cutout_scaled(&mut self.rgba, cutout, place_x, place_y, scaled_w, scaled_h);
        }
        self.parts += 1;
    }

    pub fn finish_rgba(self) -> Option<RgbaImage> {
        (self.parts >= 2).then_some(self.rgba)
    }

    pub fn finish(self) -> io::Result<Option<Candidate>> {
        if self.parts < 2 {
            return Ok(None);
        }
        let (width, height) = self.rgba.dimensions();
        let thumbnail = thumbnail_rgba(&self.rgba)?;
        let mut hash = ContentHash::new();
        hash.update(&width.to_le_bytes());
        hash.update(&height.to_le_bytes());
        hash.update(self.rgba.as_raw());
        let digest = hash.finalize();
        let size = self.source.len.min(u64::from(width) * u64::from(height) * 4);
        Ok(Some(Candidate {
            name: "scene.png".into(),
            width,
            height,
            thumbnail,
            size,
            extension: "png".into(),
            source: self.source,
            rank: 0,
            digest,
            composite: Some(self.rgba),
        }))
    }
}

pub(super) fn encode_static_ref(pixels: &RgbaImage, limit: u64) -> io::Result<(String, Vec<u8>)> {
    let (w, h) = pixels.dimensions();
    let raw = pixels.as_raw();
    let is_opaque = raw.chunks_exact(4).all(|p| p[3] == 255);
    let mut png = Vec::new();
    let encoder = PngEncoder::new_with_quality(&mut png, CompressionType::Fast, PngFilter::Sub);
    if is_opaque {
        let rgb = rgba_to_rgb(raw);
        encoder
            .write_image(&rgb, w, h, ExtendedColorType::Rgb8)
            .map_err(io::Error::other)?;
        if png.len() as u64 <= limit {
            return Ok(("png".into(), png));
        }
        drop(png);
        let mut jpeg = Vec::new();
        JpegEncoder::new_with_quality(&mut jpeg, 92)
            .write_image(&rgb, w, h, ExtendedColorType::Rgb8)
            .map_err(io::Error::other)?;
        if jpeg.len() as u64 > limit {
            return Err(invalid("Background exceeds 64 MiB"));
        }
        Ok(("jpg".into(), jpeg))
    } else {
        encoder
            .write_image(raw, w, h, ExtendedColorType::Rgba8)
            .map_err(io::Error::other)?;
        if png.len() as u64 <= limit {
            return Ok(("png".into(), png));
        }
        drop(png);
        let rgb = rgba_to_rgb(raw);
        let mut jpeg = Vec::new();
        JpegEncoder::new_with_quality(&mut jpeg, 92)
            .write_image(&rgb, w, h, ExtendedColorType::Rgb8)
            .map_err(io::Error::other)?;
        if jpeg.len() as u64 > limit {
            return Err(invalid("Background exceeds 64 MiB"));
        }
        Ok(("jpg".into(), jpeg))
    }
}

#[test]
fn background_png_falls_back_to_jpeg_above_limit() {
    let pixels = RgbaImage::from_fn(640, 360, |x, y| {
        image::Rgba([(x * y) as u8, (x ^ y) as u8, (x + y) as u8, 255])
    });
    let (_, png) = encode_static_ref(&pixels, LIMIT).unwrap();
    let (ext, jpg) = encode_static_ref(&pixels, png.len() as u64 - 1).unwrap();
    assert_eq!(ext, "jpg");
    assert_eq!(image::load_from_memory(&jpg).unwrap().width(), 640);
    assert!(encode_static_ref(&pixels, 1).is_err());
}

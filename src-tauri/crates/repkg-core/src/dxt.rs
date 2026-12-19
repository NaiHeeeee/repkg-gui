// Ported from RePKG's DXT.cs (Xalcon, 2011), based on LibSquish.
// See THIRD-PARTY-NOTICES.txt for the copyright and MIT license notices.

use super::binary::invalid;
use super::tex_types::{pixel_bytes, DxtFlags};
use std::io;

fn rgb565(value: u16) -> [u8; 4] {
    let r = (value >> 11) as u8;
    let g = ((value >> 5) & 63) as u8;
    let b = (value & 31) as u8;
    [
        (r << 3) | (r >> 2),
        (g << 2) | (g >> 4),
        (b << 3) | (b >> 2),
        255,
    ]
}

fn alpha_dxt5(bytes: &[u8]) -> [u8; 8] {
    let (a, b) = (u16::from(bytes[0]), u16::from(bytes[1]));
    let mut codes = [bytes[0], bytes[1], 0, 0, 0, 0, 0, 255];
    let steps = if a <= b { 5 } else { 7 };
    for step in 1..steps {
        codes[(step + 1) as usize] = (((steps - step) * a + step * b) / steps) as u8;
    }
    codes
}

pub fn decode(bytes: &[u8], width: u32, height: u32, format: DxtFlags) -> io::Result<Vec<u8>> {
    decode_region(bytes, width, height, width, height, format)
}

pub fn decode_region(
    bytes: &[u8],
    width: u32,
    height: u32,
    out_width: u32,
    out_height: u32,
    format: DxtFlags,
) -> io::Result<Vec<u8>> {
    if out_width > width || out_height > height {
        return Err(invalid("DXT crop exceeds texture dimensions"));
    }
    let output_len = pixel_bytes(out_width, out_height, 4)?;
    let blocks_wide = width.div_ceil(4) as usize;
    let blocks_high = height.div_ceil(4) as usize;
    let block_size = if format == DxtFlags::Dxt1 { 8 } else { 16 };
    let expected = blocks_wide
        .checked_mul(blocks_high)
        .and_then(|n| n.checked_mul(block_size))
        .ok_or_else(|| invalid("Invalid DXT dimensions"))?;
    if bytes.len() != expected {
        return Err(invalid("Invalid DXT byte count"));
    }
    let mut output = vec![0u8; output_len];
    let out_blocks_x = out_width.div_ceil(4) as usize;
    let out_blocks_y = out_height.div_ceil(4) as usize;
    let out_w = out_width as usize;
    let out_h = out_height as usize;
    let row_stride = out_w * 4;
    for by in 0..out_blocks_y {
        let py = by * 4;
        let rows = (out_h - py).min(4);
        let block_row = by * blocks_wide;
        for bx in 0..out_blocks_x {
            let start = (block_row + bx) * block_size;
            let block = &bytes[start..start + block_size];
            if format != DxtFlags::Dxt1 && block == [0; 16] {
                continue;
            }
            let color = &block[block_size - 8..];
            let a = u16::from_le_bytes([color[0], color[1]]);
            let b = u16::from_le_bytes([color[2], color[3]]);
            let transparent = format == DxtFlags::Dxt1 && a <= b;
            let mut colors = [rgb565(a), rgb565(b), [0, 0, 0, 255], [0, 0, 0, 0]];
            for channel in 0..3 {
                let (c0, c1) = (u16::from(colors[0][channel]), u16::from(colors[1][channel]));
                if transparent {
                    colors[2][channel] = ((c0 + c1) / 2) as u8;
                } else {
                    colors[2][channel] = ((2 * c0 + c1) / 3) as u8;
                    colors[3][channel] = ((c0 + 2 * c1) / 3) as u8;
                    colors[3][3] = 255;
                }
            }
            let color_indices = u32::from_le_bytes(color[4..8].try_into().unwrap());
            let (alpha_codes, alpha_indices) = if format == DxtFlags::Dxt5 {
                (
                    alpha_dxt5(block),
                    u64::from_le_bytes(block[..8].try_into().unwrap()) >> 16,
                )
            } else {
                ([0; 8], 0)
            };
            let px = bx * 4;
            let cols = (out_w - px).min(4);
            let mut row_start = py * row_stride + px * 4;
            if cols == 4 && rows == 4 {
                for dy in 0..4 {
                    let row = &mut output[row_start..row_start + 16];
                    let base = dy * 4;
                    for dx in 0..4 {
                        let pixel = base + dx;
                        let mut rgba = colors[((color_indices >> (pixel * 2)) & 3) as usize];
                        match format {
                            DxtFlags::Dxt1 => {}
                            DxtFlags::Dxt3 => {
                                rgba[3] = ((block[pixel >> 1] >> ((pixel & 1) * 4)) & 15) * 17
                            }
                            DxtFlags::Dxt5 => {
                                rgba[3] =
                                    alpha_codes[((alpha_indices >> (pixel * 3)) & 7) as usize]
                            }
                        }
                        row[dx * 4..dx * 4 + 4].copy_from_slice(&rgba);
                    }
                    row_start += row_stride;
                }
            } else {
                for dy in 0..rows {
                    let row = &mut output[row_start..row_start + cols * 4];
                    let base = dy * 4;
                    for dx in 0..cols {
                        let pixel = base + dx;
                        let mut rgba = colors[((color_indices >> (pixel * 2)) & 3) as usize];
                        match format {
                            DxtFlags::Dxt1 => {}
                            DxtFlags::Dxt3 => {
                                rgba[3] = ((block[pixel >> 1] >> ((pixel & 1) * 4)) & 15) * 17
                            }
                            DxtFlags::Dxt5 => {
                                rgba[3] =
                                    alpha_codes[((alpha_indices >> (pixel * 3)) & 7) as usize]
                            }
                        }
                        row[dx * 4..dx * 4 + 4].copy_from_slice(&rgba);
                    }
                    row_start += row_stride;
                }
            }
        }
    }
    Ok(output)
}

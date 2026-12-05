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
    let output_len = pixel_bytes(width, height, 4)?;
    let blocks_wide = width.div_ceil(4) as usize;
    let blocks_high = height.div_ceil(4) as usize;
    let block_size = if format == DxtFlags::Dxt1 { 8 } else { 16 };
    if bytes.len() != blocks_wide * blocks_high * block_size {
        return Err(invalid("Invalid DXT byte count"));
    }
    let mut output = vec![0; output_len];
    for (index, block) in bytes.chunks_exact(block_size).enumerate() {
        let color = &block[block_size - 8..];
        let a = u16::from_le_bytes([color[0], color[1]]);
        let b = u16::from_le_bytes([color[2], color[3]]);
        let transparent = format == DxtFlags::Dxt1 && a <= b;
        let mut colors = [rgb565(a), rgb565(b), [0, 0, 0, 255], [0, 0, 0, 0]];
        for channel in 0..3 {
            let (a, b) = (u16::from(colors[0][channel]), u16::from(colors[1][channel]));
            if transparent {
                colors[2][channel] = ((a + b) / 2) as u8;
            } else {
                colors[2][channel] = ((2 * a + b) / 3) as u8;
                colors[3][channel] = ((a + 2 * b) / 3) as u8;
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
        for pixel in 0..16 {
            let x = index % blocks_wide * 4 + pixel % 4;
            let y = index / blocks_wide * 4 + pixel / 4;
            if x >= width as usize || y >= height as usize {
                continue;
            }
            let mut rgba = colors[((color_indices >> (pixel * 2)) & 3) as usize];
            match format {
                DxtFlags::Dxt1 => {}
                DxtFlags::Dxt3 => rgba[3] = (block[pixel / 2] >> (pixel % 2 * 4) & 15) * 17,
                DxtFlags::Dxt5 => {
                    rgba[3] = alpha_codes[((alpha_indices >> (pixel * 3)) & 7) as usize]
                }
            }
            let start = (y * width as usize + x) * 4;
            output[start..start + 4].copy_from_slice(&rgba);
        }
    }
    Ok(output)
}

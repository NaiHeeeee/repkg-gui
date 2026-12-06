use super::binary::invalid;
use std::io;

pub const MAXIMUM_FRAME_COUNT: usize = 100_000;
pub const MAXIMUM_IMAGE_COUNT: usize = 100;
pub const MAXIMUM_MIPMAP_COUNT: usize = 32;
pub const MAXIMUM_MIPMAP_BYTE_COUNT: usize = 250_000_000;
pub(crate) const MAXIMUM_MIPMAP_STORED_LENGTH: usize = i32::MAX as usize;
pub(crate) const MAXIMUM_CONDITION_JSON_LENGTH: usize = 1024 * 1024;

#[repr(i32)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TexFormat {
    Rgba8888 = 0,
    Rgb888 = 1,
    Etc2Rgb8 = 3,
    Dxt5 = 4,
    Etc2Rgba8 = 5,
    Dxt3 = 6,
    Dxt1 = 7,
    Rg88 = 8,
    R8 = 9,
    Dxt1a = 12,
}

impl TryFrom<i32> for TexFormat {
    type Error = io::Error;

    fn try_from(value: i32) -> io::Result<Self> {
        match value {
            0 => Ok(Self::Rgba8888),
            1 => Ok(Self::Rgb888),
            3 => Ok(Self::Etc2Rgb8),
            4 => Ok(Self::Dxt5),
            5 => Ok(Self::Etc2Rgba8),
            6 => Ok(Self::Dxt3),
            7 => Ok(Self::Dxt1),
            8 => Ok(Self::Rg88),
            9 => Ok(Self::R8),
            12 => Ok(Self::Dxt1a),
            _ => Err(invalid(format!("Unknown TEX format {value}"))),
        }
    }
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct TexFlags(pub u32);

impl TexFlags {
    pub const NONE: Self = Self(0);
    pub const NO_INTERPOLATION: Self = Self(1);
    pub const CLAMP_UVS: Self = Self(2);
    pub const IS_GIF: Self = Self(4);
    pub const UNKNOWN_3: Self = Self(8);
    pub const UNKNOWN_4: Self = Self(16);
    pub const IS_VIDEO_TEXTURE: Self = Self(32);
    pub const UNKNOWN_6: Self = Self(64);
    pub const UNKNOWN_7: Self = Self(128);

    pub fn contains(self, flag: Self) -> bool {
        self.0 & flag.0 == flag.0
    }
}

#[repr(i32)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FreeImageFormat {
    Unknown = -1,
    Bmp = 0,
    Ico = 1,
    Jpeg = 2,
    Jng = 3,
    Koala = 4,
    Lbm = 5,
    Mng = 6,
    Pbm = 7,
    PbmRaw = 8,
    Pcd = 9,
    Pcx = 10,
    Pgm = 11,
    PgmRaw = 12,
    Png = 13,
    Ppm = 14,
    PpmRaw = 15,
    Ras = 16,
    Targa = 17,
    Tiff = 18,
    Wbmp = 19,
    Psd = 20,
    Cut = 21,
    Xbm = 22,
    Xpm = 23,
    Dds = 24,
    Gif = 25,
    Hdr = 26,
    FaxG3 = 27,
    Sgi = 28,
    Exr = 29,
    J2k = 30,
    Jp2 = 31,
    Pfm = 32,
    Pict = 33,
    Raw = 34,
    Mp4 = 35,
}

impl FreeImageFormat {
    pub const IFF: Self = Self::Lbm;
    const FORMATS: [Self; 36] = [
        Self::Bmp,
        Self::Ico,
        Self::Jpeg,
        Self::Jng,
        Self::Koala,
        Self::Lbm,
        Self::Mng,
        Self::Pbm,
        Self::PbmRaw,
        Self::Pcd,
        Self::Pcx,
        Self::Pgm,
        Self::PgmRaw,
        Self::Png,
        Self::Ppm,
        Self::PpmRaw,
        Self::Ras,
        Self::Targa,
        Self::Tiff,
        Self::Wbmp,
        Self::Psd,
        Self::Cut,
        Self::Xbm,
        Self::Xpm,
        Self::Dds,
        Self::Gif,
        Self::Hdr,
        Self::FaxG3,
        Self::Sgi,
        Self::Exr,
        Self::J2k,
        Self::Jp2,
        Self::Pfm,
        Self::Pict,
        Self::Raw,
        Self::Mp4,
    ];

    pub fn extension(self) -> Option<&'static str> {
        const EXTENSIONS: [&str; 36] = [
            "bmp", "ico", "jpg", "jng", "koa", "lbm", "mng", "pbm", "pbm", "pcd", "pcx", "pgm",
            "pgm", "png", "ppm", "ppm", "ras", "tga", "tif", "wbmp", "psd", "cut", "xbm", "xpm",
            "dds", "gif", "hdr", "g3", "sgi", "exr", "j2k", "jp2", "pfm", "pict", "raw", "mp4",
        ];
        EXTENSIONS.get(self as usize).copied()
    }
}

impl TryFrom<i32> for FreeImageFormat {
    type Error = io::Error;

    fn try_from(value: i32) -> io::Result<Self> {
        if value == -1 {
            return Ok(Self::Unknown);
        }
        Self::FORMATS
            .get(value as usize)
            .copied()
            .ok_or_else(|| invalid(format!("Unknown embedded image format {value}")))
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Etc2Format {
    Rgb8,
    Rgba8,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MipmapFormat {
    Rgba8888,
    Rgb888,
    R8,
    Rg88,
    Dxt(DxtFlags),
    Etc2(Etc2Format),
    Image(FreeImageFormat),
    Mp4,
}

impl MipmapFormat {
    pub fn from_tex(format: TexFormat, embedded: FreeImageFormat) -> Self {
        match embedded {
            FreeImageFormat::Unknown => match format {
                TexFormat::Rgba8888 => Self::Rgba8888,
                TexFormat::Rgb888 => Self::Rgb888,
                TexFormat::R8 => Self::R8,
                TexFormat::Rg88 => Self::Rg88,
                TexFormat::Dxt1 | TexFormat::Dxt1a => Self::Dxt(DxtFlags::Dxt1),
                TexFormat::Dxt3 => Self::Dxt(DxtFlags::Dxt3),
                TexFormat::Dxt5 => Self::Dxt(DxtFlags::Dxt5),
                TexFormat::Etc2Rgb8 => Self::Etc2(Etc2Format::Rgb8),
                TexFormat::Etc2Rgba8 => Self::Etc2(Etc2Format::Rgba8),
            },
            FreeImageFormat::Mp4 => Self::Mp4,
            image => Self::Image(image),
        }
    }

    pub fn is_image(self) -> bool {
        matches!(self, Self::Image(_))
    }
}

#[repr(u8)]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DxtFlags {
    Dxt1 = 1,
    Dxt3 = 2,
    Dxt5 = 4,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TexImageContainerVersion {
    V1,
    V2,
    V3,
    V4,
}

impl TexImageContainerVersion {
    pub fn magic(self) -> &'static str {
        match self {
            Self::V1 => "TEXB0001",
            Self::V2 => "TEXB0002",
            Self::V3 => "TEXB0003",
            Self::V4 => "TEXB0004",
        }
    }
}

#[derive(Debug)]
pub struct TexHeader {
    pub format: TexFormat,
    pub flags: TexFlags,
    pub texture_width: u32,
    pub texture_height: u32,
    pub image_width: u32,
    pub image_height: u32,
    pub unknown: u32,
}

#[derive(Debug)]
pub struct Tex {
    pub header: TexHeader,
    pub version: TexImageContainerVersion,
    pub image_format: FreeImageFormat,
    pub images: Vec<TexImage>,
    pub animation: Option<TexFrameInfoContainer>,
}

#[derive(Debug)]
pub struct TexImage {
    pub mipmaps: Vec<TexMipmap>,
}

#[derive(Debug)]
pub struct TexMipmap {
    pub width: u32,
    pub height: u32,
    pub format: MipmapFormat,
    pub lz4: bool,
    pub decompressed_length: usize,
    pub stored_length: usize,
    pub condition_json: Option<String>,
    pub bytes: Option<Vec<u8>>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FrameVersion {
    V1,
    V2,
    V3,
}

impl FrameVersion {
    pub fn magic(self) -> &'static str {
        match self {
            Self::V1 => "TEXS0001",
            Self::V2 => "TEXS0002",
            Self::V3 => "TEXS0003",
        }
    }
}

#[derive(Debug)]
pub struct TexFrameInfoContainer {
    pub version: FrameVersion,
    pub width: u32,
    pub height: u32,
    pub frames: Vec<TexFrameInfo>,
}

#[derive(Debug)]
pub struct TexFrameInfo {
    pub image_id: usize,
    pub time: f32,
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub width_y: f32,
    pub height_x: f32,
    pub height: f32,
}

pub fn pixel_bytes(width: u32, height: u32, channels: usize) -> io::Result<usize> {
    (width as usize)
        .checked_mul(height as usize)
        .and_then(|pixels| pixels.checked_mul(channels))
        .filter(|&size| size > 0 && size <= MAXIMUM_MIPMAP_BYTE_COUNT)
        .ok_or_else(|| invalid("Invalid or oversized TEX dimensions"))
}

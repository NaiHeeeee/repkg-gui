use super::info::{inspect_package, inspect_tex};
use super::package::{write_package, Package, PackageEntry};
use super::tex_reader::{read_tex, DecompressMode};
use super::tex_types::*;
use super::tex_writer::{compress_mipmap, write_tex};
use super::*;
use image::AnimationDecoder;

fn texture(version: TexImageContainerVersion, format: TexFormat, bytes: &[u8]) -> Tex {
    Tex {
        header: TexHeader {
            format,
            flags: TexFlags::NONE,
            texture_width: 4,
            texture_height: 4,
            image_width: 3,
            image_height: 2,
            unknown: 7,
        },
        version,
        image_format: FreeImageFormat::Unknown,
        images: vec![TexImage {
            mipmaps: vec![TexMipmap {
                width: 4,
                height: 4,
                format: MipmapFormat::from_tex(format, FreeImageFormat::Unknown),
                lz4: false,
                decompressed_length: 0,
                stored_length: bytes.len(),
                condition_json: None,
                bytes: Some(bytes.to_vec()),
            }],
        }],
        animation: None,
    }
}

fn serialized(tex: &Tex) -> Vec<u8> {
    let mut bytes = Vec::new();
    write_tex(&mut bytes, tex).unwrap();
    bytes
}

fn package(path: &Path, entries: Vec<PackageEntry>) {
    write_package(
        &mut File::create(path).unwrap(),
        &mut Package {
            magic: "PKGV0001".into(),
            entries,
            data_start: 0,
        },
    )
    .unwrap();
}

fn request(input: &Path, output: &Path) -> ExtractRequest {
    ExtractRequest {
        input: input.to_owned(),
        output: output.to_owned(),
        filter: FilterMode::All,
        no_tex_convert: false,
        keep_raw_tex: false,
        write_tex_json: false,
        overwrite: false,
    }
}

#[test]
fn package_round_trip_supports_metadata_only_and_rejects_invalid_offsets() {
    let mut package = Package {
        magic: "PKGV0001".into(),
        entries: vec![
            PackageEntry::new("壁紙/first.TEX".into(), vec![1, 2, 3]),
            PackageEntry::new("second.json".into(), vec![4, 5]),
        ],
        data_start: 0,
    };
    let mut bytes = Vec::new();
    write_package(&mut bytes, &mut package).unwrap();
    assert_eq!(package.entries[1].offset, 3);
    assert_eq!(package.entries[1].length, 2);
    let parsed = read_package(&mut Cursor::new(&bytes), true).unwrap();
    assert_eq!(parsed.magic, package.magic);
    assert_eq!(parsed.data_start, package.data_start);
    assert_eq!(parsed.entries[0].path, "壁紙/first.TEX");
    assert_eq!(parsed.entries[0].kind, EntryType::Tex);
    assert_eq!(
        parsed.entries[0].bytes.as_deref(),
        Some([1, 2, 3].as_slice())
    );
    assert_eq!(parsed.entries[1].bytes.as_deref(), Some([4, 5].as_slice()));
    let metadata = read_package(&mut Cursor::new(&bytes), false).unwrap();
    assert!(metadata.entries.iter().all(|entry| entry.bytes.is_none()));
    bytes.pop();
    assert!(read_package(&mut Cursor::new(bytes), false).is_err());
}

#[test]
fn texture_round_trips_v1_to_v3_and_each_frame_container() {
    for (version, frame_version) in [
        (TexImageContainerVersion::V1, FrameVersion::V1),
        (TexImageContainerVersion::V2, FrameVersion::V2),
        (TexImageContainerVersion::V3, FrameVersion::V3),
    ] {
        let mut tex = texture(version, TexFormat::R8, &[90; 16]);
        tex.header.flags = TexFlags::IS_GIF;
        tex.animation = Some(TexFrameInfoContainer {
            version: frame_version,
            width: 2,
            height: 1,
            frames: vec![TexFrameInfo {
                image_id: 0,
                time: 0.25,
                x: 1.0,
                y: 2.0,
                width: 2.0,
                width_y: 0.0,
                height_x: 0.0,
                height: 1.0,
            }],
        });
        let bytes = serialized(&tex);
        let parsed = read_tex(&mut Cursor::new(&bytes), true, DecompressMode::None).unwrap();
        assert_eq!(parsed.version, version);
        assert_eq!(parsed.header.unknown, 7);
        let animation = parsed.animation.as_ref().unwrap();
        assert_eq!(animation.version, frame_version);
        assert_eq!((animation.width, animation.height), (2, 1));
        assert_eq!(animation.frames[0].time, 0.25);
        assert_eq!(animation.frames[0].x, 1.0);
        assert_eq!(serialized(&parsed), bytes);
    }
}

#[test]
fn lz4_modes_distinguish_first_all_and_unloaded_mipmaps() {
    let mut tex = texture(TexImageContainerVersion::V2, TexFormat::R8, &[17; 16]);
    let mut second = texture(TexImageContainerVersion::V2, TexFormat::R8, &[42; 16]);
    tex.images[0].mipmaps.append(&mut second.images[0].mipmaps);
    for mipmap in &mut tex.images[0].mipmaps {
        compress_mipmap(mipmap).unwrap();
        assert!(compress_mipmap(mipmap).is_err());
    }
    let bytes = serialized(&tex);
    for (load, mode, expected_lz4) in [
        (true, DecompressMode::All, [false, false]),
        (true, DecompressMode::First, [false, true]),
        (true, DecompressMode::None, [true, true]),
        (false, DecompressMode::All, [true, true]),
    ] {
        let parsed = read_tex(&mut Cursor::new(&bytes), load, mode).unwrap();
        for (index, mipmap) in parsed.images[0].mipmaps.iter().enumerate() {
            assert_eq!(mipmap.lz4, expected_lz4[index]);
            assert_eq!(mipmap.bytes.is_some(), load);
            if !mipmap.lz4 {
                assert_eq!(
                    mipmap.bytes.as_deref(),
                    Some([[17; 16], [42; 16]][index].as_slice())
                );
            }
        }
    }
    let conversion = read_conversion_tex(&mut Cursor::new(&bytes)).unwrap();
    assert_eq!(
        conversion.images[0].mipmaps[0].bytes.as_deref(),
        Some([17; 16].as_slice())
    );
    assert!(conversion.images[0].mipmaps[1].bytes.is_none());
    assert!(read_tex(
        &mut Cursor::new(&bytes[..bytes.len() - 1]),
        false,
        DecompressMode::None
    )
    .is_err());
}

#[test]
fn extraction_filters_final_format_and_independent_texture_artifacts() {
    let temporary = tempfile::tempdir().unwrap();
    let input = temporary.path().join("source.pkg");
    let texture = serialized(&texture(
        TexImageContainerVersion::V1,
        TexFormat::R8,
        &[80; 16],
    ));
    package(
        &input,
        vec![
            PackageEntry::new("assets/sample.TEX".into(), texture.clone()),
            PackageEntry::new("assets/broken.tex".into(), b"invalid".to_vec()),
            PackageEntry::new("assets/data.json".into(), b"{}".to_vec()),
            PackageEntry::new("assets/audio.mp3".into(), b"sound".to_vec()),
        ],
    );
    let cases = [
        (
            FilterMode::All,
            false,
            false,
            false,
            vec!["data.json", "audio.mp3", "sample.png"],
        ),
        (FilterMode::Media, false, true, true, vec!["sample.png"]),
        (
            FilterMode::Media,
            true,
            false,
            false,
            vec!["broken.tex", "sample.TEX"],
        ),
        (
            FilterMode::OnlyExts(vec!["PNG".into()]),
            false,
            true,
            true,
            vec!["sample.png"],
        ),
        (
            FilterMode::OnlyExts(vec!["tex-json".into()]),
            false,
            false,
            true,
            vec!["sample.tex-json"],
        ),
        (
            FilterMode::IgnoreExts(vec!["png".into(), "json".into()]),
            false,
            true,
            true,
            vec!["audio.mp3", "broken.tex", "sample.TEX", "sample.tex-json"],
        ),
        (FilterMode::OnlyExts(vec![]), false, false, false, vec![]),
    ];
    for (index, (filter, no_tex_convert, keep_raw_tex, write_tex_json, mut expected)) in
        cases.into_iter().enumerate()
    {
        let output = temporary.path().join(index.to_string());
        let mut request = request(&input, &output);
        request.filter = filter;
        request.no_tex_convert = no_tex_convert;
        request.keep_raw_tex = keep_raw_tex;
        request.write_tex_json = write_tex_json;
        extract_file(&request).unwrap();
        let assets = output.join("assets");
        let mut files = if assets.is_dir() {
            fs::read_dir(assets)
                .unwrap()
                .map(|e| e.unwrap().file_name().into_string().unwrap())
                .collect::<Vec<_>>()
        } else {
            Vec::new()
        };
        files.sort_unstable();
        expected.sort_unstable();
        assert_eq!(files, expected, "filter case {index}");
    }
}

#[test]
fn standalone_texture_ignores_filters_and_respects_overwrite() {
    let temporary = tempfile::tempdir().unwrap();
    let output = temporary.path().join("output");
    let input = temporary.path().join("standalone.TeX");
    fs::write(
        &input,
        serialized(&texture(
            TexImageContainerVersion::V1,
            TexFormat::R8,
            &[31; 16],
        )),
    )
    .unwrap();
    fs::create_dir(&output).unwrap();
    let image = output.join("standalone.png");
    fs::write(&image, b"old").unwrap();
    let mut request = request(&input, &output);
    request.filter = FilterMode::OnlyExts(Vec::new());
    request.no_tex_convert = true;
    request.write_tex_json = true;
    extract_file(&request).unwrap();
    assert_eq!(fs::read(&image).unwrap(), b"old");
    assert!(output.join("standalone.tex-json").is_file());
    request.overwrite = true;
    extract_file(&request).unwrap();
    assert_eq!(
        image::load_from_memory(&fs::read(image).unwrap())
            .unwrap()
            .into_luma8()
            .into_raw(),
        [31; 6]
    );
    assert!(!output.join("standalone.TeX").exists());
}

#[test]
fn unsafe_package_paths_fail_before_any_files_are_written() {
    let temporary = tempfile::tempdir().unwrap();
    let input = temporary.path().join("source.pkg");
    let output = temporary.path().join("output");
    for path in [
        "../escape.png",
        r"a\..\escape.png",
        "/root.png",
        r"C:\root.png",
        "a//b",
        "a/NUL.png",
        "a/stream:ads",
    ] {
        package(
            &input,
            vec![
                PackageEntry::new("safe.png".into(), vec![1]),
                PackageEntry::new(path.into(), vec![2]),
            ],
        );
        let mut request = request(&input, &output);
        request.filter = FilterMode::OnlyExts(vec![]);
        assert!(extract_file(&request).is_err(), "accepted {path}");
        assert_eq!(fs::read_dir(&output).unwrap().count(), 0);
    }
}

fn golden_fixtures() -> Vec<(&'static str, Vec<u8>, &'static str)> {
    use TexImageContainerVersion::*;
    let rgba: Vec<_> = (0..64).map(|value| value * 3).collect();
    let r8: Vec<_> = (0..16).map(|value| value * 13).collect();
    let rg88: Vec<_> = (0..32).map(|value| 17 + value * 7).collect();
    let mut lz4 = texture(V2, TexFormat::R8, &r8);
    compress_mipmap(&mut lz4.images[0].mipmaps[0]).unwrap();

    let mut gif = texture(
        V3,
        TexFormat::Rgba8888,
        &[
            255, 0, 0, 255, 0, 255, 0, 255, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 255, 255, 255, 255, 0,
            255, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        ],
    );
    gif.header.flags = TexFlags::IS_GIF;
    gif.animation = Some(TexFrameInfoContainer {
        version: FrameVersion::V3,
        width: 2,
        height: 1,
        frames: vec![
            TexFrameInfo {
                image_id: 0,
                time: 0.12,
                x: 0.0,
                y: 0.0,
                width: 2.0,
                width_y: 0.0,
                height_x: 0.0,
                height: 1.0,
            },
            TexFrameInfo {
                image_id: 0,
                time: 0.35,
                x: 0.0,
                y: 2.0,
                width: 0.0,
                width_y: -2.0,
                height_x: 1.0,
                height: 0.0,
            },
        ],
    });

    let png_bytes = convert_tex(&texture(V1, TexFormat::R8, &r8))
        .unwrap()
        .bytes
        .into_owned();
    let mut embedded = texture(V3, TexFormat::R8, &png_bytes);
    embedded.image_format = FreeImageFormat::Png;
    embedded.images[0].mipmaps[0].format = MipmapFormat::Image(FreeImageFormat::Png);
    // V4 stores an additional video indicator. Non-MP4 mipmaps keep the V3 layout.
    let mut embedded = serialized(&embedded);
    embedded[53] = b'4';
    embedded.splice(63..63, 0i32.to_le_bytes());
    let mut mp4 = texture(
        V3,
        TexFormat::Rgba8888,
        b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00",
    );
    mp4.header.flags = TexFlags::IS_VIDEO_TEXTURE;
    mp4.image_format = FreeImageFormat::Mp4;
    mp4.images[0].mipmaps[0].format = MipmapFormat::Mp4;
    let mut mp4 = serialized(&mp4);
    mp4[53] = b'4';
    mp4[59..63].copy_from_slice(&(-1i32).to_le_bytes());
    mp4.splice(63..63, 1i32.to_le_bytes());
    mp4.splice(
        71..71,
        [
            1i32.to_le_bytes().as_slice(),
            &2i32.to_le_bytes(),
            b"{}\0",
            &1i32.to_le_bytes(),
        ]
        .concat(),
    );

    let color = [0x00, 0xf8, 0xe0, 0x07, 0xe4, 0xe4, 0xe4, 0xe4];
    let dxt3 = [
        [0x70, 0xff, 0x21, 0x43, 0x65, 0x87, 0x09, 0xab].as_slice(),
        &color,
    ]
    .concat();
    let dxt5 = [
        [80, 156, 0x88, 0xc6, 0xfa, 0x88, 0xc6, 0xfa].as_slice(),
        &color,
    ]
    .concat();
    let dxt1_alpha = [0xe0, 0x07, 0x00, 0xf8, 0xe4, 0xe4, 0xe4, 0xe4];
    vec![
        (
            "rgba",
            serialized(&texture(V1, TexFormat::Rgba8888, &rgba)),
            "png",
        ),
        ("red-lz4", serialized(&lz4), "png"),
        (
            "rg",
            serialized(&texture(V3, TexFormat::Rg88, &rg88)),
            "png",
        ),
        (
            "dxt1",
            serialized(&texture(V3, TexFormat::Dxt1, &dxt1_alpha)),
            "png",
        ),
        (
            "dxt3",
            serialized(&texture(V3, TexFormat::Dxt3, &dxt3)),
            "png",
        ),
        (
            "dxt5",
            serialized(&texture(V3, TexFormat::Dxt5, &dxt5)),
            "png",
        ),
        ("sprites", serialized(&gif), "gif"),
        ("embedded-v4", embedded, "png"),
        ("movie-v4", mp4, "mp4"),
    ]
}

#[test]
fn generated_golden_package_converts_and_exposes_metadata() {
    let temporary = tempfile::tempdir().unwrap();
    let input = temporary.path().join("fixture.pkg");
    let output = temporary.path().join("native");
    let fixtures = golden_fixtures();
    let mut entries: Vec<_> = fixtures
        .iter()
        .map(|(name, bytes, _)| PackageEntry::new(format!("materials/{name}.tex"), bytes.clone()))
        .collect();
    entries.push(PackageEntry::new(
        "assets/sample.json".into(),
        b"{}".to_vec(),
    ));
    package(&input, entries);
    let mut request = request(&input, &output);
    request.keep_raw_tex = true;
    request.write_tex_json = true;
    extract_file(&request).unwrap();

    assert_eq!(fs::read(output.join("assets/sample.json")).unwrap(), b"{}");
    assert_eq!(
        inspect_package(&input).unwrap().entries.len(),
        fixtures.len() + 1
    );
    let materials = output.join("materials");
    for (name, bytes, extension) in &fixtures {
        assert_eq!(
            fs::read(materials.join(format!("{name}.tex"))).unwrap(),
            *bytes
        );
        assert!(
            materials.join(format!("{name}.{extension}")).is_file(),
            "missing {name}.{extension}"
        );
        assert!(materials.join(format!("{name}.tex-json")).is_file());
    }
    let mp4 = inspect_tex(&materials.join("movie-v4.tex")).unwrap();
    assert_eq!(mp4.version, TexImageContainerVersion::V4);
    assert_eq!(
        mp4.images[0].mipmaps[0].condition_json.as_deref(),
        Some("{}")
    );
    assert!(mp4.images[0].mipmaps[0].bytes.is_none());
    assert_eq!(
        fs::read(materials.join("movie-v4.mp4")).unwrap(),
        b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00"
    );
    let embedded = fs::read(materials.join("embedded-v4.png")).unwrap();
    assert_eq!(embedded, fs::read(materials.join("red-lz4.png")).unwrap());
    let png = image::open(materials.join("rgba.png"))
        .unwrap()
        .into_rgba8();
    assert_eq!(png.dimensions(), (3, 2));
    assert_eq!(png.get_pixel(0, 1).0, [48, 51, 54, 57]);
    for (name, expected) in [
        ("dxt1", [0, 255, 0, 255]),
        ("dxt3", [255, 0, 0, 0]),
        ("dxt5", [255, 0, 0, 80]),
    ] {
        let pixels = image::open(materials.join(format!("{name}.png")))
            .unwrap()
            .into_rgba8();
        assert_eq!(pixels.get_pixel(0, 0).0, expected, "{name}");
    }
    let static_metadata: serde_json::Value =
        serde_json::from_slice(&fs::read(materials.join("rgba.tex-json")).unwrap()).unwrap();
    assert_eq!(
        static_metadata,
        serde_json::json!({
            "bleedtransparentcolors": true, "clampuvs": false, "format": "rgba8888",
            "nomip": "true", "nointerpolation": "false", "nonpoweroftwo": "true"
        })
    );
    let rg = image::open(materials.join("rg.png")).unwrap().into_rgba8();
    assert_eq!(rg.get_pixel(0, 0).0, [24, 24, 24, 17]);
    let gif = read_gif(&fs::read(materials.join("sprites.gif")).unwrap());
    assert_eq!(
        gif,
        vec![
            ((120, 1), vec![255, 0, 0, 255, 0, 255, 0, 255]),
            ((350, 1), vec![0, 0, 255, 255, 255, 0, 0, 255]),
        ]
    );

    // Set REPKG_LEGACY_EXE to run the same fixtures through an original binary.
    if let Some(executable) = std::env::var_os("REPKG_LEGACY_EXE") {
        let legacy = temporary.path().join("legacy");
        let result = std::process::Command::new(executable)
            .arg("extract")
            .arg("-o")
            .arg(&legacy)
            .arg(&input)
            .output()
            .unwrap();
        assert!(
            result.status.success(),
            "legacy extraction failed: {}",
            String::from_utf8_lossy(&result.stderr)
        );
        assert_eq!(fs::read(legacy.join("assets/sample.json")).unwrap(), b"{}");
        for (name, bytes, extension) in fixtures {
            let filename = format!("{name}.{extension}");
            let old = legacy.join("materials");
            // The original CLI names sprite-sheet GIF data .png from the mipmap format.
            let old_filename = if extension == "gif" {
                format!("{name}.png")
            } else {
                filename.clone()
            };
            let expected = fs::read(old.join(&old_filename)).unwrap_or_else(|error| {
                let log = String::from_utf8_lossy(&result.stdout);
                let diagnostics = log
                    .lines()
                    .skip_while(|line| !line.contains(name))
                    .take(10)
                    .collect::<Vec<_>>()
                    .join("\n");
                panic!("{filename}: {error}\n{diagnostics}");
            });
            let actual = fs::read(materials.join(&filename)).unwrap();
            assert_eq!(fs::read(old.join(format!("{name}.tex"))).unwrap(), bytes);
            match extension {
                "gif" => assert_eq!(read_gif(&actual), read_gif(&expected), "{filename}"),
                "png" if name != "embedded-v4" => {
                    let pixels =
                        |bytes: &[u8]| image::load_from_memory(bytes).unwrap().into_rgba8();
                    assert_eq!(pixels(&actual), pixels(&expected), "{filename}");
                }
                _ => assert_eq!(actual, expected, "{filename}"),
            }
            let json = |directory: &Path| -> serde_json::Value {
                serde_json::from_slice(
                    &fs::read(directory.join(format!("{name}.tex-json"))).unwrap(),
                )
                .unwrap()
            };
            assert_eq!(json(&materials), json(&old), "{name}.tex-json");
        }
    }
}

fn read_gif(bytes: &[u8]) -> Vec<((u32, u32), Vec<u8>)> {
    image::codecs::gif::GifDecoder::new(Cursor::new(bytes))
        .unwrap()
        .into_frames()
        .map(|frame| {
            let frame = frame.unwrap();
            (
                frame.delay().numer_denom_ms(),
                frame.into_buffer().into_raw(),
            )
        })
        .collect()
}

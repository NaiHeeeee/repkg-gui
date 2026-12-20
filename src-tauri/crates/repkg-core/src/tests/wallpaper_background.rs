use super::*;
use crate::background::scan;
use crate::pack::{gif_file_to_tex, image_to_tex};
use serde_json::json;

fn entry(name: &str, bytes: Vec<u8>) -> PackageEntry {
    PackageEntry::new(name.into(), bytes)
}
fn color(n: u8) -> RgbaImage {
    RgbaImage::from_pixel(640, 360, Rgba([n, 70, 130, 255]))
}
fn tex(image: &RgbaImage) -> Vec<u8> {
    serialized(&image_to_tex(image, TexFormat::Rgba8888, true).unwrap())
}

#[test]
fn background_scene_filters_layers_and_preserves_originals() {
    let dir = tempfile::tempdir().unwrap();
    let root = dir.path();
    let mut entries = Vec::new();
    let mut objects = Vec::new();
    for (i, name) in [
        "base",
        "shine",
        "mist",
        "small",
        "hidden",
        "pieces",
        "front",
        "corner",
        "secondary",
    ]
    .iter()
    .enumerate()
    {
        let mut image = color(i as u8);
        if *name == "front" {
            for p in image.pixels_mut().take(10000) {
                p[3] = 180;
            }
        }
        if *name == "corner" {
            for y in 0..9 {
                for x in 0..9 {
                    image.get_pixel_mut(x, y)[3] = 0;
                }
            }
        }
        entries.push(entry(&format!("materials/{name}.tex"), tex(&image)));
        if *name == "secondary" {
            continue;
        }
        objects.push(json!({"image":format!("models/{name}.json"),"visible":*name!="hidden","scale":if *name=="small" {"0.2 0.2 1"} else {"1 1 1"}}));
        let model = json!({"material":name,"width":640,"height":360,"spritesheet":*name=="pieces"});
        entries.push(entry(
            &format!("models/{name}.json"),
            model.to_string().into_bytes(),
        ));
        let blend = match *name {
            "shine" => "additive",
            "mist" => "screen",
            _ => "normal",
        };
        let material = json!({"passes":[{"textures":[name,"secondary"],"blending":blend}]});
        entries.push(entry(
            &format!("materials/{name}.json"),
            material.to_string().into_bytes(),
        ));
    }
    entries.push(entry(
        "scene.json",
        json!({"general":{"orthogonalprojection":{"width":640,"height":360}},"objects":objects})
            .to_string()
            .into_bytes(),
    ));
    let mp4 = synthetic_mp4_with_dimensions(1280, 720);
    let video = video_bytes_to_tex(mp4.clone(), None, None).unwrap();
    entries.push(entry("materials/movie.tex", serialized(&video)));
    entries.push(entry(
        "preview.mp4",
        synthetic_mp4_with_dimensions(800, 600),
    ));
    entries.push(entry("effects/extra.tex", tex(&color(33))));
    entries.push(entry("materials/黄瓜Logo.tex", tex(&color(34))));
    package(&root.join("scene.pkg"), entries);
    let tiles = RgbaImage::from_fn(640, 360, |x, y| {
        Rgba([
            if x < 320 { 0 } else { 255 },
            if y < 180 { 0 } else { 255 },
            0,
            255,
        ])
    });
    tiles.save(root.join("unmarked.png")).unwrap();
    color(0).save(root.join("duplicate.png")).unwrap();
    color(11).save(root.join("preview.png")).unwrap();
    color(12).save(root.join("declared.png")).unwrap();
    fs::write(root.join("project.json"), r#"{"preview":"declared.png"}"#).unwrap();
    color(13).save(root.join("other.png")).unwrap();
    let items = scan(root).unwrap();
    assert_eq!(
        items.iter().map(|i| i.name.as_str()).collect::<Vec<_>>(),
        ["materials/base.tex", "other.png", "materials/movie.tex"]
    );
    assert_eq!(
        image::load_from_memory(&items[0].image().unwrap().1)
            .unwrap()
            .into_rgba8(),
        color(0)
    );
    assert_eq!(
        items[1].image().unwrap().1,
        fs::read(root.join("other.png")).unwrap()
    );
    assert_eq!((items[2].width, items[2].height), (1280, 720));
    let mut bytes = Vec::new();
    items[2]
        .with_video(|input| input.read_to_end(&mut bytes))
        .unwrap();
    assert_eq!(bytes, mp4);
    assert!(!root.join("backgrounds").exists());
}

#[test]
fn background_gif_checks_all_frames_and_dimensions() {
    let dir = tempfile::tempdir().unwrap();
    let root = dir.path();
    let gif = root.join("full.gif");
    let write = |path: &Path, second| {
        let mut encoder = image::codecs::gif::GifEncoder::new(File::create(path).unwrap());
        encoder
            .encode_frames([Frame::new(color(11)), Frame::new(second)])
            .unwrap();
    };
    write(&gif, color(44));
    let mut animated = gif_file_to_tex(&gif, true).unwrap();
    let original = fs::read(&gif).unwrap();
    fs::remove_file(&gif).unwrap();
    let mut entries = vec![entry("animated.tex", serialized(&animated))];
    animated
        .animation
        .as_mut()
        .unwrap()
        .frames
        .resize_with(121, || TexFrameInfo {
            image_id: 0,
            time: 0.1,
            x: 0.,
            y: 0.,
            width: 640.,
            height: 360.,
            width_y: 0.,
            height_x: 0.,
        });
    entries.push(entry("over.tex", serialized(&animated)));
    package(&root.join("scene.pkg"), entries);
    write(&root.join("partial.gif"), RgbaImage::new(640, 360));
    let items = scan(root).unwrap();
    assert_eq!(items.len(), 1);
    assert_eq!(items[0].name, "animated.tex");
    let (ext, data) = items[0].image().unwrap();
    assert_eq!(ext, "gif");
    assert_eq!(
        image::codecs::gif::GifDecoder::new(Cursor::new(data))
            .unwrap()
            .into_frames()
            .count(),
        2
    );
    fs::write(&gif, &original).unwrap();
    assert_eq!(scan(root).unwrap().len(), 1);
    package(&root.join("scene.pkg"), vec![entry("still.txt", vec![1])]);
    fs::write(&gif, &original).unwrap();
    assert_eq!(scan(root).unwrap()[0].image().unwrap().1, original);
}

#[test]
fn background_folder_videos_require_full_dimensions_and_unique_content() {
    let dir = tempfile::tempdir().unwrap();
    let root = dir.path();
    let mp4 = synthetic_mp4_with_dimensions(1080, 1920);
    package(
        &root.join("scene.pkg"),
        vec![
            entry("copy.mp4", mp4.clone()),
            entry("project.json", br#"{"preview":"custom.mov"}"#.to_vec()),
            entry("custom.mov", synthetic_mp4_with_dimensions(1024, 768)),
            entry(
                "portrait.tex",
                tex(&RgbaImage::from_pixel(360, 640, Rgba([2, 3, 4, 255]))),
            ),
        ],
    );
    fs::write(root.join("vertical.mp4"), mp4).unwrap();
    fs::write(
        root.join("short.mov"),
        synthetic_mp4_with_dimensions(1280, 359),
    )
    .unwrap();
    fs::write(
        root.join("ultrawide.mov"),
        synthetic_mp4_with_dimensions(3440, 1440),
    )
    .unwrap();
    let mut avi = vec![0; 60];
    avi[..4].copy_from_slice(b"RIFF");
    avi[8..16].copy_from_slice(b"AVI avih");
    avi[52..56].copy_from_slice(&800u32.to_le_bytes());
    avi[56..60].copy_from_slice(&600u32.to_le_bytes());
    fs::write(root.join("movie.avi"), avi).unwrap();
    fs::write(
        root.join("clip.webm"),
        [
            0x1a, 0x45, 0xdf, 0xa3, 0xe0, 0x88, 0xb0, 0x82, 5, 0, 0xba, 0x82, 2, 208,
        ],
    )
    .unwrap();
    let items = scan(root).unwrap();
    assert_eq!(
        items
            .iter()
            .map(|i| (i.name.as_str(), i.width, i.height))
            .collect::<Vec<_>>(),
        [
            ("ultrawide.mov", 3440, 1440),
            ("vertical.mp4", 1080, 1920),
            ("clip.webm", 1280, 720),
            ("movie.avi", 800, 600),
            ("portrait.tex", 360, 640)
        ]
    );
}

#[test]
fn background_grid_distinguishes_dense_texture_from_frame_seams() {
    let dir = tempfile::tempdir().unwrap();
    let texture = RgbaImage::from_fn(640, 360, |x, y| {
        Rgba([(x % 2 * 200) as u8, (y % 2 * 200) as u8, 80, 255])
    });
    let frames = RgbaImage::from_fn(640, 360, |x, y| {
        Rgba([(x / 320 * 200) as u8, (y / 180 * 200) as u8, 80, 255])
    });
    package(
        &dir.path().join("scene.pkg"),
        vec![entry("a.tex", tex(&texture)), entry("b.tex", tex(&frames))],
    );
    let items = scan(dir.path()).unwrap();
    assert_eq!(items.len(), 1);
    assert_eq!(items[0].name, "a.tex");
}

#[test]
fn background_scene_respects_wrapped_properties_and_zero_alpha() {
    let dir = tempfile::tempdir().unwrap();
    let mut entries = Vec::new();
    let mut objects = Vec::new();
    for (i, (mut layer, pass)) in [
        (
            json!({"scale":{"value":"1 1 1"},"alpha":{"value":0.5}}),
            json!({"blending":{"value":"normal"}}),
        ),
        (json!({"size":{"value":[100,200]}}), json!({})),
        (json!({"scale":{"value":"0.2 0.2 1"}}), json!({})),
        (json!({"alpha":0}), json!({})),
        (json!({"alpha":{"value":-0.1}}), json!({})),
        (json!({}), json!({"blendmode":{"value":"screen"}})),
        (json!({}), json!({"shader":{"value":"effects/glow"}})),
    ]
    .into_iter()
    .enumerate()
    {
        let name = format!("art{i}");
        layer["material"] = json!(name);
        objects.push(layer);
        let mut pass = pass;
        pass["textures"] = json!([name]);
        entries.push(entry(
            &format!("materials/{name}.json"),
            json!({"passes":[pass]}).to_string().into_bytes(),
        ));
        entries.push(entry(
            &format!("materials/{name}.tex"),
            tex(&color(i as u8)),
        ));
    }
    let scene =
        json!({"general":{"orthogonalprojection":{"width":640,"height":360}},"objects":objects});
    entries.push(entry("scene.json", scene.to_string().into_bytes()));
    package(&dir.path().join("scene.pkg"), entries);
    let items = scan(dir.path()).unwrap();
    assert_eq!(items.len(), 1);
    assert_eq!(items[0].name, "materials/art0.tex");
}

#[test]
fn background_lz4_video_limit_reports_only_without_alternatives() {
    let dir = tempfile::tempdir().unwrap();
    let mut video =
        video_bytes_to_tex(synthetic_mp4_with_dimensions(1280, 720), None, None).unwrap();
    let mip = &mut video.images[0].mipmaps[0];
    mip.lz4 = true;
    mip.decompressed_length = crate::background::LIMIT as usize + 1;
    package(
        &dir.path().join("scene.pkg"),
        vec![entry("movie.tex", serialized(&video))],
    );
    let error = scan(dir.path()).err().expect("expected video size error");
    assert!(error.to_string().contains("64 MiB"));
    color(11).save(dir.path().join("other.png")).unwrap();
    let items = scan(dir.path()).unwrap();
    assert_eq!(items.len(), 1);
    assert_eq!(items[0].name, "other.png");
}

#[test]
fn background_includes_selector_videos_but_not_hidden_clips() {
    let dir = tempfile::tempdir().unwrap();
    let mut entries = Vec::new();
    let mut objects = Vec::new();
    for i in 0..6 {
        let name = format!("video{i}");
        let visible = if i == 5 {
            json!(false)
        } else {
            json!({"user":{"name":"display","condition":i.to_string()},"value":i==0})
        };
        objects.push(json!({"material":name,"visible":visible}));
        entries.push(entry(
            &format!("materials/{name}.json"),
            json!({"passes":[{"textures":[name]}]})
                .to_string()
                .into_bytes(),
        ));
        let mp4 = synthetic_mp4_with_dimensions(1280 + i, 720);
        entries.push(entry(
            &format!("materials/{name}.tex"),
            serialized(&video_bytes_to_tex(mp4, None, None).unwrap()),
        ));
    }
    entries.push(entry(
        "scene.json",
        json!({"objects":objects}).to_string().into_bytes(),
    ));
    package(&dir.path().join("scene.pkg"), entries);
    let items = scan(dir.path()).unwrap();
    assert_eq!(
        items.iter().map(|i| i.width).collect::<Vec<_>>(),
        [1284, 1283, 1282, 1281, 1280]
    );
}

#[test]
fn background_composes_parented_cutouts_in_scene_order() {
    let dir = tempfile::tempdir().unwrap();
    let mut entries = Vec::new();
    for name in ["eyes", "body", "base"] {
        let mut img = RgbaImage::from_pixel(660, 380, Rgba([10, 70, 130, 255]));
        if name != "base" {
            img = RgbaImage::new(660, 380);
            img.put_pixel(
                100,
                100,
                Rgba([if name == "eyes" { 30 } else { 20 }, 0, 0, 255]),
            );
            if name == "body" {
                img.put_pixel(101, 100, Rgba([20, 0, 0, 255]));
            }
        }
        entries.push(entry(&format!("materials/{name}.tex"), tex(&img)));
        entries.push(entry(
            &format!("materials/{name}.json"),
            json!({"passes":[{"textures":[name]}]})
                .to_string()
                .into_bytes(),
        ));
    }
    let scene = json!({"general":{"orthogonalprojection":{"width":640,"height":360}},"objects":[
        {"material":"base","origin":"320 180","size":"660 380"},
        {"id":1,"origin":"310 170","scale":"1.25 1.25"},
        {"id":2,"parent":1,"material":"body","origin":"9.6 11.2","size":"528 304"},
        {"parent":2,"material":"eyes","size":"528 304"}
    ]});
    entries.push(entry("scene.json", scene.to_string().into_bytes()));
    package(&dir.path().join("scene.pkg"), entries);
    let items = scan(dir.path()).unwrap();
    assert_eq!(items.len(), 2);
    assert_eq!(items[0].name, "scene.png");
    let merged = image::load_from_memory(&items[0].image().unwrap().1)
        .unwrap()
        .into_rgba8();
    assert_eq!(merged.dimensions(), (640, 360));
    assert_eq!(merged.get_pixel(92, 86)[0], 30);
    assert_eq!(merged.get_pixel(93, 86)[0], 20);
    assert_eq!(merged.get_pixel(100, 100)[0], 10);
    assert_eq!(items[1].name, "materials/base.tex");
}

#[test]
fn background_composes_scaled_cutouts_and_cropped_dxt_layers() {
    let dir = tempfile::tempdir().unwrap();
    let mut entries = Vec::new();
    // Padded DXT1 base (644x364 texture, 640x360 active image): solid blue [0, 0, 255, 255].
    let blue_block: [u8; 8] = [0x1f, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00];
    let blocks = (644usize / 4) * (364usize / 4);
    let mut dxt_bytes = Vec::with_capacity(blocks * 8);
    for _ in 0..blocks {
        dxt_bytes.extend_from_slice(&blue_block);
    }
    let compressed = lz4_flex::block::compress(&dxt_bytes);
    let base_tex = Tex {
        header: TexHeader {
            format: TexFormat::Dxt1,
            flags: TexFlags::NONE,
            texture_width: 644,
            texture_height: 364,
            image_width: 640,
            image_height: 360,
            unknown: 0,
        },
        version: TexImageContainerVersion::V3,
        image_format: FreeImageFormat::Unknown,
        images: vec![TexImage {
            mipmaps: vec![TexMipmap {
                width: 644,
                height: 364,
                format: MipmapFormat::Dxt(DxtFlags::Dxt1),
                lz4: true,
                decompressed_length: dxt_bytes.len(),
                stored_length: compressed.len(),
                condition_json: None,
                bytes: Some(compressed),
            }],
        }],
        animation: None,
    };
    entries.push(entry("materials/base.tex", serialized(&base_tex)));
    entries.push(entry(
        "materials/base.json",
        json!({"passes":[{"textures":["base"]}]}).to_string().into_bytes(),
    ));

    let mut body = RgbaImage::new(640, 360);
    for y in 80..280 {
        for x in 200..440 {
            body.put_pixel(x, y, Rgba([220, 40, 60, 255]));
        }
    }
    let mut hair = RgbaImage::new(640, 360);
    for y in 0..40 {
        for x in 0..40 {
            hair.put_pixel(x, y, Rgba([40, 200, 220, 128]));
        }
    }
    for y in 120..180 {
        for x in 260..380 {
            hair.put_pixel(x, y, Rgba([40, 200, 220, 255]));
        }
    }
    for (name, img) in [("body", &body), ("hair", &hair)] {
        entries.push(entry(&format!("materials/{name}.tex"), tex(img)));
        entries.push(entry(
            &format!("materials/{name}.json"),
            json!({"passes":[{"textures":[name]}]}).to_string().into_bytes(),
        ));
    }
    let scene = json!({"general":{"orthogonalprojection":{"width":640,"height":360}},"objects":[
        {"material":"base","origin":"320 180","size":"640 360"},
        {"id":1,"origin":"320 180","scale":"1.05 1.05"},
        {"parent":1,"material":"body","size":"640 360"},
        {"parent":1,"material":"hair","size":"640 360"}
    ]});
    entries.push(entry("scene.json", scene.to_string().into_bytes()));
    package(&dir.path().join("scene.pkg"), entries);

    let items = scan(dir.path()).unwrap();
    assert_eq!(items.len(), 2);
    assert_eq!(items[0].name, "scene.png");
    let (ext, bytes) = items[0].image().unwrap();
    assert_eq!(ext, "png");
    let merged = image::load_from_memory(&bytes).unwrap().into_rgba8();
    assert_eq!(merged.dimensions(), (640, 360));
    // Center is covered by hair ([40, 200, 220]), mid-body by body ([220, 40, 60]), corner by base.
    assert_eq!(merged.get_pixel(320, 150).0, [40, 200, 220, 255]);
    assert_eq!(merged.get_pixel(220, 100).0, [220, 40, 60, 255]);
    assert_eq!(merged.get_pixel(639, 359).0, [0, 0, 255, 255]);
    // Semi-transparent region near top-left edge blends hair over blue base without dark fringing.
    let blended = merged.get_pixel(5, 5).0;
    assert!(blended[1] > 90 && blended[2] > 200 && blended[3] == 255);
}

#[test]
fn dxt_decode_region_matches_cropped_full_decode() {
    let color = [0x00u8, 0xf8, 0xe0, 0x07, 0xe4, 0x1b, 0x4e, 0xb1];
    let dxt1_block = color;
    let dxt3_block = [
        0x70, 0xff, 0x21, 0x43, 0x65, 0x87, 0x09, 0xab,
        0x00, 0xf8, 0xe0, 0x07, 0xe4, 0x1b, 0x4e, 0xb1,
    ];
    let dxt5_block = [
        80, 156, 0x88, 0xc6, 0xfa, 0x88, 0xc6, 0xfa,
        0x00, 0xf8, 0xe0, 0x07, 0xe4, 0x1b, 0x4e, 0xb1,
    ];
    let zero_block = [0u8; 16];
    let cases: &[(DxtFlags, &[u8])] = &[
        (DxtFlags::Dxt1, &dxt1_block),
        (DxtFlags::Dxt3, &dxt3_block),
        (DxtFlags::Dxt5, &dxt5_block),
    ];
    for &(dxt_fmt, block) in cases {
        let mut raw = Vec::new();
        for i in 0..20usize {
            if dxt_fmt != DxtFlags::Dxt1 && i % 3 == 0 {
                raw.extend_from_slice(&zero_block);
            } else {
                raw.extend_from_slice(block);
            }
        }
        let full = crate::dxt::decode(&raw, 20, 16, dxt_fmt).unwrap();
        let region = crate::dxt::decode_region(&raw, 20, 16, 13, 11, dxt_fmt).unwrap();
        for y in 0..11usize {
            let full_row = &full[y * 20 * 4..y * 20 * 4 + 13 * 4];
            let reg_row = &region[y * 13 * 4..(y + 1) * 13 * 4];
            assert_eq!(reg_row, full_row);
        }
    }
}

#[test]
fn inspect_and_render_composite_scene_preview_prioritizes_layered_cover() {
    let dir = tempfile::tempdir().unwrap();
    let make_entries = || {
        let mut entries = Vec::new();
        for name in ["eyes", "body", "base"] {
            let mut img = RgbaImage::from_pixel(660, 380, Rgba([10, 70, 130, 255]));
            if name != "base" {
                img = RgbaImage::new(660, 380);
                for y in 96..112 {
                    for x in 96..112 {
                        img.put_pixel(
                            x,
                            y,
                            Rgba([
                                if name == "eyes" { 230 } else { 40 },
                                if name == "eyes" { 30 } else { 210 },
                                20,
                                255,
                            ]),
                        );
                    }
                }
                if name == "body" {
                    for y in 120..140 {
                        for x in 120..140 {
                            img.put_pixel(x, y, Rgba([40, 210, 20, 255]));
                        }
                    }
                }
            }
            entries.push(entry(&format!("materials/{name}.tex"), tex(&img)));
            entries.push(entry(
                &format!("materials/{name}.json"),
                json!({"passes":[{"textures":[name]}]})
                    .to_string()
                    .into_bytes(),
            ));
        }
        let scene = json!({"general":{"orthogonalprojection":{"width":640,"height":360}},"objects":[
            {"material":"base","origin":"320 180","size":"660 380"},
            {"material":"body","origin":"320 180","size":"660 380"},
            {"material":"eyes","origin":"320 180","size":"660 380"}
        ]});
        entries.push(entry("scene.json", scene.to_string().into_bytes()));
        entries
    };

    let pkg_path = dir.path().join("scene.pkg");
    package(&pkg_path, make_entries());
    let summary = crate::info::inspect_package_summary(&pkg_path).unwrap();
    assert_eq!(
        summary.preview_candidates.first().map(String::as_str),
        Some(crate::info::COMPOSITE_SCENE_PREVIEW_ENTRY)
    );
    assert!(summary.preview_candidates.len() >= 2);
    let preview = crate::tex_converter::render_package_entry_preview(
        &pkg_path,
        crate::info::COMPOSITE_SCENE_PREVIEW_ENTRY,
        720,
        64 * 1024 * 1024,
    )
    .unwrap();
    let img = image::load_from_memory(&preview.bytes).unwrap().into_rgba8();
    assert_eq!(img.dimensions(), (640, 360));
    // Overscan crop is (10, 10) from 660x380 -> 640x360; eyes block sits at (86..102, 86..102),
    // body-only block sits at (110..130, 110..130), and far corner shows blue base.
    assert!(img.get_pixel(94, 94)[0] > 180);
    assert!(img.get_pixel(120, 120)[1] > 160);
    assert!(img.get_pixel(600, 320)[2] > 100);

    // Explicit embedded cover still takes priority over the composite candidate.
    let mut with_cover = make_entries();
    let mut cover_bytes = Vec::new();
    image::DynamicImage::ImageRgba8(RgbaImage::from_pixel(16, 16, Rgba([255, 0, 0, 255])))
        .write_to(&mut std::io::Cursor::new(&mut cover_bytes), image::ImageFormat::Png)
        .unwrap();
    with_cover.push(entry("preview.png", cover_bytes));
    let mpkg_path = dir.path().join("scene.mpkg");
    package(&mpkg_path, with_cover);
    let mpkg_summary = crate::info::inspect_package_summary(&mpkg_path).unwrap();
    assert_eq!(mpkg_summary.embedded_preview_entry.as_deref(), Some("preview.png"));
    assert_eq!(mpkg_summary.preview_candidates[0], "preview.png");
    assert_eq!(
        mpkg_summary.preview_candidates[1],
        crate::info::COMPOSITE_SCENE_PREVIEW_ENTRY
    );
}

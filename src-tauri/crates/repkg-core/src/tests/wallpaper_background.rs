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

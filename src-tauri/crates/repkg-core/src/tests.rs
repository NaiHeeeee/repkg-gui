use super::info::{inspect_package, inspect_tex};
use super::pack::{
    pack_directory, pack_tex_file, video_bytes_to_tex, PackPackageOptions, PackTexOptions,
    MPKG_MAGIC, PKG_MAGIC,
};
use super::package::{write_package, Package, PackageEntry};
use super::tex_reader::{read_tex, DecompressMode};
use super::tex_types::*;
use super::tex_writer::{compress_mipmap, write_tex};
use super::*;
use image::{AnimationDecoder, Delay, Frame, Rgba, RgbaImage};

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
fn browser_media_ranges_and_texture_export_are_exact() {
    let root = tempfile::tempdir().unwrap();
    let input = root.path().join("scene.pkg");
    let video = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec();
    let tex = video_bytes_to_tex(video.clone(), Some(1), Some(1)).unwrap();
    package(&input, vec![
        PackageEntry::new("audio/song.OGG".into(), b"OggS".to_vec()),
        PackageEntry::new("clip.webm".into(), b"webm".to_vec()),
        PackageEntry::new("movie.tex".into(), serialized(&tex)),
        PackageEntry::new("frame.tex".into(), serialized(&texture(TexImageContainerVersion::V2, TexFormat::R8, &[17; 16]))),
    ]);
    let listing = browser::list(&input).unwrap();
    let v = &listing.version;
    assert_eq!(listing.entries[0].kind, "audio");
    assert_eq!(listing.entries[1].kind, "video");
    for (i, expected) in [b"OggS".as_slice(), b"webm", video.as_slice()].iter().enumerate() {
        let mut media = browser::open_media(&input, v, i).unwrap().unwrap();
        let mut bytes = Vec::new();
        media.read(|reader| reader.read_to_end(&mut bytes).unwrap()).unwrap();
        assert_eq!(bytes, *expected);
        let via_fd = browser::media_from_file(File::open(&input).unwrap(), v, i).unwrap().unwrap();
        assert_eq!((via_fd.start, via_fd.length), (media.start, media.length));
    }
    assert!(browser::open_media(&input, v, 3).unwrap().is_none());
    assert!(browser::open_media(&input, "stale", 0).is_err());
    let mut req = request(&input, &root.path().join("out"));
    req.filter = FilterMode::Selected { version: v.clone(), indices: vec![2, 3] };
    extract_file(&req).unwrap();
    assert_eq!(fs::read(req.output.join("movie.mp4")).unwrap(), video);
    assert!(image::open(req.output.join("frame.png")).is_ok());
    assert_eq!(fs::read_dir(req.output).unwrap().count(), 2);
}

#[test]
fn resource_browser_selects_exact_index_and_rejects_stale_or_invalid_selection() {
    let temp = tempfile::tempdir().unwrap();
    for name in ["test.pkg", "test.mpkg"] {
        let input = temp.path().join(name);
        let output = temp.path().join(format!("out-{name}"));
        package(&input, vec![
            PackageEntry::new("dir/a.txt".into(), b"one".to_vec()),
            PackageEntry::new("dir/a.txt".into(), b"two".to_vec()),
            PackageEntry::new("dir/b.json".into(), vec![b'x'; 150_000]),
        ]);
        let listing = browser::list(&input).unwrap();
        assert_eq!(listing.entries.len(), 3);
        let version = listing.version;
        assert_eq!(browser::preview(&input, &version, 1).unwrap(), b"two");
        assert_eq!(browser::preview(&input, &version, 2).unwrap().len(), 128 * 1024);
        assert!(browser::preview(&input, &version, 3).is_err());
        let mut req = request(&input, &output);
        for indices in [vec![], vec![1, 1], vec![3]] {
            req.filter = FilterMode::Selected { version: version.clone(), indices };
            assert!(extract_file(&req).is_err());
        }
        req.filter = FilterMode::Selected { version: version.clone(), indices: vec![1] };
        let cancel = AtomicBool::new(true);
        assert!(extract_file_with_hooks(&req, Some(&cancel), &mut |_| {}).is_err());
        let result = extract_file_with_hooks(&req, None, &mut |p| assert_eq!(p.total, 1)).unwrap();
        assert_eq!(result.extracted_files.len(), 1);
        assert_eq!(fs::read(output.join("dir/a.txt")).unwrap(), b"two");
        req.output = temp.path().join(format!("both-{name}"));
        req.filter = FilterMode::Selected { version: version.clone(), indices: vec![0, 1] };
        extract_file(&req).unwrap();
        assert_eq!(fs::read(req.output.join("dir/a.txt")).unwrap(), b"one");
        assert_eq!(fs::read(req.output.join("dir/a_1.txt")).unwrap(), b"two");
        package(&input, vec![PackageEntry::new("new.txt".into(), vec![1])]);
        assert!(browser::preview(&input, &version, 0).is_err());
        assert!(extract_file(&req).is_err());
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
fn package_paths_round_trip_and_extract_long_nested_utf8_names() {
    let root = tempfile::tempdir().unwrap();
    let source = root.path().join("source");
    let entry_path = format!("{}asset.bin", format!("{}/", "界".repeat(20)).repeat(5));
    assert!((256..=4096).contains(&entry_path.len()));
    let source_file = source.join(&entry_path);
    fs::create_dir_all(source_file.parent().unwrap()).unwrap();
    fs::write(&source_file, b"long path payload").unwrap();

    for (extension, magic) in [("pkg", PKG_MAGIC), ("mpkg", MPKG_MAGIC)] {
        let archive = root.path().join(format!("archive.{extension}"));
        pack_directory(&source, &archive, &PackPackageOptions::default()).unwrap();
        let parsed = read_package(&mut File::open(&archive).unwrap(), true).unwrap();
        assert_eq!(parsed.magic, magic);
        assert_eq!(parsed.entries[0].path, entry_path);
        assert_eq!(
            parsed.entries[0].bytes.as_deref(),
            Some(b"long path payload".as_slice())
        );

        let output = root.path().join(extension);
        extract_file(&request(&archive, &output)).unwrap();
        assert_eq!(
            fs::read(output.join(&entry_path)).unwrap(),
            b"long path payload"
        );
    }
}

#[test]
fn package_reader_and_writer_enforce_4096_utf8_byte_path_limit() {
    let mut path = format!("{}asset.bin", format!("{}/", "界".repeat(20)).repeat(67));
    assert_eq!(path.len(), 4096);
    let mut package = Package {
        magic: PKG_MAGIC.into(),
        entries: vec![PackageEntry::new(path.clone(), vec![42])],
        data_start: 0,
    };
    let mut bytes = Vec::new();
    write_package(&mut bytes, &mut package).unwrap();
    let parsed = read_package(&mut Cursor::new(&bytes), true).unwrap();
    assert_eq!(parsed.entries[0].path, path);
    assert_eq!(parsed.entries[0].bytes.as_deref(), Some([42].as_slice()));

    path.push('x');
    package.entries[0].path = path;
    let mut rejected_output = Vec::new();
    assert_eq!(
        write_package(&mut rejected_output, &mut package).unwrap_err().kind(),
        io::ErrorKind::InvalidData
    );
    assert!(rejected_output.is_empty());

    let path_length_start = 8 + PKG_MAGIC.len();
    let path_start = path_length_start + 4;
    bytes[path_length_start..path_start].copy_from_slice(&4097i32.to_le_bytes());
    bytes.insert(path_start + 4096, b'x');
    let error = read_package(&mut Cursor::new(bytes), true).unwrap_err();
    assert_eq!(error.kind(), io::ErrorKind::InvalidData);
    assert_eq!(error.to_string(), "Invalid count 4097, maximum 4096");
}

#[test]
fn mipmap_limits_distinguish_raw_video_from_images_and_lz4() {
    let length = MAXIMUM_MIPMAP_BYTE_COUNT + 1;
    let mut tex = texture(TexImageContainerVersion::V2, TexFormat::Rgba8888, &[]);
    let mut header = serialized(&tex);
    let stored = header.len() - 4;
    let expanded = stored - 4;
    let lz4 = expanded - 4;
    let flags = b"TEXV0005\0TEXI0001\0".len() + 4;

    for field in [stored, expanded] {
        let mut oversized = header.clone();
        oversized[field..field + 4].copy_from_slice(&(length as i32).to_le_bytes());
        let error = read_tex(&mut Cursor::new(oversized), false, DecompressMode::None).unwrap_err();
        assert_eq!(error.to_string(), format!("Invalid count {length}, maximum {MAXIMUM_MIPMAP_BYTE_COUNT}"));
    }
    tex.images[0].mipmaps[0].decompressed_length = length;
    assert!(write_tex(&mut io::sink(), &tex).is_err());

    header[flags..flags + 4].copy_from_slice(&TexFlags::IS_VIDEO_TEXTURE.0.to_le_bytes());
    header[expanded..stored].copy_from_slice(&i32::MAX.to_le_bytes());
    header[stored..].copy_from_slice(&(length as i32).to_le_bytes());
    let error = read_tex(&mut Cursor::new(&header), true, DecompressMode::All).unwrap_err();
    assert_eq!(error.to_string(), "TEX mipmap extends beyond input");

    let mut stream = tempfile::tempfile().unwrap();
    stream.write_all(&header).unwrap();
    stream.set_len(header.len() as u64 + length as u64).unwrap();
    stream.rewind().unwrap();
    let parsed = read_tex(&mut stream, false, DecompressMode::None).unwrap();
    let mipmap = &parsed.images[0].mipmaps[0];
    assert_eq!(mipmap.stored_length, length);
    assert_eq!(mipmap.decompressed_length, i32::MAX as usize);
    assert!(mipmap.bytes.is_none());

    for field in [expanded, stored] {
        let mut negative = header.clone();
        negative[field..field + 4].copy_from_slice(&(-1i32).to_le_bytes());
        let error = read_tex(&mut Cursor::new(negative), false, DecompressMode::None).unwrap_err();
        assert!(error.to_string().starts_with("Invalid count -1"));
    }

    header[lz4..expanded].copy_from_slice(&1i32.to_le_bytes());
    for field in [stored, expanded] {
        let mut oversized = header.clone();
        oversized[expanded..stored].copy_from_slice(&0i32.to_le_bytes());
        oversized[field..field + 4].copy_from_slice(&(length as i32).to_le_bytes());
        let error = read_tex(&mut Cursor::new(oversized), false, DecompressMode::None).unwrap_err();
        assert_eq!(error.to_string(), format!("Invalid count {length}, maximum {MAXIMUM_MIPMAP_BYTE_COUNT}"));
    }
    tex.header.flags = TexFlags::IS_VIDEO_TEXTURE;
    tex.images[0].mipmaps[0].lz4 = true;
    assert!(write_tex(&mut io::sink(), &tex).is_err());
    assert!(pixel_bytes(8192, 8192, 4).is_err());
}

#[test]
fn v4_video_payload_over_250_mb_can_be_written_and_extracted() {
    let root = tempfile::tempdir().unwrap();
    let source = root.path().join("source");
    fs::create_dir(&source).unwrap();
    let tex_path = source.join("large-video.tex");
    let output = root.path().join("output");
    let length = MAXIMUM_MIPMAP_BYTE_COUNT + 1;
    let prefix = b"\0\0\0\x10ftypisom\0\0\0\0";
    let mut payload = vec![0u8; length];
    payload[..prefix.len()].copy_from_slice(prefix);
    payload[length - 1] = 42;
    let tex = video_bytes_to_tex(payload, Some(3840), Some(2160)).unwrap();
    write_tex(&mut File::create(&tex_path).unwrap(), &tex).unwrap();
    drop(tex);

    let parsed = read_tex(
        &mut File::open(&tex_path).unwrap(),
        false,
        DecompressMode::None,
    )
    .unwrap();
    let mipmap = &parsed.images[0].mipmaps[0];
    assert_eq!(parsed.image_format, FreeImageFormat::Mp4);
    assert_eq!(mipmap.stored_length, length);
    assert_eq!(mipmap.decompressed_length, length);
    assert!(!mipmap.lz4);

    let archive = root.path().join("large-video.mpkg");
    pack_directory(&source, &archive, &PackPackageOptions::default()).unwrap();
    extract_file(&request(&archive, &output)).unwrap();
    let mut video = File::open(output.join("large-video.mp4")).unwrap();
    assert_eq!(video.metadata().unwrap().len(), length as u64);
    assert_eq!(read_bytes(&mut video, prefix.len()).unwrap(), prefix);
    video.seek(SeekFrom::End(-1)).unwrap();
    assert_eq!(read_bytes(&mut video, 1).unwrap(), [42]);
}

#[test]
fn v4_condition_json_reader_and_writer_enforce_independent_limit() {
    let mut tex = video_bytes_to_tex(b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec(), Some(1), Some(1)).unwrap();
    let condition = format!("{{}}{}", " ".repeat(MAXIMUM_CONDITION_JSON_LENGTH - 2));
    tex.images[0].mipmaps[0].condition_json = Some(condition);
    let mut bytes = serialized(&tex);
    let parsed = read_tex(&mut Cursor::new(&bytes), true, DecompressMode::None).unwrap();
    assert_eq!(
        parsed.images[0].mipmaps[0].condition_json,
        tex.images[0].mipmaps[0].condition_json
    );

    let condition = tex.images[0].mipmaps[0].condition_json.as_mut().unwrap();
    condition.push(' ');
    assert_eq!(
        write_tex(&mut io::sink(), &tex).unwrap_err().kind(),
        io::ErrorKind::InvalidData
    );
    let condition_start = bytes.windows(2).position(|window| window == b"{}").unwrap();
    bytes.insert(condition_start, b' ');
    let error = read_tex(&mut Cursor::new(bytes), false, DecompressMode::None).unwrap_err();
    assert_eq!(error.to_string(), "Unterminated or oversized string");
}

#[test]
fn packing_rejects_same_path_and_preserves_existing_output_on_error() {
    let root = tempfile::tempdir().unwrap();
    let source = root.path().join("source.mp4");
    let original = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00";
    fs::write(&source, original).unwrap();
    let alias = root.path().join(".").join("source.mp4");
    let error = pack_tex_file(&source, &alias, &PackTexOptions::default()).unwrap_err();
    assert_eq!(error.to_string(), "Input and output refer to the same file");
    assert_eq!(fs::read(&source).unwrap(), original);

    let output = root.path().join("existing.tex");
    fs::write(&output, b"previous TEX").unwrap();
    let options = PackTexOptions { video_width: Some(i32::MAX as u32), ..PackTexOptions::default() };
    assert!(pack_tex_file(&source, &output, &options).is_err());
    assert_eq!(fs::read(&output).unwrap(), b"previous TEX");
    assert_eq!(fs::read_dir(root.path()).unwrap().count(), 2);
}

#[test]
fn pack_directory_skips_existing_output_inside_source() {
    let root = tempfile::tempdir().unwrap();
    let source = root.path();
    let output = source.join("archive.pkg");
    fs::write(source.join("payload.bin"), b"payload").unwrap();
    fs::write(&output, b"previous archive").unwrap();

    let invalid = PackPackageOptions { magic: Some("x".repeat(33)), ..PackPackageOptions::default() };
    assert!(pack_directory(source, &output, &invalid).is_err());
    assert_eq!(fs::read(&output).unwrap(), b"previous archive");
    assert_eq!(fs::read_dir(source).unwrap().count(), 2);

    let report = pack_directory(source, &output, &PackPackageOptions::default()).unwrap();
    assert_eq!(report.entries, 1);
    let archive = read_package(&mut File::open(&output).unwrap(), true).unwrap();
    assert_eq!(archive.entries[0].path, "payload.bin");
    assert_eq!(archive.entries[0].bytes.as_deref(), Some(b"payload".as_slice()));
}

#[test]
fn media_batch_conflicts_preserve_outputs_and_report_sizes() {
    use crate::pack::{pack_media_batch, ConflictPolicy};
    let root = tempfile::tempdir().unwrap();
    let source = root.path().join("image.png");
    let output = root.path().join("output");
    image::RgbaImage::from_pixel(4, 4, image::Rgba([1, 2, 3, 255])).save(&source).unwrap();
    let original = pack_media_batch(&[source.clone()], &output, &PackTexOptions::default(), ConflictPolicy::Skip, None, &mut |_| {}).unwrap();
    assert_eq!(original.completed, 1);
    assert_eq!(original.input_bytes, fs::metadata(&source).unwrap().len());
    let target = output.join("image.tex");
    assert_eq!(original.output_bytes, fs::metadata(&target).unwrap().len());
    let bytes = fs::read(&target).unwrap();
    let skipped = pack_media_batch(&[source.clone()], &output, &PackTexOptions::default(), ConflictPolicy::Skip, None, &mut |_| {}).unwrap();
    assert_eq!(skipped.skipped, 1);
    let renamed = pack_media_batch(&[source], &output, &PackTexOptions::default(), ConflictPolicy::Rename, None, &mut |_| {}).unwrap();
    assert_eq!(renamed.completed, 1);
    assert_eq!(fs::read(output.join("image_1.tex")).unwrap(), bytes);
    assert_eq!(fs::read(target).unwrap(), bytes);
}

#[test]
fn packed_archive_reports_verified_size_and_rejects_truncation() {
    let root = tempfile::tempdir().unwrap();
    let dir = root.path().join("input");
    fs::create_dir(&dir).unwrap();
    fs::write(dir.join("a.txt"), b"hello").unwrap();
    let output = root.path().join("output.pkg");
    let report = pack_directory(&dir, &output, &PackPackageOptions::default()).unwrap();
    assert!(report.verified);
    assert_eq!(report.payload_bytes, 5);
    let checked = crate::pack::verify_package(&output).unwrap();
    assert_eq!(checked.bytes, report.output_bytes);
    assert_eq!(checked.entries, 1);
    assert_eq!(checked.sha256.len(), 64);
    let file = std::fs::OpenOptions::new().write(true).open(&output).unwrap();
    file.set_len(checked.bytes - 1).unwrap();
    assert!(crate::pack::verify_package(&output).is_err());
}

#[cfg(windows)]
#[test]
fn pack_directory_skips_junction_entries_and_rejects_junction_root() {
    let root = tempfile::tempdir().unwrap();
    let source = root.path().join("source");
    let outside = root.path().join("outside");
    fs::create_dir(&source).unwrap();
    fs::create_dir(&outside).unwrap();
    fs::write(source.join("inside.bin"), b"inside").unwrap();
    fs::write(outside.join("outside.bin"), b"outside").unwrap();

    let junction = source.join("junction");
    let created = std::process::Command::new("cmd.exe")
        .args(["/d", "/c", "mklink", "/J"])
        .arg(&junction)
        .arg(&outside)
        .output()
        .unwrap();
    assert!(created.status.success(), "{created:?}");
    // Remove the junction itself before the temp directory is cleaned up.
    let output = root.path().join("archive.pkg");
    let from_link = pack_directory(&junction, &output, &PackPackageOptions::default());
    // Packing the real root must never include the outside file.
    let from_root = pack_directory(&source, &output, &PackPackageOptions::default());
    fs::remove_dir(&junction).unwrap();
    assert_eq!(from_link.unwrap_err().kind(), io::ErrorKind::InvalidData);
    assert_eq!(from_root.unwrap().entries, 1);
    let archive = read_package(&mut File::open(output).unwrap(), false).unwrap();
    assert_eq!(archive.entries[0].path, "inside.bin");
}

#[test]
fn package_tex_conversion_cannot_read_past_entry_into_next_payload() {
    let root = tempfile::tempdir().unwrap();
    let input = root.path().join("section.pkg");
    let output = root.path().join("extracted");
    let mut tex = serialized(&texture(TexImageContainerVersion::V2, TexFormat::R8, &[40; 16]));
    let tail = tex.split_off(tex.len() - 16);
    package(&input, vec![
        PackageEntry::new("truncated.tex".into(), tex),
        PackageEntry::new("tail.bin".into(), tail.clone()),
    ]);
    extract_file(&request(&input, &output)).unwrap();
    assert!(!output.join("truncated.png").exists());
    assert_eq!(fs::read(output.join("tail.bin")).unwrap(), tail);
}

#[test]
fn raw_v4_marker_one_video_uses_v4_mipmap_layout() {
    let payload = b"\x00\x00\x00\x10ftypmp41\x00\x00\x00\x00";
    let mut bytes = b"TEXV0005\0TEXI0001\0".to_vec();
    for value in [0i32, 32, 4, 2, 4, 2, 0] {
        bytes.extend_from_slice(&value.to_le_bytes());
    }
    bytes.extend_from_slice(b"TEXB0004\0");
    for value in [1i32, -1, 1, 1, 1, 2] {
        bytes.extend_from_slice(&value.to_le_bytes());
    }
    bytes.extend_from_slice(b"{}\0");
    for value in [1i32, 4, 2, 0, 16, 16] {
        bytes.extend_from_slice(&value.to_le_bytes());
    }
    bytes.extend_from_slice(payload);
    let tex = read_conversion_tex(&mut Cursor::new(bytes)).unwrap();
    assert_eq!(tex.version, TexImageContainerVersion::V4);
    assert_eq!(tex.image_format, FreeImageFormat::Mp4);
    assert_eq!(tex.images[0].mipmaps[0].condition_json.as_deref(), Some("{}"));
    let video = convert_tex(&tex).unwrap();
    assert_eq!(video.extension, "mp4");
    assert_eq!(video.bytes.as_ref(), payload);
}

#[test]
fn android_v4_marker_zero_video_uses_v3_mipmap_layout() {
    let payload = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00";
    let mut bytes = b"TEXV0005\0TEXI0001\0".to_vec();
    // The Android fixture sets IS_VIDEO_TEXTURE and CLAMP_UVS on an RGBA8888 TEX.
    for value in [0i32, 34, 4, 2, 4, 2, 0] {
        bytes.extend_from_slice(&value.to_le_bytes());
    }
    bytes.extend_from_slice(b"TEXB0004\0");
    // One image, Unknown image format, video marker zero, one mipmap.
    for value in [1i32, -1, 0, 1] {
        bytes.extend_from_slice(&value.to_le_bytes());
    }
    for value in [4i32, 2, 0, 16, 16] {
        bytes.extend_from_slice(&value.to_le_bytes());
    }
    bytes.extend_from_slice(payload);

    let tex = read_conversion_tex(&mut Cursor::new(&bytes)).unwrap();
    assert_eq!(tex.version, TexImageContainerVersion::V4);
    assert_eq!(tex.image_format, FreeImageFormat::Unknown);
    assert_eq!(
        tex.header.flags.0,
        TexFlags::IS_VIDEO_TEXTURE.0 | TexFlags::CLAMP_UVS.0
    );
    let mipmap = &tex.images[0].mipmaps[0];
    assert_eq!(mipmap.format, MipmapFormat::Rgba8888);
    assert!(mipmap.condition_json.is_none());
    let video = convert_tex(&tex).unwrap();
    assert_eq!(video.extension, "mp4");
    assert_eq!(video.bytes.as_ref(), payload);
    assert_eq!(serialized(&tex), bytes);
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
fn mobile_staging_prefers_original_asset_over_tex_conversion() {
    let temp = tempfile::tempdir().unwrap();
    let archive = temp.path().join("source.pkg");
    let encoded_texture = serialized(&texture(
        TexImageContainerVersion::V1,
        TexFormat::R8,
        &[80; 16],
    ));
    package(
        &archive,
        vec![
            PackageEntry::new("assets/sample.tex".into(), encoded_texture),
            PackageEntry::new("assets/sample.png".into(), b"original".to_vec()),
        ],
    );
    let output = temp.path().join("output");
    let mut request = request(&archive, &output);
    request.overwrite = false;
    let mut progress = Vec::new();
    let summary = extract_file_preserving_entries(
        &request,
        File::open(&archive).unwrap(),
        None,
        &mut |event| progress.push((event.current, event.total)),
    )
    .unwrap();
    assert_eq!(progress, [(1, 2), (2, 2)]);
    assert_eq!(summary.extracted_files.len(), 1);
    assert_eq!(
        fs::read(output.join("assets/sample.png")).unwrap(),
        b"original"
    );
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
    let mut embedded = texture(V4, TexFormat::R8, &png_bytes);
    embedded.image_format = FreeImageFormat::Png;
    embedded.images[0].mipmaps[0].format = MipmapFormat::Image(FreeImageFormat::Png);
    let embedded = serialized(&embedded);
    let mut mp4 = texture(
        V4,
        TexFormat::Rgba8888,
        b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00",
    );
    mp4.header.flags = TexFlags::IS_VIDEO_TEXTURE;
    mp4.image_format = FreeImageFormat::Mp4;
    mp4.images[0].mipmaps[0].format = MipmapFormat::Mp4;
    mp4.images[0].mipmaps[0].condition_json = Some("{}".into());
    let mp4 = serialized(&mp4);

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

#[test]
fn texture_v4_writer_round_trips_mp4_and_non_mp4_containers() {
    let mp4_payload = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec();
    let mut mp4_tex = texture(TexImageContainerVersion::V4, TexFormat::Rgba8888, &mp4_payload);
    mp4_tex.header.flags = TexFlags::IS_VIDEO_TEXTURE;
    mp4_tex.image_format = FreeImageFormat::Mp4;
    mp4_tex.images[0].mipmaps[0].format = MipmapFormat::Mp4;
    mp4_tex.images[0].mipmaps[0].condition_json = Some(r#"{"video":true}"#.into());
    let mp4_bytes = serialized(&mp4_tex);
    let parsed_mp4 = read_tex(&mut Cursor::new(&mp4_bytes), true, DecompressMode::None).unwrap();
    assert_eq!(parsed_mp4.version, TexImageContainerVersion::V4);
    assert_eq!(parsed_mp4.image_format, FreeImageFormat::Mp4);
    assert_eq!(
        parsed_mp4.images[0].mipmaps[0].condition_json.as_deref(),
        Some(r#"{"video":true}"#)
    );
    assert_eq!(serialized(&parsed_mp4), mp4_bytes);

    let png_bytes = convert_tex(&texture(
        TexImageContainerVersion::V1,
        TexFormat::R8,
        &[64; 16],
    ))
    .unwrap()
    .bytes
    .into_owned();
    let mut non_mp4 = texture(TexImageContainerVersion::V4, TexFormat::Rgba8888, &png_bytes);
    non_mp4.image_format = FreeImageFormat::Png;
    non_mp4.images[0].mipmaps[0].format = MipmapFormat::Image(FreeImageFormat::Png);
    let non_mp4_bytes = serialized(&non_mp4);
    let parsed_non_mp4 =
        read_tex(&mut Cursor::new(&non_mp4_bytes), true, DecompressMode::None).unwrap();
    assert_eq!(parsed_non_mp4.version, TexImageContainerVersion::V4);
    assert_eq!(parsed_non_mp4.image_format, FreeImageFormat::Png);
    assert!(parsed_non_mp4.images[0].mipmaps[0].condition_json.is_none());
    assert_eq!(serialized(&parsed_non_mp4), non_mp4_bytes);
}

#[test]
fn smaller_and_mixed_mipmaps_resize_to_header_dimensions() {
    for (format, mip_w, mip_h, img_w, img_h, mut bytes) in [
        (TexFormat::Rgba8888, 2, 2, 6, 4, vec![200u8; 2 * 2 * 4]),
        (TexFormat::R8, 2, 2, 5, 3, vec![120u8; 2 * 2]),
        (TexFormat::Rg88, 2, 2, 4, 6, vec![90u8; 2 * 2 * 2]),
        (TexFormat::Rgba8888, 4, 2, 3, 5, vec![180u8; 4 * 2 * 4]),
    ] {
        let has_padded_columns = mip_w > img_w && mip_h < img_h;
        if has_padded_columns {
            for (index, pixel) in bytes.chunks_exact_mut(4).enumerate() {
                let color = if index % 4 == 3 { [255, 0, 0, 255] } else { [0, 255, 0, 255] };
                pixel.copy_from_slice(&color);
            }
        }
        let tex = Tex {
            header: TexHeader {
                format,
                flags: TexFlags::NONE,
                texture_width: mip_w,
                texture_height: mip_h,
                image_width: img_w,
                image_height: img_h,
                unknown: 0,
            },
            version: TexImageContainerVersion::V2,
            image_format: FreeImageFormat::Unknown,
            images: vec![TexImage {
                mipmaps: vec![TexMipmap {
                    width: mip_w,
                    height: mip_h,
                    format: MipmapFormat::from_tex(format, FreeImageFormat::Unknown),
                    lz4: false,
                    decompressed_length: bytes.len(),
                    stored_length: bytes.len(),
                    condition_json: None,
                    bytes: Some(bytes),
                }],
            }],
            animation: None,
        };
        let converted = convert_tex(&tex).unwrap();
        assert_eq!(converted.extension, "png");
        let decoded = image::load_from_memory(&converted.bytes).unwrap();
        assert_eq!((decoded.width(), decoded.height()), (img_w, img_h));
        if has_padded_columns {
            for pixel in decoded.to_rgba8().pixels() {
                assert_eq!(pixel.0[0], 0);
                assert!(pixel.0[1] >= 254);
            }
        }
    }

    let mut invalid_zero = texture(TexImageContainerVersion::V2, TexFormat::R8, &[50; 16]);
    invalid_zero.header.image_width = 0;
    assert!(convert_tex(&invalid_zero).is_err());

    // Downscaled POT-padded mobile texture: active region [0..2, 0..2] is red,
    // padding [2..4, ..] and [.., 2..4] is transparent black. Resizing should crop
    // proportional padding before upscaling to image_width x image_height.
    let mut padded_mip = vec![0u8; 4 * 4 * 4];
    for y in 0..2 {
        for x in 0..2 {
            let i = (y * 4 + x) * 4;
            padded_mip[i..i + 4].copy_from_slice(&[255, 0, 0, 255]);
        }
    }
    let padded_tex = Tex {
        header: TexHeader {
            format: TexFormat::Rgba8888,
            flags: TexFlags::NONE,
            texture_width: 8,
            texture_height: 8,
            image_width: 4,
            image_height: 4,
            unknown: 0,
        },
        version: TexImageContainerVersion::V2,
        image_format: FreeImageFormat::Unknown,
        images: vec![TexImage {
            mipmaps: vec![TexMipmap {
                width: 4,
                height: 4,
                format: MipmapFormat::Rgba8888,
                lz4: false,
                decompressed_length: padded_mip.len(),
                stored_length: padded_mip.len(),
                condition_json: None,
                bytes: Some(padded_mip),
            }],
        }],
        animation: None,
    };
    let padded_png = image::load_from_memory(&convert_tex(&padded_tex).unwrap().bytes)
        .unwrap()
        .into_rgba8();
    assert_eq!(padded_png.dimensions(), (4, 4));
    assert_eq!(padded_png.get_pixel(3, 3).0, [255, 0, 0, 255]);
}

#[test]
fn etc2_rgb8_etc2_rgba8_rgb888_and_dxt1a_decode_to_rgba_png() {
    // Individual-mode ETC2 RGB block: red = (15<<4)|15 = 0xFF, green = 0, blue = 0,
    // table=0, diff=0, flip=0, all pixel indices = 0 (delta +2 -> clamped 255, 2, 2).
    let etc2_rgb_block = [0xFFu8, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00];
    // EAC alpha block: base=0x80, mul=0, table=0, all indices=0 -> constant alpha ~128.
    let eac_alpha_block = [0x80u8, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00];
    let etc2_rgba_block = [eac_alpha_block.as_slice(), &etc2_rgb_block].concat();

    for (format, block, expected_alpha) in [
        (TexFormat::Etc2Rgb8, etc2_rgb_block.as_slice(), 255u8),
        (TexFormat::Etc2Rgba8, etc2_rgba_block.as_slice(), 128u8),
    ] {
        let mut tex = Tex {
            header: TexHeader {
                format,
                flags: TexFlags::NONE,
                texture_width: 8,
                texture_height: 8,
                image_width: 8,
                image_height: 8,
                unknown: 0,
            },
            version: TexImageContainerVersion::V4,
            image_format: FreeImageFormat::Unknown,
            images: vec![TexImage {
                mipmaps: vec![TexMipmap {
                    width: 4,
                    height: 4,
                    format: MipmapFormat::from_tex(format, FreeImageFormat::Unknown),
                    lz4: false,
                    decompressed_length: block.len(),
                    stored_length: block.len(),
                    condition_json: None,
                    bytes: Some(block.to_vec()),
                }],
            }],
            animation: None,
        };
        compress_mipmap(&mut tex.images[0].mipmaps[0]).unwrap();
        let bytes = serialized(&tex);
        let decoded = read_conversion_tex(&mut Cursor::new(&bytes)).unwrap();
        let png = image::load_from_memory(&convert_tex(&decoded).unwrap().bytes)
            .unwrap()
            .into_rgba8();
        assert_eq!(png.dimensions(), (8, 8));
        let [r, g, b, a] = png.get_pixel(0, 0).0;
        assert!(r > 240 && g < 16 && b < 16, "unexpected RGB: {:?}", [r, g, b, a]);
        assert!((i16::from(a) - i16::from(expected_alpha)).abs() <= 4, "alpha={a}");
    }

    // RGB888 raw pixels
    let rgb_tex = texture(TexImageContainerVersion::V2, TexFormat::Rgb888, &[10, 20, 30].repeat(16));
    let rgb_png = image::load_from_memory(&convert_tex(&rgb_tex).unwrap().bytes)
        .unwrap()
        .into_rgba8();
    assert_eq!(rgb_png.dimensions(), (3, 2));
    assert_eq!(rgb_png.get_pixel(0, 0).0, [10, 20, 30, 255]);

    // DXT1a (format = 12)
    let dxt1a_block = [0xe0, 0x07, 0x00, 0xf8, 0xe4, 0xe4, 0xe4, 0xe4];
    let mut dxt1a_tex = texture(TexImageContainerVersion::V3, TexFormat::Dxt1a, &dxt1a_block);
    dxt1a_tex.header.image_width = 4;
    dxt1a_tex.header.image_height = 4;
    let dxt1a_bytes = serialized(&dxt1a_tex);
    let dxt1a = read_conversion_tex(&mut Cursor::new(&dxt1a_bytes)).unwrap();
    let dxt1a_png = image::load_from_memory(&convert_tex(&dxt1a).unwrap().bytes)
        .unwrap()
        .into_rgba8();
    assert_eq!(dxt1a_png.dimensions(), (4, 4));
    assert_eq!(dxt1a_png.get_pixel(0, 0).0, [0, 255, 0, 255]);
    assert_eq!(dxt1a_png.get_pixel(3, 0).0[3], 0);
}

#[test]
fn pack_directory_auto_detects_pkg_and_mpkg_and_extracts_mpkg_unicode_entries() {
    let temporary = tempfile::tempdir().unwrap();
    let empty_dir = temporary.path().join("empty");
    fs::create_dir(&empty_dir).unwrap();
    assert!(pack_directory(
        &empty_dir,
        &temporary.path().join("empty.mpkg"),
        &PackPackageOptions::default(),
    )
    .is_err());

    let source_dir = temporary.path().join("source");
    fs::create_dir_all(source_dir.join("壁纸/材质")).unwrap();
    let tex_bytes = serialized(&texture(
        TexImageContainerVersion::V2,
        TexFormat::R8,
        &[77; 16],
    ));
    fs::write(source_dir.join("壁纸/材质/前景.tex"), &tex_bytes).unwrap();
    fs::write(source_dir.join("场景配置.json"), r#"{"name":"中文"}"#.as_bytes()).unwrap();

    let pkg_path = temporary.path().join("desktop.pkg");
    let pkg_report =
        pack_directory(&source_dir, &pkg_path, &PackPackageOptions::default()).unwrap();
    assert_eq!(pkg_report.magic, PKG_MAGIC);
    assert_eq!(pkg_report.entries, 2);
    assert_eq!(inspect_package(&pkg_path).unwrap().magic, PKG_MAGIC);

    let mpkg_path = temporary.path().join("android.mpkg");
    let mpkg_report =
        pack_directory(&source_dir, &mpkg_path, &PackPackageOptions::default()).unwrap();
    assert_eq!(mpkg_report.magic, MPKG_MAGIC);
    assert_eq!(mpkg_report.entries, 2);
    assert_eq!(inspect_package(&mpkg_path).unwrap().magic, MPKG_MAGIC);

    let forced_mpkg = temporary.path().join("forced.pkg");
    let forced_report = pack_directory(
        &source_dir,
        &forced_mpkg,
        &PackPackageOptions {
            magic: None,
            mpkg: true,
        },
    )
    .unwrap();
    assert_eq!(forced_report.magic, MPKG_MAGIC);

    let custom_magic = temporary.path().join("custom.pkg");
    let custom_report = pack_directory(
        &source_dir,
        &custom_magic,
        &PackPackageOptions {
            magic: Some("PKGV0001".into()),
            mpkg: true,
        },
    )
    .unwrap();
    assert_eq!(custom_report.magic, "PKGV0001");

    let extracted = temporary.path().join("extracted-mpkg");
    extract_file(&request(&mpkg_path, &extracted)).unwrap();
    assert_eq!(
        fs::read(extracted.join("场景配置.json")).unwrap(),
        r#"{"name":"中文"}"#.as_bytes()
    );
    let png = image::open(extracted.join("壁纸/材质/前景.png"))
        .unwrap()
        .into_luma8();
    assert_eq!(png.dimensions(), (3, 2));
    assert_eq!(png.into_raw(), [77; 6]);
}

fn synthetic_mp4_with_dimensions(width: u32, height: u32) -> Vec<u8> {
    let wrap_box = |kind: &[u8; 4], payload: &[u8]| {
        let mut out = ((payload.len() + 8) as u32).to_be_bytes().to_vec();
        out.extend_from_slice(kind);
        out.extend_from_slice(payload);
        out
    };
    let make_track = |handler: &[u8; 4], width: u32, height: u32| {
        let mut tkhd_payload = [0u8; 84];
        tkhd_payload[76..80].copy_from_slice(&(width << 16).to_be_bytes());
        tkhd_payload[80..84].copy_from_slice(&(height << 16).to_be_bytes());
        let mut hdlr_payload = [0u8; 12];
        hdlr_payload[8..12].copy_from_slice(handler);
        let mut track = wrap_box(b"tkhd", &tkhd_payload);
        track.extend_from_slice(&wrap_box(b"mdia", &wrap_box(b"hdlr", &hdlr_payload)));
        wrap_box(b"trak", &track)
    };
    let mut tracks = make_track(b"soun", 32, 16);
    tracks.extend_from_slice(&make_track(b"vide", width, height));
    let moov = wrap_box(b"moov", &tracks);
    let mut mp4 = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec();
    mp4.extend_from_slice(&moov);
    mp4
}

#[test]
fn mp4_packing_checks_ftyp_and_ignores_truncated_dimension_boxes() {
    for bytes in [b"\x00\x00\x00\x0cftyp".as_slice(), b"\x00\x00\x00\x10ftypwebm", b"\x00\x00\x00\x10junkisom"] {
        let error = video_bytes_to_tex(bytes.to_vec(), Some(1), Some(1)).unwrap_err();
        assert_eq!(error.to_string(), "Expected MP4 magic header");
    }
    let mut mp4 = synthetic_mp4_with_dimensions(1280, 720);
    let valid = video_bytes_to_tex(mp4.clone(), None, None).unwrap();
    assert_eq!((valid.header.image_width, valid.header.image_height), (1280, 720));
    let length = (mp4.len() - 16 + 1) as u32;
    mp4[16..20].copy_from_slice(&length.to_be_bytes());
    let truncated = video_bytes_to_tex(mp4, None, None).unwrap();
    assert_eq!((truncated.header.image_width, truncated.header.image_height), (1920, 1080));

    let root = tempfile::tempdir().unwrap();
    let webm = root.path().join("video.webm");
    fs::write(&webm, b"not MP4").unwrap();
    let error = pack_tex_file(&webm, &root.path().join("video.tex"), &PackTexOptions::default()).unwrap_err();
    assert_eq!(error.to_string(), "Only MP4 video can be packed into TEX");
}

#[test]
fn pack_tex_round_trips_png_jpeg_gif_and_video() {
    let temporary = tempfile::tempdir().unwrap();
    let sample = RgbaImage::from_fn(3, 2, |x, y| {
        Rgba([(x * 60 + 20) as u8, (y * 100 + 30) as u8, 180, 255])
    });

    // PNG -> RGBA8888 (LZ4), R8, RG88
    let png_path = temporary.path().join("sample.png");
    sample.save(&png_path).unwrap();
    for (format, lz4) in [
        (TexFormat::Rgba8888, false),
        (TexFormat::Rgba8888, true),
        (TexFormat::Rgb888, false),
        (TexFormat::Rgb888, true),
        (TexFormat::R8, false),
        (TexFormat::Rg88, true),
    ] {
        let tex_path = temporary.path().join(format!("out-{format:?}-{lz4}.tex"));
        pack_tex_file(
            &png_path,
            &tex_path,
            &PackTexOptions {
                format,
                lz4,
                ..PackTexOptions::default()
            },
        )
        .unwrap();
        let meta = inspect_tex(&tex_path).unwrap();
        assert_eq!(meta.header.format, format);
        assert_eq!((meta.header.texture_width, meta.header.texture_height), (4, 2));
        assert_eq!((meta.header.image_width, meta.header.image_height), (3, 2));
        assert_eq!(meta.images[0].mipmaps[0].lz4, lz4);
        let decoded = read_conversion_tex(&mut File::open(&tex_path).unwrap()).unwrap();
        let converted = convert_tex(&decoded).unwrap();
        assert_eq!(converted.extension, "png");
        let round_tripped = image::load_from_memory(&converted.bytes)
            .unwrap()
            .into_rgba8();
        assert_eq!(round_tripped.dimensions(), (3, 2));
        if matches!(format, TexFormat::Rgba8888 | TexFormat::Rgb888) {
            assert_eq!(round_tripped, sample);
        }
    }

    // JPEG -> TEX
    let jpg_path = temporary.path().join("photo.jpg");
    image::DynamicImage::ImageRgba8(sample.clone())
        .into_rgb8()
        .save(&jpg_path)
        .unwrap();
    let jpg_tex = temporary.path().join("photo.tex");
    pack_tex_file(&jpg_path, &jpg_tex, &PackTexOptions::default()).unwrap();
    let jpg_meta = inspect_tex(&jpg_tex).unwrap();
    assert_eq!((jpg_meta.header.image_width, jpg_meta.header.image_height), (3, 2));

    // Animated GIF -> multi-frame TEX -> GIF and no_gif static mode
    let gif_path = temporary.path().join("anim.gif");
    {
        let mut encoder = image::codecs::gif::GifEncoder::new(File::create(&gif_path).unwrap());
        let frame1 = RgbaImage::from_pixel(3, 2, Rgba([255, 0, 0, 255]));
        let frame2 = RgbaImage::from_pixel(3, 2, Rgba([0, 0, 255, 255]));
        encoder
            .encode_frame(Frame::from_parts(
                frame1,
                0,
                0,
                Delay::from_numer_denom_ms(120, 1),
            ))
            .unwrap();
        encoder
            .encode_frame(Frame::from_parts(
                frame2,
                0,
                0,
                Delay::from_numer_denom_ms(250, 1),
            ))
            .unwrap();
    }
    let gif_tex_path = temporary.path().join("anim.tex");
    pack_tex_file(
        &gif_path,
        &gif_tex_path,
        &PackTexOptions {
            lz4: true,
            ..PackTexOptions::default()
        },
    )
    .unwrap();
    let gif_tex = read_conversion_tex(&mut File::open(&gif_tex_path).unwrap()).unwrap();
    assert!(gif_tex.header.flags.contains(TexFlags::IS_GIF));
    assert_eq!(gif_tex.images.len(), 2);
    let converted_gif = convert_tex(&gif_tex).unwrap();
    assert_eq!(converted_gif.extension, "gif");
    let frames = read_gif(&converted_gif.bytes);
    assert_eq!(frames.len(), 2);
    assert_eq!(frames[0].0, (120, 1));
    assert_eq!(frames[1].0, (250, 1));

    let static_gif_tex = temporary.path().join("static-gif.tex");
    pack_tex_file(
        &gif_path,
        &static_gif_tex,
        &PackTexOptions {
            no_gif: true,
            ..PackTexOptions::default()
        },
    )
    .unwrap();
    assert!(!inspect_tex(&static_gif_tex)
        .unwrap()
        .header
        .flags
        .contains(TexFlags::IS_GIF));

    // MP4 video -> V4 video TEX with auto-probed dimensions -> extracted MP4
    let mp4_bytes = synthetic_mp4_with_dimensions(1280, 720);
    let mp4_path = temporary.path().join("clip.mp4");
    fs::write(&mp4_path, &mp4_bytes).unwrap();
    let video_tex_path = temporary.path().join("clip.tex");
    pack_tex_file(&mp4_path, &video_tex_path, &PackTexOptions::default()).unwrap();
    let video_meta = inspect_tex(&video_tex_path).unwrap();
    assert_eq!(video_meta.version, TexImageContainerVersion::V4);
    assert_eq!(video_meta.image_format, FreeImageFormat::Mp4);
    assert!(video_meta.header.flags.contains(TexFlags::IS_VIDEO_TEXTURE));
    assert_eq!(
        (video_meta.header.image_width, video_meta.header.image_height),
        (1280, 720)
    );
    assert_eq!(
        (
            video_meta.header.texture_width,
            video_meta.header.texture_height
        ),
        (2048, 1024)
    );
    let video_out = temporary.path().join("video-out");
    extract_file(&request(&video_tex_path, &video_out)).unwrap();
    assert_eq!(fs::read(video_out.join("clip.mp4")).unwrap(), mp4_bytes);

    // Fallback default dimensions when video container has no tkhd
    let fallback =
        video_bytes_to_tex(b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec(), None, None)
            .unwrap();
    assert_eq!(
        (fallback.header.image_width, fallback.header.image_height),
        (1920, 1080)
    );
}

#[test]
fn extract_file_with_hooks_reports_progress_files_and_supports_cancellation() {
    use std::sync::atomic::{AtomicBool, Ordering};

    let root = tempfile::tempdir().unwrap();
    let archive = root.path().join("sample.mpkg");
    package(
        &archive,
        vec![
            PackageEntry::new("a/first.txt".into(), b"one".to_vec()),
            PackageEntry::new("b/second.txt".into(), b"two".to_vec()),
            PackageEntry::new("c/third.txt".into(), b"three".to_vec()),
        ],
    );

    let output = root.path().join("out");
    let mut seen = Vec::new();
    let summary = extract_file_with_hooks(&request(&archive, &output), None, &mut |progress| {
        seen.push((progress.current, progress.total, progress.entry_path.to_owned()));
    })
    .unwrap();

    assert_eq!(
        seen,
        vec![
            (1, 3, "a/first.txt".to_owned()),
            (2, 3, "b/second.txt".to_owned()),
            (3, 3, "c/third.txt".to_owned()),
        ]
    );
    assert_eq!(summary.extracted_files.len(), 3);
    assert!(summary.extracted_files.iter().all(|path| path.is_file()));

    let cancel = AtomicBool::new(false);
    let cancel_out = root.path().join("cancelled");
    let mut steps = 0usize;
    let error = extract_file_with_hooks(
        &request(&archive, &cancel_out),
        Some(&cancel),
        &mut |progress| {
            steps += 1;
            if progress.current == 1 {
                cancel.store(true, Ordering::Relaxed);
            }
        },
    )
    .unwrap_err();
    assert_eq!(error.kind(), io::ErrorKind::Interrupted);
    assert_eq!(steps, 1);
    assert!(!cancel_out.join("a/first.txt").exists());
}

#[test]
fn inspect_package_summary_reads_embedded_project_json_and_preview() {
    let root = tempfile::tempdir().unwrap();
    let archive = root.path().join("wallpaper.mpkg");
    let project_json = "\u{feff}{\"title\":\"Warm Scene\",\"preview\":\"thumb.gif\"}";
    package(
        &archive,
        vec![
            PackageEntry::new("project.json".into(), project_json.as_bytes().to_vec()),
            PackageEntry::new("thumb.gif".into(), b"GIF89a".to_vec()),
            PackageEntry::new("materials/bg.tex".into(), vec![0u8; 16]),
        ],
    );

    let summary = info::inspect_package_summary(&archive).unwrap();
    assert_eq!(summary.magic, "PKGV0001");
    assert_eq!(summary.entry_count, 3);
    assert_eq!(summary.tex_count, 1);
    assert!(summary.has_embedded_project_json);
    assert_eq!(
        summary.embedded_project_json.as_deref(),
        Some("{\"title\":\"Warm Scene\",\"preview\":\"thumb.gif\"}")
    );
    assert_eq!(summary.embedded_preview_entry.as_deref(), Some("thumb.gif"));

    let preview_out = root.path().join("cache/thumb.gif");
    assert!(
        package::extract_package_entry_to_file(&archive, "THUMB.GIF", &preview_out, 1024).unwrap()
    );
    assert_eq!(fs::read(&preview_out).unwrap(), b"GIF89a");
    assert!(
        !package::extract_package_entry_to_file(&archive, "missing.png", &preview_out, 1024)
            .unwrap()
    );
    assert_eq!(
        package::read_package_entry_by_name(&archive, "thumb.gif", 3)
            .unwrap_err()
            .kind(),
        io::ErrorKind::InvalidData
    );
}

#[test]
fn fallback_preview_selection_and_tex_preview_rendering_work_for_pkg_and_tex() {
    let root = tempfile::tempdir().unwrap();

    // Build a multi-mipmap RGBA8888 texture (16x16 mip0 + 8x8 mip1)
    let mip0 = [200u8, 80, 40, 255].repeat(16 * 16);
    let mip1 = [200u8, 80, 40, 255].repeat(8 * 8);
    let opaque_tex = Tex {
        header: TexHeader {
            format: TexFormat::Rgba8888,
            flags: TexFlags::NONE,
            texture_width: 16,
            texture_height: 16,
            image_width: 16,
            image_height: 12,
            unknown: 0,
        },
        version: TexImageContainerVersion::V3,
        image_format: FreeImageFormat::Unknown,
        images: vec![TexImage {
            mipmaps: vec![
                TexMipmap {
                    width: 16,
                    height: 16,
                    format: MipmapFormat::Rgba8888,
                    lz4: false,
                    decompressed_length: mip0.len(),
                    stored_length: mip0.len(),
                    condition_json: None,
                    bytes: Some(mip0),
                },
                TexMipmap {
                    width: 8,
                    height: 8,
                    format: MipmapFormat::Rgba8888,
                    lz4: false,
                    decompressed_length: mip1.len(),
                    stored_length: mip1.len(),
                    condition_json: None,
                    bytes: Some(mip1),
                },
            ],
        }],
        animation: None,
    };
    let tex_bytes = serialized(&opaque_tex);
    let tex_path = root.path().join("hero.tex");
    fs::write(&tex_path, &tex_bytes).unwrap();

    let tex_info = info::inspect_tex_summary(&tex_path).unwrap();
    assert_eq!(tex_info.width, 16);
    assert_eq!(tex_info.height, 12);
    assert_eq!(tex_info.format, "RGBA8888");
    assert_eq!(tex_info.mipmap_count, 2);
    assert!(!tex_info.is_gif);
    assert!(!tex_info.is_video);

    let preview = tex_converter::render_tex_preview(&mut Cursor::new(&tex_bytes), 720).unwrap();
    assert_eq!(preview.extension, "jpg");
    let decoded = image::load_from_memory(&preview.bytes).unwrap();
    assert_eq!(decoded.width(), 16);
    assert_eq!(decoded.height(), 12);

    // Build a standalone scene.pkg with NO preview.jpg, containing a large mask + effects + main background
    let pkg_path = root.path().join("scene.pkg");
    package(
        &pkg_path,
        vec![
            PackageEntry::new("effects/spark_particle.tex".into(), vec![0u8; 4096]),
            PackageEntry::new("materials/bg_mask.tex".into(), vec![0u8; 8192]),
            PackageEntry::new("materials/background.tex".into(), tex_bytes.clone()),
        ],
    );

    let pkg_info = info::inspect_package_summary(&pkg_path).unwrap();
    assert_eq!(pkg_info.embedded_preview_entry, None);
    assert_eq!(
        pkg_info.fallback_preview_entry.as_deref(),
        Some("materials/background.tex")
    );

    let pkg_preview = tex_converter::render_package_entry_preview(
        &pkg_path,
        "materials/background.tex",
        720,
        64 * 1024 * 1024,
    )
    .unwrap();
    assert_eq!(pkg_preview.extension, "jpg");
    let pkg_img = image::load_from_memory(&pkg_preview.bytes).unwrap();
    assert_eq!(pkg_img.width(), 16);
    assert_eq!(pkg_img.height(), 12);

    // Token-boundary auxiliary matching must NOT demote spring_bg / starry_sky / twilight_wallpaper
    let named_pkg = root.path().join("named.pkg");
    package(
        &named_pkg,
        vec![
            PackageEntry::new("materials/glow_particle.tex".into(), vec![0u8; 4096]),
            PackageEntry::new("materials/spring_bg.tex".into(), vec![0u8; 512]),
            PackageEntry::new("materials/starry_sky.tex".into(), vec![0u8; 256]),
        ],
    );
    let named_info = info::inspect_package_summary(&named_pkg).unwrap();
    assert_eq!(
        named_info.fallback_preview_entry.as_deref(),
        Some("materials/spring_bg.tex")
    );

    // Squashed texture (texture < image) must preserve target image aspect ratio
    let squashed_mip = [40u8, 120, 220, 255].repeat(8 * 8);
    let squashed_tex = Tex {
        header: TexHeader {
            format: TexFormat::Rgba8888,
            flags: TexFlags::NONE,
            texture_width: 8,
            texture_height: 8,
            image_width: 16,
            image_height: 8,
            unknown: 0,
        },
        version: TexImageContainerVersion::V3,
        image_format: FreeImageFormat::Unknown,
        images: vec![TexImage {
            mipmaps: vec![TexMipmap {
                width: 8,
                height: 8,
                format: MipmapFormat::Rgba8888,
                lz4: false,
                decompressed_length: squashed_mip.len(),
                stored_length: squashed_mip.len(),
                condition_json: None,
                bytes: Some(squashed_mip),
            }],
        }],
        animation: None,
    };
    let squashed_bytes = serialized(&squashed_tex);
    let squashed_preview =
        tex_converter::render_tex_preview(&mut Cursor::new(&squashed_bytes), 720).unwrap();
    let squashed_img = image::load_from_memory(&squashed_preview.bytes).unwrap();
    assert_eq!(squashed_img.width(), 16);
    assert_eq!(squashed_img.height(), 8);
}

fn small_gif_preview_texture() -> Tex {
    let mut gif = texture(
        TexImageContainerVersion::V3,
        TexFormat::Rgba8888,
        &[255, 0, 0, 255].repeat(16),
    );
    gif.header.flags = TexFlags::IS_GIF;
    let second_image = texture(
        TexImageContainerVersion::V3,
        TexFormat::Rgba8888,
        &[0, 255, 0, 255].repeat(16),
    )
    .images
    .pop()
    .unwrap();
    gif.images.push(second_image);
    gif.animation = Some(TexFrameInfoContainer {
        version: FrameVersion::V3,
        width: 1,
        height: 1,
        frames: (0..2)
            .map(|image_id| TexFrameInfo {
                image_id,
                time: 0.1,
                x: 0.0,
                y: 0.0,
                width: 1.0,
                width_y: 0.0,
                height_x: 0.0,
                height: 1.0,
            })
            .collect(),
    });
    gif
}

#[test]
fn gif_preview_loads_only_atlases_referenced_by_frames() {
    let mut gif = small_gif_preview_texture();
    let mut unused = texture(TexImageContainerVersion::V3, TexFormat::Rgba8888, &[0; 64])
        .images
        .pop()
        .unwrap();
    unused.mipmaps[0].width = 8192;
    unused.mipmaps[0].height = 8192;
    unused.mipmaps[0].lz4 = true;
    unused.mipmaps[0].decompressed_length = 80 * 1024 * 1024;
    gif.images.push(unused);
    let preview = tex_converter::render_tex_preview(&mut Cursor::new(serialized(&gif)), 720)
        .unwrap();
    assert_eq!(preview.extension, "gif");
    let frames = read_gif(&preview.bytes);
    assert_eq!(
        frames,
        vec![((100, 1), vec![255, 0, 0, 255]), ((100, 1), vec![0, 255, 0, 255])]
    );
}

#[test]
fn gif_preview_rejects_cumulative_atlas_pixels_before_decompression() {
    let mut gif = small_gif_preview_texture();
    for image in &mut gif.images {
        image.mipmaps[0].width = 4096;
        image.mipmaps[0].height = 4096;
    }
    let error = tex_converter::render_tex_preview(&mut Cursor::new(serialized(&gif)), 720)
        .err()
        .expect("combined atlases exceed the preview pixel budget");
    assert_eq!(error.to_string(), "TEX mipmaps exceed cumulative preview budget");
}

#[test]
fn gif_preview_rejects_single_and_cumulative_lz4_output_before_decompression() {
    let mut gif = small_gif_preview_texture();
    for image in &mut gif.images {
        image.mipmaps[0].lz4 = true;
        image.mipmaps[0].decompressed_length = 50 * 1024 * 1024;
    }
    let check = |gif: &Tex, expected| {
        let error = tex_converter::render_tex_preview(&mut Cursor::new(serialized(gif)), 720)
            .err()
            .expect("declared LZ4 output exceeds the preview budget");
        assert_eq!(error.to_string(), expected);
    };
    check(&gif, "TEX mipmaps exceed cumulative preview budget");
    gif.images[0].mipmaps[0].decompressed_length = 65 * 1024 * 1024;
    check(&gif, "TEX mipmap exceeds preview budget");
}

#[test]
fn package_tex_larger_than_whole_image_limit_renders_small_mipmap() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let mut tex = texture(TexImageContainerVersion::V1, TexFormat::Rgba8888, &[0; 4]);
    tex.header.texture_width = 8192;
    tex.header.texture_height = 4096;
    tex.header.image_width = 8192;
    tex.header.image_height = 4096;
    tex.images[0].mipmaps[0].width = 8192;
    tex.images[0].mipmaps[0].height = 4096;
    let first_payload = serialized(&tex).len() - 4;
    let small_payload = [240, 80, 12, 255].repeat(64 * 32);
    let mut small = texture(TexImageContainerVersion::V1, TexFormat::Rgba8888, &small_payload)
        .images.pop().unwrap().mipmaps.pop().unwrap();
    small.width = 64;
    small.height = 32;
    tex.images[0].mipmaps.push(small);
    let mut encoded = serialized(&tex);
    let large_mip_bytes = 8192u32 * 4096 * 4;
    encoded[first_payload - 4..first_payload].copy_from_slice(&large_mip_bytes.to_le_bytes());
    let length = u32::try_from(encoded.len() - 4).unwrap() + large_mip_bytes;
    let mut entry = PackageEntry::new("materials/main.tex".into(), Vec::new());
    entry.length = length;
    let mut package = Package { magic: PKG_MAGIC.into(), entries: vec![entry], data_start: 0 };
    let mut file = File::create(&path).unwrap();
    package::write_package_header(&mut file, &mut package).unwrap();
    file.write_all(&encoded[..first_payload]).unwrap();
    file.seek(SeekFrom::Current(i64::from(large_mip_bytes))).unwrap();
    file.write_all(&encoded[first_payload + 4..]).unwrap();
    drop(file);
    let max_bytes = 64 * 1024 * 1024;
    assert!(length as usize > max_bytes);
    let preview =
        tex_converter::render_package_entry_preview(&path, "materials/main.tex", 64, max_bytes)
            .unwrap();
    let image = image::load_from_memory(&preview.bytes).unwrap().into_rgb8();
    assert_eq!(image.dimensions(), (64, 32));
    let [r, g, b] = image.get_pixel(0, 0).0;
    assert!(r > 220 && (65..=95).contains(&g) && b < 30);
}

#[test]
fn package_binary_preview_still_obeys_whole_image_byte_limit() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let tex = texture(TexImageContainerVersion::V1, TexFormat::R8, &[80; 16]);
    let png = convert_tex(&tex).unwrap().bytes.into_owned();
    let limit = png.len() - 1;
    package(
        &path,
        vec![
            PackageEntry::new("preview.png".into(), png),
            PackageEntry::new("empty.tex".into(), Vec::new()),
        ],
    );
    for name in ["preview.png", "empty.tex"] {
        let result = tex_converter::render_package_entry_preview(&path, name, 720, limit);
        assert_eq!(
            result.err().expect("invalid entry size").to_string(),
            "Package preview entry size out of bounds"
        );
    }
}

#[test]
fn embedded_webp_and_oversized_gif_render_with_android_preview_bounds() {
    use image::codecs::{gif::GifEncoder, webp::WebPEncoder};
    use image::ImageEncoder;

    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("previews.mpkg");
    let mut webp = Vec::new();
    WebPEncoder::new_lossless(&mut webp)
        .write_image(&[80; 4 * 4 * 3], 4, 4, image::ExtendedColorType::Rgb8)
        .unwrap();
    let mut gif = Vec::new();
    GifEncoder::new(&mut gif)
        .encode_frame(image::Frame::new(image::RgbaImage::from_pixel(800, 400, image::Rgba([20, 40, 60, 255]))))
        .unwrap();
    package(&path, vec![
        PackageEntry::new("preview.webp".into(), webp.clone()),
        PackageEntry::new("preview.gif".into(), gif),
    ]);
    let preview = tex_converter::render_package_entry_preview(&path, "preview.webp", 720, 1024 * 1024).unwrap();
    assert_eq!(preview.extension, "webp");
    assert_eq!(preview.bytes, webp);
    let preview = tex_converter::render_package_entry_preview(&path, "preview.gif", 720, 1024 * 1024).unwrap();
    assert_ne!(preview.extension, "gif");
    let image = image::load_from_memory(&preview.bytes).unwrap();
    assert_eq!((image.width(), image.height()), (720, 360));
}

#[test]
fn ranked_package_preview_falls_back_from_broken_tex_to_valid_png() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let png = convert_tex(&texture(TexImageContainerVersion::V1, TexFormat::R8, &[120; 16]))
        .unwrap()
        .bytes
        .into_owned();
    package(
        &path,
        vec![
            PackageEntry::new("materials/background.tex".into(), b"invalid TEX".to_vec()),
            PackageEntry::new("cover.png".into(), png),
            PackageEntry::new("materials/bg_mask.tex".into(), vec![0; 512]),
            PackageEntry::new("effects/spark_particle.tex".into(), vec![0; 256]),
        ],
    );
    let inspection = info::inspect_package_summary(&path).unwrap();
    assert_eq!(
        inspection.preview_candidates,
        ["materials/background.tex", "cover.png", "materials/bg_mask.tex"]
    );
    let render = |name| tex_converter::render_package_entry_preview(&path, name, 720, 1024);
    assert!(render(&inspection.preview_candidates[0]).is_err());
    let (name, preview) = inspection
        .preview_candidates
        .iter()
        .find_map(|name| render(name).ok().map(|preview| (name, preview)))
        .unwrap();
    assert_eq!(name, "cover.png");
    assert_eq!(preview.extension, "png");
    assert_eq!(image::load_from_memory(&preview.bytes).unwrap().into_luma8().get_pixel(0, 0).0, [120]);
}


#[test]
fn raw_channel_maps_rank_below_color_and_embedded_color_ignores_raw_format() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let color = texture(TexImageContainerVersion::V1, TexFormat::Rgba8888, &[64; 64]);
    let embedded_png = convert_tex(&color).unwrap().bytes.into_owned();
    let mut embedded = texture(TexImageContainerVersion::V3, TexFormat::R8, &embedded_png);
    embedded.image_format = FreeImageFormat::Png;
    embedded.images[0].mipmaps[0].format = MipmapFormat::Image(FreeImageFormat::Png);
    let grayscale = |format, bytes: &[u8]| {
        serialized(&texture(TexImageContainerVersion::V1, format, bytes))
    };
    package(
        &path,
        vec![
            PackageEntry::new("project.json".into(), br#"{"preview":"background.tex"}"#.to_vec()),
            PackageEntry::new("background.tex".into(), grayscale(TexFormat::R8, &[1; 256])),
            PackageEntry::new("main.tex".into(), grayscale(TexFormat::Rg88, &[2; 256])),
            PackageEntry::new("materials/texture7.tex".into(), serialized(&color)),
            PackageEntry::new("materials/scene.tex".into(), serialized(&embedded)),
        ],
    );
    let inspection = info::inspect_package_summary(&path).unwrap();
    assert_eq!(inspection.embedded_preview_entry, None);
    assert_eq!(
        inspection.preview_candidates,
        ["materials/scene.tex", "materials/texture7.tex", "background.tex"]
    );
}

#[test]
fn scene_visible_base_texture_wins_over_effects_secondary_slots_and_hidden_layers() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let texture_entry = |name: &str, bytes: usize| {
        PackageEntry::new(name.into(), serialized(&texture(
            TexImageContainerVersion::V1, TexFormat::Rgba8888, &vec![1; bytes],
        )))
    };
    let json = |name: &str, bytes: &[u8]| PackageEntry::new(name.into(), bytes.to_vec());
    package(
        &path,
        vec![
            json("scene.json", br#"{"objects":[
                {"image":"MODELS\\visible.json","effects":[
                    {"passes":[{"textures":["background_effect","extra"]}]},
                    {"file":"effects/depthparallax/effect.json"}
                ]},
                {"image":"models/hidden.json","visible":{"value":false}}
            ]}"#),
            json("models/visible.json", br#"{"material":"materials/layer.json"}"#),
            json("models/hidden.json", br#"{"material":"materials/hidden.json"}"#),
            json("materials/layer.json", br#"{"passes":[{"textures":["layers/texture3", "main_second"]},{"textures":["extra"]}]}"#),
            json("materials/hidden.json", br#"{"passes":[{"textures":["hidden"]}]}"#),
            json("effects/depthparallax/effect.json", br#"{"passes":[{"material":"materials/effect.json"}]}"#),
            json("materials/effect.json", br#"{"passes":[{"textures":["main_effect","layers/texture3"]}]}"#),
            texture_entry("materials/main_effect.tex", 1024),
            texture_entry("materials/main_second.tex", 1024),
            texture_entry("materials/background_effect.tex", 1024),
            texture_entry("materials/hidden.tex", 2048),
            texture_entry("materials/extra.tex", 1024),
            texture_entry("materials/layers/texture3.tex", 64),
        ],
    );
    let inspection = info::inspect_package_summary(&path).unwrap();
    assert_eq!(
        inspection.preview_candidates,
        ["materials/layers/texture3.tex", "materials/hidden.tex", "materials/extra.tex"]
    );
}

#[test]
fn parallax_and_depthmap_names_rank_below_unnamed_color_tex() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    package(
        &path,
        vec![
            PackageEntry::new("materials/backgroundParallax.tex".into(), vec![0; 1024]),
            PackageEntry::new("materials/main_depthmap.tex".into(), vec![0; 512]),
            PackageEntry::new("materials/image1.tex".into(), vec![0; 64]),
        ],
    );
    let inspection = info::inspect_package_summary(&path).unwrap();
    assert_eq!(
        inspection.preview_candidates,
        ["materials/image1.tex", "materials/backgroundParallax.tex", "materials/main_depthmap.tex"]
    );
}


#[test]
fn oversized_scene_metadata_preserves_name_based_preview_ranking() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let mut scene = br#"{"objects":[{"material":"materials/layer.json"}]}"#.to_vec();
    scene.resize(1024 * 1024 + 1, b' ');
    package(
        &path,
        vec![
            PackageEntry::new("scene.json".into(), scene),
            PackageEntry::new(
                "materials/layer.json".into(),
                br#"{"passes":[{"textures":["other"]}]}"#.to_vec(),
            ),
            PackageEntry::new("materials/main.tex".into(), vec![0; 64]),
            PackageEntry::new("materials/other.tex".into(), vec![0; 256]),
        ],
    );
    let inspection = info::inspect_package_summary(&path).unwrap();
    assert_eq!(inspection.preview_candidates, ["materials/main.tex", "materials/other.tex"]);
}

mod wallpaper_background;

#[test]
fn webwallgl_hides_text_and_cursor_without_losing_main_video() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("scene.mpkg");
    package(&path, vec![
        PackageEntry::new("scene.json".into(), serde_json::json!({"objects":[
            {"name":"Clock"},
            {"particle":"particles/presets/trail_1.json","visible":{"user":"shu","value":true}},
            {"image":"models/m.json"},
            {"text":{"user":"title","value":"Hello"}},
            {"name":"提示框2"},
            {"name":"伊蕾娜 果园春色 有水印横屏"},
            {"name":"cherry blossoms on cursor"},
            {"particle":"particles/鼠标绿叶光标.json"},
            {"particle":"particles/presets/snowperspective.json"}
        ]}).to_string().into_bytes()),
        PackageEntry::new("materials/m.tex".into(), vec![1, 2, 3]),
    ]);
    let archive = crate::scene::SceneArchive::open(&path, None).unwrap();
    let bytes = archive.read("scene.json").unwrap().unwrap();
    let doc: serde_json::Value = serde_json::from_slice(&bytes).unwrap();
    for index in [0, 1, 3, 4, 6, 7] {
        assert_eq!(doc["objects"][index]["visible"], false);
    }
    assert!(doc["objects"][5].get("visible").is_none());
    assert!(doc["objects"][8].get("visible").is_none());
    assert!(doc["objects"][2].get("visible").is_none());
    assert_eq!(archive.read("Materials/M.TEX").unwrap().unwrap(), [1, 2, 3]);
    assert!(archive.read("../other.json").unwrap().is_none());
}

#[test]
fn scene_video_stream_is_limited_to_uncompressed_mp4_mip() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let bytes = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00";
    let movie = video_bytes_to_tex(bytes.to_vec(), Some(640), Some(360)).unwrap();
    let mut invalid = serialized(&movie);
    let signature = invalid.windows(4).position(|s| s == b"ftyp").unwrap();
    invalid[signature] = 0;
    package(&path, vec![
        PackageEntry::new("scene.json".into(), br#"{"objects":[]}"#.to_vec()),
        PackageEntry::new("movie.tex".into(), serialized(&movie)),
        PackageEntry::new("bad.tex".into(), invalid),
    ]);
    let scene = crate::scene::SceneArchive::open(&path, None).unwrap();
    assert!(scene.texture("../movie.tex", true).is_none());
    assert!(scene.texture("bad.tex", true).is_none());
    let Some(crate::scene::SceneTexture::Video {media, width, height}) = scene.texture("movie.tex", true) else {
        panic!("missing stream");
    };
    // WebWallGL uses the top mip dimensions, which can include power-of-two padding.
    let first = &movie.images[0].mipmaps[0];
    assert_eq!((width, height), (first.width, first.height));
    let mut data = Vec::new();
    media.read_video(|reader| reader.read_to_end(&mut data)).unwrap().unwrap();
    assert_eq!(data, bytes);
    std::fs::write(path, b"changed").unwrap();
    assert!(media.check().is_err());
}

#[test]
fn scene_embedded_image_keeps_the_original_full_resolution_payload() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let bytes = vec![39; 256 * 1024];
    let mut image = texture(TexImageContainerVersion::V3, TexFormat::Rgba8888, &bytes);
    image.image_format = FreeImageFormat::Png;
    let format = MipmapFormat::from_tex(image.header.format, image.image_format);
    image.images[0].mipmaps[0].format = format;
    let mut lower = texture(TexImageContainerVersion::V3, TexFormat::Rgba8888, &[9; 32])
        .images[0].mipmaps.remove(0);
    lower.width = 2;
    lower.height = 2;
    lower.format = format;
    image.images[0].mipmaps.push(lower);
    package(&path, vec![
        PackageEntry::new("scene.json".into(), br#"{"objects":[]}"#.to_vec()),
        PackageEntry::new("image.tex".into(), serialized(&image)),
    ]);
    let scene = crate::scene::SceneArchive::open(&path, None).unwrap();
    assert!(scene.texture("image.tex", true).is_none());
    let Some(crate::scene::SceneTexture::Image(data)) = scene.texture("image.tex", false) else {
        panic!("missing image");
    };
    image.images[0].mipmaps.truncate(1);
    assert_eq!(data, serialized(&image));
}

#[test]
fn scene_read_asset_handles_uppercase_tex_video_cache_and_invalidation() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("scene.pkg");
    let mp4 = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00";
    let movie = video_bytes_to_tex(mp4.to_vec(), Some(640), Some(360)).unwrap();
    let raw_small = serialized(&texture(
        TexImageContainerVersion::V1,
        TexFormat::R8,
        &[42; 16],
    ));
    let embedded_bytes = vec![51; 256 * 1024];
    let mut embedded = texture(
        TexImageContainerVersion::V3,
        TexFormat::Rgba8888,
        &embedded_bytes,
    );
    embedded.image_format = FreeImageFormat::Png;
    let format = MipmapFormat::from_tex(embedded.header.format, embedded.image_format);
    embedded.images[0].mipmaps[0].format = format;
    let mut lower = texture(TexImageContainerVersion::V3, TexFormat::Rgba8888, &[9; 32])
        .images[0]
        .mipmaps
        .remove(0);
    lower.width = 2;
    lower.height = 2;
    lower.format = format;
    embedded.images[0].mipmaps.push(lower);

    package(
        &path,
        vec![
            PackageEntry::new("scene.json".into(), br#"{"objects":[]}"#.to_vec()),
            PackageEntry::new("materials/movie.tex".into(), serialized(&movie)),
            PackageEntry::new("materials/image.tex".into(), serialized(&embedded)),
            PackageEntry::new("materials/small.tex".into(), raw_small.clone()),
        ],
    );
    let scene = crate::scene::SceneArchive::open(&path, None).unwrap();
    let first = &movie.images[0].mipmaps[0];
    match scene.read_asset("Materials/MOVIE.TEX").unwrap().unwrap() {
        crate::scene::SceneAsset::Video { width, height } => {
            assert_eq!((width, height), (first.width, first.height));
        }
        _ => panic!("expected video asset"),
    }
    // Cached video read still returns full MP4 payload.
    for _ in 0..2 {
        let mut streamed = Vec::new();
        let len = scene
            .read_video_asset("Materials/MOVIE.TEX", |reader, len| {
                reader.read_to_end(&mut streamed).unwrap();
                len
            })
            .unwrap();
        assert_eq!(len, mp4.len() as u64);
        assert_eq!(streamed, mp4);
    }
    // Embedded multi-mip PNG trims lower mips even for uppercase .TEX requests.
    match scene.read_asset("Materials/IMAGE.TEX").unwrap().unwrap() {
        crate::scene::SceneAsset::Bytes(data) => {
            embedded.images[0].mipmaps.truncate(1);
            assert_eq!(data, serialized(&embedded));
        }
        _ => panic!("expected embedded image bytes"),
    }
    // Non-embedded/small .tex falls back to raw bytes in a single open.
    match scene.read_asset("Materials/SMALL.TEX").unwrap().unwrap() {
        crate::scene::SceneAsset::Bytes(data) => assert_eq!(data, raw_small),
        _ => panic!("expected raw bytes"),
    }
    assert!(scene.read_video_asset("Materials/SMALL.TEX", |_, _| ()).is_none());
    // Tampering with the package invalidates cached video metadata immediately.
    std::fs::write(&path, b"changed").unwrap();
    assert!(scene.read_asset("Materials/MOVIE.TEX").is_err());
    assert!(scene.read_video_asset("Materials/MOVIE.TEX", |_, _| ()).is_none());
}

#[test]
fn resource_background_preserves_native_images_full_size_textures_and_animation() {
    let root = tempfile::tempdir().unwrap();
    let source = root.path().join("resources.pkg");
    let pixels = RgbaImage::from_pixel(1205, 13, Rgba([17, 120, 80, 170]));
    let mut native = Cursor::new(Vec::new());
    image::DynamicImage::ImageRgba8(pixels.clone())
        .write_to(&mut native, image::ImageFormat::Png).unwrap();
    let native = native.into_inner();
    let tex = crate::pack::image_to_tex(&pixels, TexFormat::Rgba8888, true).unwrap();
    let gif = small_gif_preview_texture();
    let video = b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec();
    let movie = video_bytes_to_tex(video.clone(), Some(640), Some(360)).unwrap();
    let mut compressed = video_bytes_to_tex(video.clone(), Some(640), Some(360)).unwrap();
    compress_mipmap(&mut compressed.images[0].mipmaps[0]).unwrap();
    package(&source, vec![
        PackageEntry::new("nested/original.png".into(), native.clone()),
        PackageEntry::new("nested/raw.tex".into(), serialized(&tex)),
        PackageEntry::new("animation.tex".into(), serialized(&gif)),
        PackageEntry::new("native.mp4".into(), video.clone()),
        PackageEntry::new("movie.tex".into(), serialized(&movie)),
        PackageEntry::new("compressed.tex".into(), serialized(&compressed)),
        PackageEntry::new("bad.png".into(), b"not an image".to_vec()),
        PackageEntry::new("bad.tex".into(), b"not a texture".to_vec()),
        PackageEntry::new("../escape.png".into(), native.clone()),
        PackageEntry::new("sound.mp3".into(), b"audio".to_vec()),
        PackageEntry::new("clip.mkv".into(), video.clone()),
    ]);
    let listing = browser::list(&source).unwrap();
    let take = |index| browser::with_resource_background(&source, &listing.version, index, |name, ext, input| {
        let mut bytes = Vec::new();
        input.read_to_end(&mut bytes)?;
        Ok((name.to_owned(), ext.to_owned(), bytes))
    });
    assert_eq!(take(0).unwrap(), ("original".into(), "png".into(), native.clone()));
    for index in [0, 1] {
        let (_, ext, bytes) = take(index).unwrap();
        assert_eq!(ext, "png");
        assert_eq!(image::load_from_memory(&bytes).unwrap().into_rgba8(), pixels);
        let preview = browser::preview(&source, &listing.version, index).unwrap();
        assert_eq!(image::load_from_memory(&preview).unwrap().into_rgba8(), pixels);
    }
    let (_, ext, animated) = take(2).unwrap();
    assert_eq!(ext, "gif");
    assert_eq!(read_gif(&animated).len(), 2);
    for index in 3..=5 {
        let (_, ext, bytes) = take(index).unwrap();
        assert_eq!(ext, "mp4");
        assert_eq!(bytes, video);
    }
    for index in 6..=11 {
        assert!(take(index).is_err(), "resource {index} must be rejected");
    }
    package(&source, vec![PackageEntry::new("new.png".into(), native)]);
    assert!(take(0).is_err());
}

#[test]
fn resource_background_rejects_oversize_entry_before_reading_or_writing() {
    let root = tempfile::tempdir().unwrap();
    let source = root.path().join("large.pkg");
    let mut file = File::create(&source).unwrap();
    let mut package = Package {
        magic: "PKGV0001".into(),
        entries: vec![PackageEntry {
            path: "huge.mp4".into(), kind: crate::package::EntryType::Binary,
            offset: 0, length: (crate::background::LIMIT + 1) as u32, bytes: None,
        }],
        data_start: 0,
    };
    crate::package::write_package_header(&mut file, &mut package).unwrap();
    file.set_len(package.data_start + crate::background::LIMIT + 1).unwrap();
    drop(file);
    let version = browser::list(&source).unwrap().version;
    let result: io::Result<()> = browser::with_resource_background(&source, &version, 0, |_, _, _| {
        panic!("oversized resource reached the cache writer")
    });
    assert!(result.unwrap_err().to_string().contains("64 MiB"));

    let mut compressed = video_bytes_to_tex(b"\x00\x00\x00\x10ftypisom\x00\x00\x00\x00".to_vec(), Some(640), Some(360)).unwrap();
    compress_mipmap(&mut compressed.images[0].mipmaps[0]).unwrap();
    compressed.images[0].mipmaps[0].decompressed_length = crate::background::LIMIT as usize + 1;
    self::package(&source, vec![PackageEntry::new("huge.tex".into(), serialized(&compressed))]);
    let version = browser::list(&source).unwrap().version;
    let result: io::Result<()> = browser::with_resource_background(&source, &version, 0, |_, _, _| {
        panic!("oversized decompressed texture reached the cache writer")
    });
    assert!(result.unwrap_err().to_string().contains("budget"));
}


#[test]
fn repack_replaces_one_entry_preserves_original_and_honors_cancel() {
    use crate::pack::{EntryReplacement, RepackRequest, repack_with_replacements, pack_directory_with_hooks};
    let root = tempfile::tempdir().unwrap();
    let dir = root.path().join("in");
    std::fs::create_dir(&dir).unwrap();
    std::fs::write(dir.join("a.json"), b"old").unwrap();
    std::fs::write(dir.join("b.bin"), b"unchanged").unwrap();
    let source = root.path().join("source.pkg");
    pack_directory(&dir, &source, &PackPackageOptions::default()).unwrap();
    let before = std::fs::read(&source).unwrap();
    let version = crate::browser::list(&source).unwrap().version;
    let replacement = root.path().join("new.json");
    std::fs::write(&replacement, b"replacement").unwrap();
    let output = root.path().join("output.pkg");
    let request = RepackRequest {
        source_package: source.clone(), expected_version: version, output_path: output.clone(), staging_dir: None,
        replacements: vec![(0, EntryReplacement::RawFile(replacement))],
    };
    let cancel = std::sync::atomic::AtomicBool::new(true);
    assert!(repack_with_replacements(&request, Some(&cancel), &mut |_| {}).is_err());
    assert!(!output.exists());
    assert!(pack_directory_with_hooks(&dir, &output, &PackPackageOptions::default(), Some(&cancel), &mut |_| {}).is_err());
    assert!(!output.exists());
    repack_with_replacements(&request, None, &mut |_| {}).unwrap();
    let updated = crate::package::read_package(&mut std::io::BufReader::new(std::fs::File::open(output).unwrap()), true).unwrap();
    assert_eq!(updated.entries[0].bytes.as_deref(), Some(b"replacement".as_slice()));
    assert_eq!(updated.entries[1].bytes.as_deref(), Some(b"unchanged".as_slice()));
    assert_eq!(std::fs::read(source).unwrap(), before);
}


#[test]
fn standalone_large_tex_video_streams_without_preview_budget() {
    let root = tempfile::tempdir().unwrap();
    let path = root.path().join("large.tex");
    let mut payload = vec![0u8; 65 * 1024 * 1024];
    payload[..12].copy_from_slice(b"\0\0\0\x18ftypisom");
    let tex = crate::pack::video_bytes_to_tex(payload, Some(5120), Some(2880)).unwrap();
    crate::tex_writer::write_tex(&mut std::fs::File::create(&path).unwrap(), &tex).unwrap();
    drop(tex);
    let mut media = crate::browser::open_tex_video(&path).unwrap().unwrap();
    assert_eq!(media.length, 65 * 1024 * 1024);
    let header = media.read(|reader| { let mut data = [0; 12]; reader.read_exact(&mut data).unwrap(); data }).unwrap();
    assert_eq!(&header[4..8], b"ftyp");
    if let Some(actual) = std::env::var_os("REPKG_TEST_LARGE_TEX") {
        let mut media = crate::browser::open_tex_video(std::path::Path::new(&actual)).unwrap().unwrap();
        eprintln!("real TEX payload: {}", media.length);
        let count = media.read(|reader| std::io::copy(reader, &mut std::io::sink()).unwrap()).unwrap();
        assert_eq!(count, media.length);
    }
}

#[test]
fn standalone_background_rejects_gif_frame_bomb_and_uses_safe_mipmap() {
    let mut gif = small_gif_preview_texture();
    let animation = gif.animation.as_mut().unwrap();
    animation.width = 1024;
    animation.height = 1024;
    let frame = animation.frames.remove(0);
    animation.frames = (0..121).map(|_| TexFrameInfo { image_id: 0, time: frame.time,
        x: frame.x, y: frame.y, width: frame.width, width_y: frame.width_y,
        height_x: frame.height_x, height: frame.height }).collect();
    let err = crate::browser::standalone_background_texture(&mut Cursor::new(serialized(&gif))).unwrap_err();
    assert!(err.to_string().contains("animation exceeds preview budget"));

    let mut tex = texture(TexImageContainerVersion::V1, TexFormat::Rgba8888, &[0; 4]);
    tex.header.texture_width = 16384;
    tex.header.texture_height = 8192;
    tex.header.image_width = 16384;
    tex.header.image_height = 8192;
    tex.images[0].mipmaps[0].width = 16384;
    tex.images[0].mipmaps[0].height = 8192;
    let mut smaller = texture(TexImageContainerVersion::V1, TexFormat::Rgba8888, &[12, 34, 56, 255].repeat(8))
        .images.pop().unwrap().mipmaps.pop().unwrap();
    smaller.width = 4;
    smaller.height = 2;
    tex.images[0].mipmaps.push(smaller);
    let (extension, bytes) = crate::browser::standalone_background_texture(&mut Cursor::new(serialized(&tex))).unwrap();
    assert_eq!(extension, "png");
    let image = image::load_from_memory(&bytes).unwrap().into_rgba8();
    assert_eq!(image.dimensions(), (4, 2));
    assert_eq!(image.get_pixel(1, 1).0, [12, 34, 56, 255]);
}

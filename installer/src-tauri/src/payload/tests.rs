use super::*;
use flate2::{write::GzEncoder, Compression};

fn fixture() -> (Vec<u8>, Vec<u8>) {
    let mut index = Vec::new();
    let mut archive = GzEncoder::new(Vec::new(), Compression::best());
    for filename in PAYLOAD_FILES {
        let bytes = filename.as_bytes();
        index.extend((bytes.len() as u64).to_le_bytes());
        index.extend(Sha256::digest(bytes));
        archive.write_all(bytes).unwrap();
    }
    (index, archive.finish().unwrap())
}

#[test]
fn payload_recovers_all_expected_files_and_uninstaller() {
    let root = tempfile::tempdir().unwrap();
    let installation = root.path().join("installed");
    fs::create_dir(&installation).unwrap();
    let setup = root.path().join("setup.exe");
    fs::write(&setup, b"installer").unwrap();
    let (index, archive) = fixture();
    install_payload(&installation, &setup, &index, &archive).unwrap();
    for filename in PAYLOAD_FILES {
        assert_eq!(
            fs::read(installation.join(filename)).unwrap(),
            filename.as_bytes()
        );
    }
    assert_eq!(
        fs::read(installation.join(UNINSTALLER)).unwrap(),
        b"installer"
    );
    assert_eq!(fs::read_dir(installation).unwrap().count(), 5);
}

#[test]
fn corrupt_truncated_or_trailing_payload_keeps_installed_files() {
    let root = tempfile::tempdir().unwrap();
    let existing = root.path().join("repkg-gui.exe");
    fs::write(&existing, b"previous").unwrap();
    let (index, archive) = fixture();
    let mut bad_index = index.clone();
    bad_index[8] ^= 1;
    let mut trailing = archive.clone();
    trailing.push(0);
    for (index, archive, expected) in [
        (bad_index.as_slice(), archive.as_slice(), "SHA-256"),
        (&index[..index.len() - 1], archive.as_slice(), "文件清单"),
        (index.as_slice(), trailing.as_slice(), "多余数据"),
        (
            index.as_slice(),
            &archive[..archive.len() - 4],
            "无法验证安装载荷",
        ),
    ] {
        let error = install_payload(root.path(), &existing, index, archive).unwrap_err();
        assert!(error.contains(expected), "{error}");
        assert_eq!(fs::read(&existing).unwrap(), b"previous");
        assert_eq!(fs::read_dir(root.path()).unwrap().count(), 1);
    }
}

#[test]
fn publish_retries_when_windows_releases_a_rename_lock() {
    use std::os::windows::fs::OpenOptionsExt;
    use std::time::Duration;
    use windows_sys::Win32::Foundation::{ERROR_ACCESS_DENIED, ERROR_SHARING_VIOLATION};

    for lock_existing in [true, false] {
        let root = tempfile::tempdir().unwrap();
        let installation = root.path().join("installed");
        let staging = root.path().join("staging");
        fs::create_dir(&installation).unwrap();
        fs::create_dir(&staging).unwrap();
        let filename = "repkg-gui.exe";
        let target = installation.join(filename);
        let source = staging.join(filename);
        fs::write(&target, b"old app").unwrap();
        fs::write(&source, b"new app").unwrap();
        let locked_path = if lock_existing { &target } else { &source };
        let handle = fs::OpenOptions::new().read(true).share_mode(0).open(locked_path).unwrap();
        let blocked = fs::rename(locked_path, root.path().join("blocked.exe")).unwrap_err();
        assert!(matches!(blocked.raw_os_error().map(|code| code as u32),
            Some(ERROR_ACCESS_DENIED | ERROR_SHARING_VIOLATION)));

        let releasing = std::thread::spawn(move || {
            std::thread::sleep(Duration::from_millis(350));
            drop(handle);
        });
        let mut records = Vec::new();
        let result = publish(&installation, &staging, vec![filename], &mut records);
        releasing.join().unwrap();
        result.unwrap();
        assert_eq!(fs::read(&target).unwrap(), b"new app");
        assert_eq!(fs::read(staging.join("backup-0")).unwrap(), b"old app");
        assert!(!source.exists());
    }
}

#[test]
fn publish_failure_rolls_back_all_preceding_files() {
    let root = tempfile::tempdir().unwrap();
    let setup = root.path().join("setup.exe");
    let installation = root.path().join("installed");
    fs::create_dir_all(installation.join("THIRD-PARTY-NOTICES.txt")).unwrap();
    fs::write(&setup, b"installer").unwrap();
    fs::write(installation.join("repkg-gui.exe"), b"original app").unwrap();
    fs::write(installation.join("LICENSE"), b"original license").unwrap();
    let (index, archive) = fixture();
    let error = install_payload(&installation, &setup, &index, &archive).unwrap_err();
    assert!(error.contains("文件位置已存在目录"));
    assert_eq!(
        fs::read(installation.join("repkg-gui.exe")).unwrap(),
        b"original app"
    );
    assert_eq!(
        fs::read(installation.join("LICENSE")).unwrap(),
        b"original license"
    );
    assert!(!installation.join("lib").exists());
    assert!(!installation.join(UNINSTALLER).exists());
}

#[test]
fn release_payload_matches_embedded_hashes_when_present() {
    let Some(first_record) = INDEX.chunks_exact(RECORD_BYTES).next() else {
        return;
    };
    assert!(file_size(first_record) > 0);
    let stage = tempfile::tempdir().unwrap();
    extract(ARCHIVE, INDEX, stage.path()).unwrap();
    for filename in PAYLOAD_FILES {
        assert!(stage.path().join(filename).is_file());
    }
}

use super::{
    complete_size, message, protocol, within_size, LatestReleaseInfo, BUSY, HASH_MISMATCH, INVALID,
    MAX_PACKAGE_SIZE,
};
use fs2::FileExt;
use sha2::{Digest, Sha256};
use std::{
    fs::{self, File, OpenOptions},
    io::Read,
    os::windows::fs::{MetadataExt, OpenOptionsExt},
    path::{Path, PathBuf},
};

const REPARSE_POINT: u32 = 0x400;

pub(super) fn cache_dir() -> Result<PathBuf, String> {
    let app_dir = crate::application_data_dir()?;
    let path = app_dir.join("updates");
    reject_reparse(&path)?;
    fs::create_dir_all(&path).map_err(message)?;
    for directory in [&app_dir, &path] {
        let metadata = fs::symlink_metadata(directory).map_err(message)?;
        if !metadata.is_dir() || metadata.file_attributes() & REPARSE_POINT != 0 {
            return Err(INVALID.into());
        }
    }
    Ok(path)
}

pub(super) fn reject_reparse(path: &Path) -> Result<(), String> {
    let ancestors: Vec<_> = path
        .ancestors()
        .filter(|path| !path.as_os_str().is_empty())
        .collect();
    for component in ancestors.into_iter().rev() {
        match fs::symlink_metadata(component) {
            Ok(info) if info.file_attributes() & REPARSE_POINT != 0 => return Err(INVALID.into()),
            Ok(_) => (),
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => (),
            Err(error) => return Err(message(error)),
        }
    }
    Ok(())
}

pub(super) fn cache_lock(dir: &Path) -> Result<File, String> {
    reject_reparse(dir)?;
    let file = OpenOptions::new()
        .create(true)
        .truncate(false)
        .read(true)
        .write(true)
        .custom_flags(0x00200000) // FILE_FLAG_OPEN_REPARSE_POINT
        .open(dir.join(".lock"))
        .map_err(message)?;
    if file.metadata().map_err(message)?.file_attributes() & REPARSE_POINT != 0 {
        return Err(INVALID.into());
    }
    FileExt::try_lock_exclusive(&file).map_err(|_| BUSY.to_owned())?;
    Ok(file)
}

pub(super) fn cached_path(dir: &Path, release: &LatestReleaseInfo) -> Result<PathBuf, String> {
    let name = release.asset_name.as_deref().ok_or(INVALID)?;
    let url = release.download_url.as_deref().ok_or(INVALID)?;
    if !protocol::is_release_asset_url(url, &release.tag, name) {
        return Err(INVALID.into());
    }
    Ok(dir.join(format!("{}_{}", release.tag, name)))
}

pub(super) fn verified_file(
    path: &Path,
    expected: &str,
    expected_size: Option<u64>,
    check_cancelled: impl Fn() -> Result<(), String>,
) -> Result<File, String> {
    let (file, digest) = file_digest(path, expected_size, check_cancelled)?;
    verify_digest(digest, expected)?;
    Ok(file)
}

pub(super) fn file_digest(
    path: &Path,
    expected_size: Option<u64>,
    check_cancelled: impl Fn() -> Result<(), String>,
) -> Result<(File, Sha256), String> {
    reject_reparse(path)?;
    let mut file = OpenOptions::new()
        .read(true)
        .share_mode(1) // FILE_SHARE_READ
        .custom_flags(0x00200000) // FILE_FLAG_OPEN_REPARSE_POINT
        .open(path)
        .map_err(message)?;
    let info = file.metadata().map_err(message)?;
    if !info.is_file() || info.file_attributes() & REPARSE_POINT != 0 {
        return Err(INVALID.into());
    }
    complete_size(info.len(), expected_size)?;
    let limit = expected_size
        .unwrap_or(MAX_PACKAGE_SIZE)
        .min(MAX_PACKAGE_SIZE);
    let mut digest = Sha256::new();
    let mut buffer = [0; 64 * 1024];
    let mut total = 0;
    loop {
        check_cancelled()?;
        let length = (limit - total + 1).min(buffer.len() as u64) as usize;
        let count = file.read(&mut buffer[..length]).map_err(message)?;
        if count == 0 {
            break;
        }
        total += count as u64;
        within_size(total, expected_size)?;
        digest.update(&buffer[..count]);
    }
    complete_size(total, expected_size)?;
    Ok((file, digest))
}

pub(super) fn verify_digest(digest: Sha256, expected: &str) -> Result<(), String> {
    if protocol::normalized_sha256(expected).as_deref() == Some(&format!("{:x}", digest.finalize()))
    {
        Ok(())
    } else {
        Err(HASH_MISMATCH.into())
    }
}

pub(super) fn clean_cache(dir: &Path, keep: &Path) {
    if let Ok(entries) = fs::read_dir(dir) {
        for entry in entries.flatten() {
            let path = entry.path();
            if path != keep
                && path
                    .extension()
                    .and_then(|ext| ext.to_str())
                    .is_some_and(|ext| {
                        ["part", "zip", "exe", "msi"]
                            .iter()
                            .any(|kind| ext.eq_ignore_ascii_case(kind))
                    })
            {
                let _ = fs::remove_file(path);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::super::INVALID_SIZE;
    use super::*;

    #[test]
    fn oversized_local_package_is_rejected_before_hashing() {
        let file = tempfile::NamedTempFile::new().unwrap().into_temp_path();
        File::create(&file)
            .unwrap()
            .set_len(MAX_PACKAGE_SIZE + 1)
            .unwrap();
        assert_eq!(
            verified_file(&file, &"0".repeat(64), None, || panic!("started hashing")).unwrap_err(),
            INVALID_SIZE
        );
    }

    #[test]
    fn rejects_mismatched_and_missing_sha256() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("package.zip");
        fs::write(&path, b"abc").unwrap();
        assert!(verified_file(
            &path,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Some(3),
            || Ok(())
        )
        .is_ok());
        for digest in ["", &"0".repeat(64)] {
            assert_eq!(
                verified_file(&path, digest, None, || Ok(())).unwrap_err(),
                HASH_MISMATCH
            );
        }
    }
}

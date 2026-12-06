use crate::payload_format::{PAYLOAD_FILES, RECORD_BYTES};
use flate2::bufread::GzDecoder;
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::os::windows::fs::MetadataExt;
use std::path::{Path, PathBuf};
use windows_sys::Win32::Storage::FileSystem::FILE_ATTRIBUTE_REPARSE_POINT;

const INDEX: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/payload.index"));
const ARCHIVE: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/payload.gz"));
const UNINSTALLER: &str = "uninstall.exe";

pub fn installed_size() -> u64 {
    let setup_size = std::env::current_exe()
        .and_then(fs::metadata)
        .map_or(0, |metadata| metadata.len());
    INDEX.chunks_exact(RECORD_BYTES).map(file_size).sum::<u64>() + setup_size
}

pub fn install(installation: &Path, current_exe: &Path) -> Result<(), String> {
    install_payload(installation, current_exe, INDEX, ARCHIVE)
}

fn file_size(index_record: &[u8]) -> u64 {
    u64::from_le_bytes(index_record[..8].try_into().expect("index record"))
}

fn extract(archive: &[u8], index: &[u8], staging: &Path) -> io::Result<()> {
    if index.len() != PAYLOAD_FILES.len() * RECORD_BYTES {
        return Err(io::Error::other("安装程序缺少有效的文件清单"));
    }
    fs::create_dir(staging.join("lib"))?;
    let mut decoder = GzDecoder::new(archive);
    let mut buffer = [0; 64 * 1024];
    for (filename, record) in PAYLOAD_FILES
        .into_iter()
        .zip(index.chunks_exact(RECORD_BYTES))
    {
        let mut remaining = file_size(record);
        let mut digest = Sha256::new();
        let mut file = File::create(staging.join(filename))?;
        while remaining > 0 {
            let amount = remaining.min(buffer.len() as u64) as usize;
            decoder.read_exact(&mut buffer[..amount])?;
            file.write_all(&buffer[..amount])?;
            digest.update(&buffer[..amount]);
            remaining -= amount as u64;
        }
        if digest.finalize()[..] != record[8..] {
            return Err(io::Error::other(format!("{filename} 的 SHA-256 校验失败")));
        }
        file.sync_all()?;
    }
    if decoder.read(&mut buffer[..1])? != 0 || !decoder.into_inner().is_empty() {
        return Err(io::Error::other("安装载荷包含多余数据"));
    }
    Ok(())
}

fn install_payload(
    installation: &Path,
    current_exe: &Path,
    index: &[u8],
    archive: &[u8],
) -> Result<(), String> {
    let stage = tempfile::Builder::new()
        .prefix(".repkg-install-")
        .tempdir_in(installation)
        .map_err(|error| format!("无法创建安装暂存目录: {error}"))?;
    extract(archive, index, stage.path()).map_err(|error| format!("无法验证安装载荷: {error}"))?;

    let mut files: Vec<&str> = PAYLOAD_FILES.into();
    let same_uninstaller = installation
        .join(UNINSTALLER)
        .canonicalize()
        .ok()
        .is_some_and(|target| {
            current_exe
                .canonicalize()
                .is_ok_and(|current| current == target)
        });
    if !same_uninstaller {
        let uninstaller = stage.path().join(UNINSTALLER);
        fs::copy(current_exe, &uninstaller)
            .and_then(|_| File::options().write(true).open(&uninstaller)?.sync_all())
            .map_err(|error| format!("无法暂存卸载程序: {error}"))?;
        files.push(UNINSTALLER);
    }

    let library = installation.join("lib");
    let created_lib =
        ensure_library(&library).map_err(|error| format!("无法准备引擎目录: {error}"))?;
    let mut published = Vec::new();
    let result = publish(installation, stage.path(), files, &mut published);
    let Err(error) = result else {
        return Ok(());
    };
    let mut rollback_error = None;
    for record in published.into_iter().rev() {
        let restored = (|| {
            if record.installed {
                fs::remove_file(&record.target)?;
            }
            if let Some(backup) = record.backup {
                retry_file_operation(|| fs::rename(&backup, &record.target))?;
            }
            Ok::<_, io::Error>(())
        })();
        if let Err(error) = restored {
            rollback_error = Some(error);
        }
    }
    if created_lib {
        let _ = fs::remove_dir(library);
    }
    if let Some(rollback_error) = rollback_error {
        let backup = stage.keep();
        return Err(format!(
            "无法发布安装文件: {error}；回滚失败: {rollback_error}。备份保留在 {}",
            backup.display()
        ));
    }
    Err(format!("无法发布安装文件: {error}"))
}

struct Publication {
    target: PathBuf,
    backup: Option<PathBuf>,
    installed: bool,
}

pub(crate) fn retry_file_operation<T>(mut operation: impl FnMut() -> io::Result<T>) -> io::Result<T> {
    use windows_sys::Win32::Foundation::{ERROR_ACCESS_DENIED, ERROR_SHARING_VIOLATION};

    for _ in 0..10 {
        match operation() {
            Err(error) if matches!(error.raw_os_error().map(|code| code as u32),
                Some(ERROR_ACCESS_DENIED | ERROR_SHARING_VIOLATION)) => {
                std::thread::sleep(std::time::Duration::from_millis(150));
            }
            result => return result,
        }
    }
    operation()
}

fn publish(
    installation: &Path,
    staging: &Path,
    files: Vec<&str>,
    records: &mut Vec<Publication>,
) -> io::Result<()> {
    for (index, filename) in files.into_iter().enumerate() {
        let target = installation.join(filename);
        let backup = match fs::symlink_metadata(&target) {
            Ok(metadata) if metadata.is_dir() => {
                return Err(io::Error::other(format!(
                    "文件位置已存在目录: {}",
                    target.display()
                )));
            }
            Ok(_) => {
                let backup = staging.join(format!("backup-{index}"));
                retry_file_operation(|| fs::rename(&target, &backup))?;
                Some(backup)
            }
            Err(error) if error.kind() == io::ErrorKind::NotFound => None,
            Err(error) => return Err(error),
        };
        records.push(Publication {
            target,
            backup,
            installed: false,
        });
        let record = records.last_mut().expect("publication record");
        let source = staging.join(filename);
        retry_file_operation(|| fs::rename(&source, &record.target))?;
        record.installed = true;
    }
    Ok(())
}

fn ensure_library(path: &Path) -> io::Result<bool> {
    match fs::create_dir(path) {
        Ok(()) => Ok(true),
        Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {
            let meta = fs::symlink_metadata(path)?;
            if is_regular_dir(&meta) {
                Ok(false)
            } else {
                Err(io::Error::other("lib 路径不是普通目录"))
            }
        }
        Err(error) => Err(error),
    }
}

pub(crate) fn is_regular_dir(metadata: &fs::Metadata) -> bool {
    metadata.is_dir() && metadata.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT == 0
}

#[cfg(test)]
mod tests;

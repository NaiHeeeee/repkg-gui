mod cache;
mod portable;

use super::super::{parse_semver, protocol, DistributionKind, LatestReleaseInfo};
use super::DownloadUpdateRequest;
use cache::{cache_dir, cache_lock, cached_path, clean_cache, verified_file, verify_digest};
use serde::Serialize;
use sha2::{Digest, Sha256};
use std::{
    collections::VecDeque,
    fs,
    future::{poll_fn, Future},
    io::Write,
    path::{Path, PathBuf},
    process::Command,
    sync::Mutex,
    task::{Poll, Waker},
    time::{Duration, Instant},
};
use tauri::{AppHandle, Emitter, Manager};

const CANCELLED: &str = "update_cancelled";
const HASH_MISMATCH: &str = "update_hash_mismatch";
const BUSY: &str = "update_busy";
const INVALID: &str = "update_invalid_package";

const INVALID_SIZE: &str = "update_invalid_size";
const MAX_PACKAGE_SIZE: u64 = 256 * 1024 * 1024;

static PACKAGES: Mutex<PackageState> = Mutex::new(PackageState {
    release: None,
    staged: None,
});
static TRANSFER: Mutex<TransferState> = Mutex::new(TransferState {
    active: Transfer::Inactive,
    early_cancellations: VecDeque::new(),
});

struct TransferState {
    active: Transfer,
    early_cancellations: VecDeque<String>,
}

struct PackageState {
    release: Option<LatestReleaseInfo>,
    staged: Option<(LatestReleaseInfo, String)>,
}

impl PackageState {
    fn remember_release(&mut self, release: Option<&LatestReleaseInfo>) {
        if self.staged.as_ref().is_some_and(|(staged, _)| {
            !release.is_some_and(|trusted| same_package(staged, trusted))
        }) {
            self.staged = None;
        }
        self.release = release.cloned();
    }

    fn staged_release(&self, path: &str) -> Result<&LatestReleaseInfo, String> {
        let (staged, verified_path) = self.staged.as_ref().ok_or(INVALID)?;
        let trusted = self.release.as_ref().ok_or(INVALID)?;
        if verified_path != path || !same_package(staged, trusted) {
            return Err(INVALID.into());
        }
        Ok(trusted)
    }
}

fn same_package(a: &LatestReleaseInfo, b: &LatestReleaseInfo) -> bool {
    a.tag == b.tag
        && a.asset_name == b.asset_name
        && a.sha256 == b.sha256
        && a.distribution_kind == b.distribution_kind
}

enum Transfer {
    Inactive,
    Checking,
    Downloading(String, Option<Waker>),
    Cancelled(String),
    Installing,
}

pub(in crate::updates) struct TransferGuard;

pub(in crate::updates) fn begin_check() -> Result<TransferGuard, String> {
    TransferGuard::acquire(Transfer::Checking)
}

impl TransferGuard {
    fn acquire(transfer: Transfer) -> Result<Self, String> {
        let mut state = TRANSFER.lock().map_err(message)?;
        if let Transfer::Downloading(id, _) = &transfer {
            if let Some(index) = state
                .early_cancellations
                .iter()
                .position(|pending| pending == id)
            {
                state.early_cancellations.remove(index);
                return Err(CANCELLED.into());
            }
        }
        if !matches!(state.active, Transfer::Inactive) {
            return Err(BUSY.into());
        }
        state.active = transfer;
        Ok(Self)
    }
}

impl Drop for TransferGuard {
    fn drop(&mut self) {
        if let Ok(mut transfer) = TRANSFER.lock() {
            transfer.active = Transfer::Inactive;
        }
    }
}

fn message(error: impl std::fmt::Display) -> String {
    error.to_string()
}

pub(super) fn remember_release(release: Option<&LatestReleaseInfo>) -> Result<(), String> {
    PACKAGES.lock().map_err(message)?.remember_release(release);
    Ok(())
}

fn trusted_update(app: &AppHandle) -> Result<LatestReleaseInfo, String> {
    let release = PACKAGES
        .lock()
        .map_err(message)?
        .release
        .clone()
        .ok_or(INVALID)?;
    let (installed, _) = parse_semver(&app.package_info().version.to_string()).ok_or(INVALID)?;
    let (candidate, _) = parse_semver(&release.version).ok_or(INVALID)?;
    (candidate > installed)
        .then_some(release)
        .ok_or_else(|| INVALID.into())
}

pub(super) fn cancel_download(download_id: String) {
    if !valid_download_id(&download_id) {
        return;
    }
    let Ok(mut state) = TRANSFER.lock() else {
        return;
    };
    match &mut state.active {
        Transfer::Downloading(id, slot) if *id == download_id => {
            let waker = slot.take();
            state.active = Transfer::Cancelled(download_id);
            drop(state);
            if let Some(waker) = waker {
                waker.wake();
            }
        }
        Transfer::Cancelled(id) if *id == download_id => {}
        _ => {
            // Cancellation can arrive before the frontend listener and download command are ready.
            if !state.early_cancellations.contains(&download_id) {
                if state.early_cancellations.len() == 128 {
                    state.early_cancellations.pop_front();
                }
                state.early_cancellations.push_back(download_id);
            }
        }
    }
}

fn valid_download_id(id: &str) -> bool {
    id.len() == 36
        && id
            .bytes()
            .all(|byte| byte.is_ascii_hexdigit() || byte == b'-')
}

fn within_size(size: u64, expected: Option<u64>) -> Result<(), String> {
    if size <= expected.unwrap_or(MAX_PACKAGE_SIZE).min(MAX_PACKAGE_SIZE) {
        Ok(())
    } else {
        Err(INVALID_SIZE.into())
    }
}

fn complete_size(size: u64, expected: Option<u64>) -> Result<(), String> {
    within_size(size, expected)?;
    if expected.is_some_and(|expected| size != expected) {
        return Err(INVALID_SIZE.into());
    }
    Ok(())
}

fn check_cancelled() -> Result<(), String> {
    if matches!(
        TRANSFER.lock().map_err(message)?.active,
        Transfer::Cancelled(_)
    ) {
        Err(CANCELLED.into())
    } else {
        Ok(())
    }
}

async fn cancellable<T, E: std::fmt::Display>(
    future: impl Future<Output = Result<T, E>>,
) -> Result<T, String> {
    let mut future = std::pin::pin!(future);
    poll_fn(|cx| {
        {
            let mut transfer = TRANSFER.lock().map_err(message)?;
            match &mut transfer.active {
                Transfer::Downloading(_, waker) => *waker = Some(cx.waker().clone()),
                _ => return Poll::Ready(Err(CANCELLED.into())),
            }
        }
        future
            .as_mut()
            .poll(cx)
            .map(|result| result.map_err(message))
    })
    .await
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct Progress<'a> {
    download_id: &'a str,
    downloaded: u64,
    total: Option<u64>,
    percent: Option<f64>,
    stage: &'static str,
}

fn progress(
    app: &AppHandle,
    download_id: &str,
    downloaded: u64,
    total: Option<u64>,
    stage: &'static str,
) {
    let total = total.filter(|size| *size > 0);
    let percent = total.map(|size| (downloaded as f64 / size as f64 * 100.0).min(100.0));
    let _ = app.emit(
        "update-download-progress",
        Progress {
            download_id,
            downloaded,
            total,
            percent,
            stage,
        },
    );
}

pub(super) async fn download(
    app: AppHandle,
    request: DownloadUpdateRequest,
) -> Result<String, String> {
    let id = &request.download_id;
    if !valid_download_id(id) {
        return Err(INVALID.into());
    }
    let _transfer = TransferGuard::acquire(Transfer::Downloading(id.clone(), None))?;
    check_cancelled()?;
    let release = trusted_update(&app)?;
    if release.tag != request.tag
        || release.asset_name.as_deref() != Some(&request.asset_name)
        || release.sha256.as_deref() != Some(&request.sha256)
    {
        return Err(INVALID.into());
    }
    let expected = release.sha256.as_deref().ok_or("update_missing_checksum")?;
    let expected_size = release.asset_size.filter(|size| *size > 0);
    within_size(expected_size.unwrap_or(0), None)?;
    let dir = cache_dir()?;
    let _lock = cache_lock(&dir)?;
    let destination = cached_path(&dir, &release)?;
    let staged_path = destination.to_str().ok_or(INVALID)?.to_owned();
    progress(&app, id, 0, release.asset_size, "downloading");

    if destination.exists() {
        progress(&app, id, 0, release.asset_size, "verifying");
        let path = destination.clone();
        let hash = expected.to_owned();
        let local = tauri::async_runtime::spawn_blocking(move || {
            verified_file(&path, &hash, expected_size, check_cancelled).map(|_| ())
        })
        .await
        .map_err(message)?;
        check_cancelled()?;
        match local {
            Ok(_) => {
                clean_cache(&dir, &destination);
                PACKAGES.lock().map_err(message)?.staged = Some((release, staged_path.clone()));
                return Ok(staged_path);
            }
            Err(error) if error == HASH_MISMATCH || error == INVALID_SIZE => {
                fs::remove_file(&destination).map_err(message)?
            }
            Err(error) => return Err(error),
        }
    }

    let client = cancellable(protocol::client_builder())
        .await?
        .user_agent("RePKG-GUI")
        .connect_timeout(Duration::from_secs(15))
        .read_timeout(Duration::from_secs(20))
        .build()
        .map_err(message)?;
    let url = release.download_url.as_deref().ok_or(INVALID)?;
    check_cancelled()?;
    let mut response = cancellable(async {
        client
            .get(url)
            .send()
            .await
            .map_err(reqwest::Error::without_url)
    })
    .await?;
    check_cancelled()?;
    if !response.status().is_success() {
        return Err(format!(
            "GitHub download returned HTTP {}",
            response.status().as_u16()
        ));
    }
    let content_length = response.content_length();
    if let Some(length) = content_length {
        complete_size(length, expected_size)?;
    }
    let total = expected_size.or(content_length);
    let mut part = tempfile::Builder::new()
        .prefix("update-")
        .suffix(".part")
        .tempfile_in(&dir)
        .map_err(message)?;
    let mut digest = Sha256::new();
    let mut downloaded = 0;
    let mut last_event = Instant::now();
    progress(&app, id, downloaded, total, "downloading");
    loop {
        check_cancelled()?;
        let Some(chunk) =
            cancellable(async { response.chunk().await.map_err(reqwest::Error::without_url) })
                .await?
        else {
            break;
        };
        check_cancelled()?;
        let next = downloaded + chunk.len() as u64;
        within_size(next, total)?;
        part.write_all(&chunk).map_err(message)?;
        digest.update(&chunk);
        downloaded = next;
        if last_event.elapsed() >= Duration::from_millis(100) {
            progress(&app, id, downloaded, total, "downloading");
            last_event = Instant::now();
        }
    }
    check_cancelled()?;
    complete_size(downloaded, total)?;
    progress(&app, id, downloaded, total, "verifying");
    verify_digest(digest, expected)?;
    part.as_file().sync_all().map_err(message)?;
    {
        let transfer = TRANSFER.lock().map_err(message)?;
        if matches!(transfer.active, Transfer::Cancelled(_)) {
            return Err(CANCELLED.into());
        }
        part.persist_noclobber(&destination).map_err(message)?;
    }
    clean_cache(&dir, &destination);
    PACKAGES.lock().map_err(message)?.staged = Some((release, staged_path.clone()));
    Ok(staged_path)
}

pub(super) async fn install(
    app: AppHandle,
    staged_path: String,
    tag: String,
    asset_name: String,
    expected: String,
    kind: DistributionKind,
) -> Result<(), String> {
    let transfer = TransferGuard::acquire(Transfer::Installing)?;
    let tasks = app.state::<crate::ActiveTasks>().begin_update()?;
    let release = PACKAGES
        .lock()
        .map_err(message)?
        .staged_release(&staged_path)?
        .clone();
    if release.distribution_kind != kind
        || release.tag != tag
        || release.asset_name.as_deref() != Some(&asset_name)
        || release.sha256.as_deref() != Some(&expected)
    {
        return Err(INVALID.into());
    }
    let dir = cache_dir()?;
    let lock = cache_lock(&dir)?;
    let path = cached_path(&dir, &release)?;
    if path.to_str() != Some(&staged_path)
        || path
            .canonicalize()
            .map_err(|_| INVALID.to_owned())?
            .parent()
            != Some(&dir.canonicalize().map_err(message)?)
    {
        return Err(INVALID.into());
    }
    let (file, transfer, tasks, lock) = tauri::async_runtime::spawn_blocking(move || {
        let expected_size = release.asset_size.filter(|size| *size > 0);
        let file = verified_file(&path, &expected, expected_size, || Ok(()))?;
        match kind {
            DistributionKind::Installer => launch_installer(&path)?,
            DistributionKind::Portable => portable::launch(&path)?,
            DistributionKind::Other => return Err(INVALID.into()),
        }
        Ok::<_, String>((file, transfer, tasks, lock))
    })
    .await
    .map_err(message)??;
    // The handoff succeeded. Hold the guards until this process exits.
    std::mem::forget((file, transfer, tasks, lock));
    app.exit(0);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn staged_package_requires_the_current_trusted_release() {
        let release = LatestReleaseInfo {
            tag: "v2.0.0".into(),
            asset_name: Some("portable.zip".into()),
            sha256: Some("a".repeat(64)),
            distribution_kind: DistributionKind::Portable,
            ..Default::default()
        };
        let mut changed = release.clone();
        changed.sha256 = Some("b".repeat(64));
        let path = "staged.zip";
        for trusted in [Some(&changed), None] {
            let staged = (release.clone(), path.into());
            let mut packages = PackageState {
                release: Some(release.clone()),
                staged: Some(staged.clone()),
            };
            assert_eq!(packages.staged_release(path).unwrap(), &release);
            packages.remember_release(trusted);
            assert!(packages.staged.is_none());
            assert_eq!(packages.staged_release(path).unwrap_err(), INVALID);
            packages.staged = Some(staged);
            assert_eq!(packages.staged_release(path).unwrap_err(), INVALID);
        }
    }

    #[test]
    fn package_size_rejects_overlong_and_truncated_downloads() {
        assert!(within_size(7, Some(7)).is_ok());
        assert_eq!(within_size(8, Some(7)).unwrap_err(), INVALID_SIZE);
        assert_eq!(complete_size(6, Some(7)).unwrap_err(), INVALID_SIZE);
        assert!(complete_size(MAX_PACKAGE_SIZE, None).is_ok());
        assert_eq!(
            within_size(MAX_PACKAGE_SIZE + 1, None).unwrap_err(),
            INVALID_SIZE
        );
        assert_eq!(
            within_size(MAX_PACKAGE_SIZE + 1, Some(MAX_PACKAGE_SIZE + 1)).unwrap_err(),
            INVALID_SIZE
        );
    }

    #[test]
    fn early_cancellation_only_applies_to_its_download() {
        let first = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa".to_owned();
        let second = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb".to_owned();
        cancel_download(first.clone());
        let transfer = TransferGuard::acquire(Transfer::Downloading(second.clone(), None)).unwrap();
        cancel_download(first.clone());
        assert!(check_cancelled().is_ok());
        assert_eq!(begin_check().err().as_deref(), Some(BUSY));
        cancel_download(second);
        assert_eq!(check_cancelled().unwrap_err(), CANCELLED);
        drop(transfer);
        assert!(matches!(
            TransferGuard::acquire(Transfer::Downloading(first, None)),
            Err(reason) if reason == CANCELLED
        ));
    }
}

fn system_program(name: &str) -> Result<PathBuf, String> {
    let root = std::env::var_os("SystemRoot").ok_or(INVALID)?;
    let path = PathBuf::from(root).join("System32").join(name);
    path.is_absolute()
        .then_some(path)
        .ok_or_else(|| INVALID.into())
}

fn launch_installer(path: &Path) -> Result<(), String> {
    match path
        .extension()
        .and_then(|ext| ext.to_str())
        .map(str::to_ascii_lowercase)
        .as_deref()
    {
        Some("exe") => Command::new(path)
            .current_dir(path.parent().ok_or(INVALID)?)
            .spawn(),
        Some("msi") => Command::new(system_program("msiexec.exe")?)
            .arg("/i")
            .arg(path)
            .spawn(),
        _ => return Err(INVALID.into()),
    }
    .map(|_| ())
    .map_err(message)
}

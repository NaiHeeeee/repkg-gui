#[cfg(windows)]
mod windows;

#[cfg(windows)]
pub(super) use windows::begin_check;

use super::{DistributionKind, LatestReleaseInfo};
use serde::Deserialize;

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadUpdateRequest {
    tag: String,
    asset_name: String,
    sha256: String,
    download_id: String,
}

pub(super) fn remember_release(release: Option<&LatestReleaseInfo>) -> Result<(), String> {
    #[cfg(windows)]
    windows::remember_release(release)?;
    #[cfg(not(windows))]
    let _ = release;
    Ok(())
}

#[tauri::command]
pub async fn download_update_package(
    app: tauri::AppHandle,
    release: DownloadUpdateRequest,
) -> Result<String, String> {
    #[cfg(windows)]
    return windows::download(app, release).await;
    #[cfg(not(windows))]
    {
        let _ = (
            app,
            release.tag,
            release.asset_name,
            release.sha256,
            release.download_id,
        );
        Err("update_unsupported".into())
    }
}

#[tauri::command]
pub fn cancel_update_download(download_id: String) {
    #[cfg(windows)]
    windows::cancel_download(download_id);
    #[cfg(not(windows))]
    let _ = download_id;
}

#[tauri::command]
pub async fn install_downloaded_update(
    app: tauri::AppHandle,
    staged_path: String,
    tag: String,
    asset_name: String,
    expected_sha256: String,
    distribution_kind: DistributionKind,
) -> Result<(), String> {
    #[cfg(windows)]
    return windows::install(
        app,
        staged_path,
        tag,
        asset_name,
        expected_sha256,
        distribution_kind,
    )
    .await;
    #[cfg(not(windows))]
    {
        let _ = (
            app,
            staged_path,
            tag,
            asset_name,
            expected_sha256,
            distribution_kind,
        );
        Err("update_unsupported".into())
    }
}

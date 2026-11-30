#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use serde::Serialize;
use std::fs::{self, File};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{Duration, Instant};
use tauri::Emitter;
use tauri_plugin_dialog::DialogExt;

#[cfg(windows)]
use std::os::windows::process::CommandExt;

const INNER_SETUP_BYTES: &[u8] = include_bytes!(env!("REPKG_INNER_SETUP_PATH"));
const LICENSE_TEXT: &str = include_str!("../../../LICENSE");
const APP_VERSION: &str = env!("REPKG_APP_VERSION");
const REQUIRED_BYTES: u64 = 28 * 1024 * 1024;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct InstallerInfo {
    version: String,
    default_dir: String,
    current_user_dir: String,
    all_users_dir: String,
    default_scope: String,
    existing_version: Option<String>,
    license_text: String,
    required_bytes: u64,
    free_bytes: u64,
}

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct InstallProgressEvent {
    percent: u8,
    stage: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct InstallResult {
    install_dir: String,
}

struct TempFileGuard {
    path: PathBuf,
}

impl Drop for TempFileGuard {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.path);
    }
}

#[cfg(windows)]
struct HandleGuard(windows_sys::Win32::Foundation::HANDLE);

#[cfg(windows)]
impl Drop for HandleGuard {
    fn drop(&mut self) {
        if !self.0.is_null() {
            unsafe {
                windows_sys::Win32::Foundation::CloseHandle(self.0);
            }
        }
    }
}

#[cfg(windows)]
fn to_wide_null(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

#[cfg(windows)]
fn read_reg_sz(
    hkey_root: windows_sys::Win32::System::Registry::HKEY,
    subkey: &str,
    value_name: &str,
) -> Option<String> {
    use windows_sys::Win32::Foundation::ERROR_SUCCESS;
    use windows_sys::Win32::System::Registry::{
        RegCloseKey, RegOpenKeyExW, RegQueryValueExW, HKEY, KEY_READ, REG_SZ,
    };

    let subkey_w = to_wide_null(subkey);
    let value_w = to_wide_null(value_name);
    let mut hkey: HKEY = std::ptr::null_mut();

    unsafe {
        if RegOpenKeyExW(hkey_root, subkey_w.as_ptr(), 0, KEY_READ, &mut hkey) != ERROR_SUCCESS {
            return None;
        }

        let mut data_type: u32 = 0;
        let mut byte_len: u32 = 0;
        let query_res = RegQueryValueExW(
            hkey,
            value_w.as_ptr(),
            std::ptr::null_mut(),
            &mut data_type,
            std::ptr::null_mut(),
            &mut byte_len,
        );
        if query_res != ERROR_SUCCESS || data_type != REG_SZ || byte_len < 2 {
            RegCloseKey(hkey);
            return None;
        }

        let mut buf: Vec<u16> = vec![0; (byte_len as usize).div_ceil(2)];
        let mut actual_len = (buf.len() * 2) as u32;
        let read_res = RegQueryValueExW(
            hkey,
            value_w.as_ptr(),
            std::ptr::null_mut(),
            &mut data_type,
            buf.as_mut_ptr() as *mut u8,
            &mut actual_len,
        );
        RegCloseKey(hkey);

        if read_res != ERROR_SUCCESS {
            return None;
        }

        let u16_len = (actual_len as usize) / 2;
        let slice = &buf[..u16_len];
        let trimmed_len = slice.iter().position(|&c| c == 0).unwrap_or(slice.len());
        let s = String::from_utf16_lossy(&slice[..trimmed_len]).trim().to_string();
        if s.is_empty() {
            None
        } else {
            Some(s)
        }
    }
}

#[cfg(windows)]
fn is_webview2_installed() -> bool {
    use windows_sys::Win32::System::Registry::{HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE};

    let subkeys = [
        (
            HKEY_LOCAL_MACHINE,
            r"SOFTWARE\WOW6432Node\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}",
        ),
        (
            HKEY_LOCAL_MACHINE,
            r"SOFTWARE\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}",
        ),
        (
            HKEY_CURRENT_USER,
            r"Software\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}",
        ),
    ];

    for (root, key) in subkeys {
        if let Some(pv) = read_reg_sz(root, key, "pv") {
            if pv != "0.0.0.0" {
                return true;
            }
        }
    }
    false
}

#[cfg(not(windows))]
fn is_webview2_installed() -> bool {
    true
}

fn extract_inner_setup(suffix: &str) -> Result<TempFileGuard, String> {
    let temp_path = std::env::temp_dir().join(format!(
        "repkg-gui-setup-{}-{}.exe",
        suffix,
        std::process::id()
    ));

    {
        let mut file = File::create(&temp_path)
            .map_err(|e| format!("无法在临时目录创建安装文件 ({}): {e}", temp_path.display()))?;
        file.write_all(INNER_SETUP_BYTES)
            .map_err(|e| format!("写入临时安装文件失败: {e}"))?;
        file.sync_all()
            .map_err(|e| format!("刷新临时安装文件失败: {e}"))?;
    }

    Ok(TempFileGuard { path: temp_path })
}

fn run_fallback_inner_installer() {
    if let Ok(guard) = extract_inner_setup("fallback") {
        if let Ok(mut child) = Command::new(&guard.path).spawn() {
            let _ = child.wait();
        }
    }
}

fn normalize_install_dir(raw: &str) -> String {
    let replaced = raw.trim().replace('/', "\\");
    let trimmed = replaced.trim_end_matches('\\');
    if trimmed.len() == 2 && trimmed.ends_with(':') {
        format!("{trimmed}\\repkg-gui")
    } else if trimmed.is_empty() {
        current_user_default_dir()
    } else {
        trimmed.to_string()
    }
}

fn current_user_default_dir() -> String {
    #[cfg(windows)]
    {
        use windows_sys::Win32::System::Registry::HKEY_CURRENT_USER;
        if let Some(existing) = read_reg_sz(HKEY_CURRENT_USER, r"Software\NaiHe\repkg-gui", "") {
            let clean = existing.trim_end_matches('\\');
            if !clean.is_empty() {
                return clean.to_string();
            }
        }
    }

    dirs::data_local_dir()
        .unwrap_or_else(|| PathBuf::from(r"C:\Users\Public\AppData\Local"))
        .join("repkg-gui")
        .to_string_lossy()
        .to_string()
}

fn all_users_default_dir() -> String {
    #[cfg(windows)]
    {
        use windows_sys::Win32::System::Registry::HKEY_LOCAL_MACHINE;
        if let Some(existing) = read_reg_sz(HKEY_LOCAL_MACHINE, r"Software\NaiHe\repkg-gui", "") {
            let clean = existing.trim_end_matches('\\');
            if !clean.is_empty() {
                return clean.to_string();
            }
        }
    }

    let pf = std::env::var("ProgramFiles").unwrap_or_else(|_| r"C:\Program Files".to_string());
    PathBuf::from(pf)
        .join("repkg-gui")
        .to_string_lossy()
        .to_string()
}

fn detect_existing_install() -> (Option<String>, String) {
    #[cfg(windows)]
    {
        use windows_sys::Win32::System::Registry::{HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE};
        let cu_ver = read_reg_sz(
            HKEY_CURRENT_USER,
            r"Software\Microsoft\Windows\CurrentVersion\Uninstall\repkg-gui",
            "DisplayVersion",
        );
        if cu_ver.is_some() {
            return (cu_ver, "currentUser".to_string());
        }
        let lm_ver = read_reg_sz(
            HKEY_LOCAL_MACHINE,
            r"Software\Microsoft\Windows\CurrentVersion\Uninstall\repkg-gui",
            "DisplayVersion",
        );
        if lm_ver.is_some() {
            return (lm_ver, "allUsers".to_string());
        }
    }
    (None, "currentUser".to_string())
}

#[cfg(windows)]
fn query_disk_free_bytes(path: &str) -> u64 {
    use windows_sys::Win32::Storage::FileSystem::GetDiskFreeSpaceExW;

    let mut probe = PathBuf::from(path);
    while !probe.exists() {
        if !probe.pop() {
            break;
        }
    }

    let check_str = if probe.as_os_str().is_empty() {
        path.chars().take(3).collect::<String>()
    } else {
        probe.to_string_lossy().to_string()
    };

    let wide = to_wide_null(&check_str);
    let mut free_bytes_available: u64 = 0;
    let ok = unsafe {
        GetDiskFreeSpaceExW(
            wide.as_ptr(),
            &mut free_bytes_available,
            std::ptr::null_mut(),
            std::ptr::null_mut(),
        )
    };

    if ok != 0 {
        free_bytes_available
    } else {
        0
    }
}

#[cfg(not(windows))]
fn query_disk_free_bytes(_path: &str) -> u64 {
    0
}

fn dir_total_bytes(dir: &Path) -> u64 {
    let Ok(entries) = fs::read_dir(dir) else {
        return 0;
    };
    let mut total = 0u64;
    for entry in entries.flatten() {
        let path = entry.path();
        if let Ok(meta) = entry.metadata() {
            if meta.is_file() {
                total = total.saturating_add(meta.len());
            } else if meta.is_dir() {
                total = total.saturating_add(dir_total_bytes(&path));
            }
        }
    }
    total
}

#[tauri::command]
fn get_installer_info() -> InstallerInfo {
    let current_user_dir = current_user_default_dir();
    let all_users_dir = all_users_default_dir();
    let (existing_version, default_scope) = detect_existing_install();
    let default_dir = if default_scope == "allUsers" {
        all_users_dir.clone()
    } else {
        current_user_dir.clone()
    };
    let free_bytes = query_disk_free_bytes(&default_dir);

    InstallerInfo {
        version: APP_VERSION.to_string(),
        default_dir,
        current_user_dir,
        all_users_dir,
        default_scope,
        existing_version,
        license_text: LICENSE_TEXT.to_string(),
        required_bytes: REQUIRED_BYTES,
        free_bytes,
    }
}

#[tauri::command]
fn get_disk_free_space(path: String) -> u64 {
    query_disk_free_bytes(&path)
}

#[tauri::command]
async fn pick_install_dir(app: tauri::AppHandle, current_dir: String) -> Option<String> {
    tauri::async_runtime::spawn_blocking(move || {
        let mut dialog = app.dialog().file().set_title("选择安装目录");
        let start_path = PathBuf::from(&current_dir);
        if start_path.exists() {
            dialog = dialog.set_directory(&start_path);
        } else if let Some(parent) = start_path.parent() {
            if parent.exists() {
                dialog = dialog.set_directory(parent);
            }
        }

        let picked = dialog.blocking_pick_folder()?;
        let path = picked.into_path().ok()?;
        let is_named_app = path
            .file_name()
            .and_then(|n| n.to_str())
            .is_some_and(|n| n.eq_ignore_ascii_case("repkg-gui"));

        let final_path = if is_named_app {
            path
        } else {
            path.join("repkg-gui")
        };

        Some(normalize_install_dir(&final_path.to_string_lossy()))
    })
    .await
    .ok()
    .flatten()
}

fn update_progress_tick<F>(
    started_at: Instant,
    normalized_dir: &str,
    baseline_bytes: u64,
    last_percent: &mut u8,
    emit_progress: &F,
) where
    F: Fn(u8, &str),
{
    let elapsed = started_at.elapsed().as_secs_f64();
    let time_ratio = 1.0 - (-elapsed / 3.5).exp();
    let current_bytes = dir_total_bytes(Path::new(normalized_dir));
    let written_ratio = if current_bytes > baseline_bytes {
        ((current_bytes - baseline_bytes) as f64 / REQUIRED_BYTES as f64).min(1.0)
    } else {
        0.0
    };
    let combined = (written_ratio * 0.55 + time_ratio * 0.45).clamp(0.0, 1.0);
    let next_percent = (25.0 + combined * 69.0).round() as u8;
    if next_percent > *last_percent {
        *last_percent = next_percent;
        emit_progress(*last_percent, "installing");
    }
}

#[cfg(windows)]
fn run_elevated_nsis<F>(
    setup_path: &Path,
    normalized_dir: &str,
    create_shortcuts: bool,
    baseline_bytes: u64,
    last_percent: &mut u8,
    emit_progress: &F,
) -> Result<(), String>
where
    F: Fn(u8, &str),
{
    use windows_sys::Win32::Foundation::{
        GetLastError, ERROR_CANCELLED, WAIT_FAILED, WAIT_OBJECT_0,
    };
    use windows_sys::Win32::System::Threading::{GetExitCodeProcess, WaitForSingleObject};
    use windows_sys::Win32::UI::Shell::{ShellExecuteExW, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW};
    use windows_sys::Win32::UI::WindowsAndMessaging::SW_HIDE;

    let ns_flag = if create_shortcuts { "" } else { " /NS" };
    // NSIS requires /D=<path> as the very last unquoted parameter
    let params = format!("/S /AllUsers{ns_flag} /D={normalized_dir}");

    let verb_w = to_wide_null("runas");
    let file_w = to_wide_null(&setup_path.to_string_lossy());
    let params_w = to_wide_null(&params);

    let mut sei: SHELLEXECUTEINFOW = unsafe { std::mem::zeroed() };
    sei.cbSize = std::mem::size_of::<SHELLEXECUTEINFOW>() as u32;
    sei.fMask = SEE_MASK_NOCLOSEPROCESS;
    sei.lpVerb = verb_w.as_ptr();
    sei.lpFile = file_w.as_ptr();
    sei.lpParameters = params_w.as_ptr();
    sei.nShow = SW_HIDE;

    let launched = unsafe { ShellExecuteExW(&mut sei) };
    if launched == 0 {
        let err_code = unsafe { GetLastError() };
        if err_code == ERROR_CANCELLED {
            return Err("已取消管理员权限授权，安装未继续。".to_string());
        }
        return Err(format!("请求管理员权限启动安装程序失败 (错误码: {err_code})。"));
    }

    let _proc_guard = HandleGuard(sei.hProcess);
    if sei.hProcess.is_null() {
        return Err("未能获取安装进程句柄，请重试。".to_string());
    }

    let started_at = Instant::now();
    loop {
        let wait_res = unsafe { WaitForSingleObject(sei.hProcess, 150) };
        if wait_res == WAIT_OBJECT_0 {
            let mut exit_code: u32 = 1;
            let got_code = unsafe { GetExitCodeProcess(sei.hProcess, &mut exit_code) };
            if got_code == 0 || exit_code != 0 {
                return Err(format!(
                    "安装进程异常退出 (退出码: {exit_code})。请确认 repkg-gui 未在运行中，或所选目录具备写入权限。"
                ));
            }
            return Ok(());
        } else if wait_res == WAIT_FAILED {
            let err_code = unsafe { GetLastError() };
            return Err(format!("等待安装进程时出错 (错误码: {err_code})。"));
        }

        update_progress_tick(started_at, normalized_dir, baseline_bytes, last_percent, emit_progress);
    }
}

fn run_current_user_nsis<F>(
    setup_path: &Path,
    normalized_dir: &str,
    create_shortcuts: bool,
    baseline_bytes: u64,
    last_percent: &mut u8,
    emit_progress: &F,
) -> Result<(), String>
where
    F: Fn(u8, &str),
{
    let mut cmd = Command::new(setup_path);
    // Bypass elevation prompt on `highestAvailable` NSIS binary when installing per-user
    cmd.env("__COMPAT_LAYER", "RunAsInvoker");
    cmd.arg("/S");
    cmd.arg("/CurrentUser");
    if !create_shortcuts {
        cmd.arg("/NS");
    }

    #[cfg(windows)]
    {
        cmd.raw_arg(format!("/D={normalized_dir}"));
    }
    #[cfg(not(windows))]
    {
        cmd.arg(format!("/D={normalized_dir}"));
    }

    let mut child = cmd
        .spawn()
        .map_err(|e| format!("启动内层安装程序失败: {e}"))?;

    let started_at = Instant::now();
    loop {
        match child.try_wait() {
            Ok(Some(status)) => {
                if !status.success() {
                    let code_str = status
                        .code()
                        .map(|c| c.to_string())
                        .unwrap_or_else(|| "未知".to_string());
                    return Err(format!(
                        "安装进程异常退出 (退出码: {code_str})。请确认 repkg-gui 未在运行中，或所选目录具备写入权限。"
                    ));
                }
                return Ok(());
            }
            Ok(None) => {
                update_progress_tick(started_at, normalized_dir, baseline_bytes, last_percent, emit_progress);
                std::thread::sleep(Duration::from_millis(150));
            }
            Err(e) => {
                return Err(format!("等待安装进程时出错: {e}"));
            }
        }
    }
}

#[tauri::command]
async fn start_install(
    app: tauri::AppHandle,
    install_dir: String,
    create_shortcuts: bool,
    install_scope: String,
) -> Result<InstallResult, String> {
    let normalized_dir = normalize_install_dir(&install_dir);

    tauri::async_runtime::spawn_blocking(move || {
        let emit_progress = |percent: u8, stage: &str| {
            let _ = app.emit(
                "install-progress",
                InstallProgressEvent {
                    percent,
                    stage: stage.to_string(),
                },
            );
        };

        emit_progress(10, "extracting");
        let temp_guard = extract_inner_setup("run")?;

        emit_progress(25, "installing");
        let baseline_bytes = dir_total_bytes(Path::new(&normalized_dir));
        let mut last_percent = 25u8;

        if install_scope == "allUsers" {
            #[cfg(windows)]
            {
                run_elevated_nsis(
                    &temp_guard.path,
                    &normalized_dir,
                    create_shortcuts,
                    baseline_bytes,
                    &mut last_percent,
                    &emit_progress,
                )?;
            }
            #[cfg(not(windows))]
            {
                run_current_user_nsis(
                    &temp_guard.path,
                    &normalized_dir,
                    create_shortcuts,
                    baseline_bytes,
                    &mut last_percent,
                    &emit_progress,
                )?;
            }
        } else {
            run_current_user_nsis(
                &temp_guard.path,
                &normalized_dir,
                create_shortcuts,
                baseline_bytes,
                &mut last_percent,
                &emit_progress,
            )?;
        }

        let main_exe = Path::new(&normalized_dir).join("repkg-gui.exe");
        if !main_exe.exists() {
            return Err(format!(
                "安装进程已结束，但未在目标目录找到主程序 ({})，请检查目标目录写入权限。",
                main_exe.display()
            ));
        }

        emit_progress(100, "done");
        Ok(InstallResult {
            install_dir: normalized_dir,
        })
    })
    .await
    .map_err(|e| format!("安装任务执行中断: {e}"))?
}

#[tauri::command]
fn launch_app(install_dir: String) -> Result<(), String> {
    let exe_path = Path::new(&install_dir).join("repkg-gui.exe");
    if !exe_path.exists() {
        return Err(format!("未找到主程序: {}", exe_path.display()));
    }
    Command::new(&exe_path)
        .spawn()
        .map_err(|e| format!("启动 repkg-gui 失败: {e}"))?;
    Ok(())
}

fn main() {
    if !is_webview2_installed() {
        run_fallback_inner_installer();
        return;
    }

    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .invoke_handler(tauri::generate_handler![
            get_installer_info,
            get_disk_free_space,
            pick_install_dir,
            start_install,
            launch_app,
        ])
        .run(tauri::generate_context!())
        .expect("error while running repkg-gui installer");
}

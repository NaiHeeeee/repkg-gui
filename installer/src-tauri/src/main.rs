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

const MAIN_EXE_BYTES: &[u8] = include_bytes!(env!("REPKG_MAIN_EXE_PATH"));
const REPKG_BIN_BYTES: &[u8] = include_bytes!(env!("REPKG_BIN_EXE_PATH"));
const LICENSE_TEXT: &str = include_str!("../../../LICENSE");
const APP_VERSION: &str = env!("REPKG_APP_VERSION");
const CREATE_NO_WINDOW: u32 = 0x0800_0000;

fn required_bytes() -> u64 {
    (MAIN_EXE_BYTES.len() + REPKG_BIN_BYTES.len() + 12 * 1024 * 1024) as u64
}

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
fn show_message_box(title: &str, text: &str, flags: u32) -> i32 {
    use windows_sys::Win32::UI::WindowsAndMessaging::MessageBoxW;
    let title_w = to_wide_null(title);
    let text_w = to_wide_null(text);
    unsafe { MessageBoxW(std::ptr::null_mut(), text_w.as_ptr(), title_w.as_ptr(), flags) }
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
fn write_reg_sz(
    hkey: windows_sys::Win32::System::Registry::HKEY,
    value_name: &str,
    value: &str,
) -> Result<(), String> {
    use windows_sys::Win32::Foundation::ERROR_SUCCESS;
    use windows_sys::Win32::System::Registry::{RegSetValueExW, REG_SZ};

    let name_w = to_wide_null(value_name);
    let data_w = to_wide_null(value);
    let res = unsafe {
        RegSetValueExW(
            hkey,
            name_w.as_ptr(),
            0,
            REG_SZ,
            data_w.as_ptr() as *const u8,
            (data_w.len() * 2) as u32,
        )
    };
    if res != ERROR_SUCCESS {
        return Err(format!("写入注册表字符串失败 ({value_name}, 错误码: {res})"));
    }
    Ok(())
}

#[cfg(windows)]
fn write_reg_dword(
    hkey: windows_sys::Win32::System::Registry::HKEY,
    value_name: &str,
    value: u32,
) -> Result<(), String> {
    use windows_sys::Win32::Foundation::ERROR_SUCCESS;
    use windows_sys::Win32::System::Registry::{RegSetValueExW, REG_DWORD};

    let name_w = to_wide_null(value_name);
    let bytes = value.to_le_bytes();
    let res = unsafe {
        RegSetValueExW(
            hkey,
            name_w.as_ptr(),
            0,
            REG_DWORD,
            bytes.as_ptr(),
            bytes.len() as u32,
        )
    };
    if res != ERROR_SUCCESS {
        return Err(format!("写入注册表数值失败 ({value_name}, 错误码: {res})"));
    }
    Ok(())
}

#[cfg(windows)]
fn create_reg_key(
    root: windows_sys::Win32::System::Registry::HKEY,
    subkey: &str,
) -> Result<windows_sys::Win32::System::Registry::HKEY, String> {
    use windows_sys::Win32::Foundation::ERROR_SUCCESS;
    use windows_sys::Win32::System::Registry::{RegCreateKeyW, HKEY};

    let subkey_w = to_wide_null(subkey);
    let mut hkey: HKEY = std::ptr::null_mut();
    let res = unsafe { RegCreateKeyW(root, subkey_w.as_ptr(), &mut hkey) };
    if res != ERROR_SUCCESS {
        return Err(format!("创建注册表项失败 ({subkey}, 错误码: {res})"));
    }
    Ok(hkey)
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

fn is_main_app_running() -> bool {
    let mut cmd = Command::new("tasklist");
    cmd.args(["/FI", "IMAGENAME eq repkg-gui.exe", "/NH"]);
    #[cfg(windows)]
    cmd.creation_flags(CREATE_NO_WINDOW);

    if let Ok(output) = cmd.output() {
        let stdout = String::from_utf8_lossy(&output.stdout).to_ascii_lowercase();
        return stdout.contains("repkg-gui.exe");
    }
    false
}

fn close_running_app() -> Result<(), String> {
    if !is_main_app_running() {
        return Ok(());
    }

    let mut kill_cmd = Command::new("taskkill");
    kill_cmd.args(["/IM", "repkg-gui.exe"]);
    #[cfg(windows)]
    kill_cmd.creation_flags(CREATE_NO_WINDOW);
    let _ = kill_cmd.status();

    for _ in 0..10 {
        std::thread::sleep(Duration::from_millis(500));
        if !is_main_app_running() {
            return Ok(());
        }
    }

    Err("repkg-gui 正在运行且未能自动关闭，请手动退出程序后重试。".to_string())
}

fn write_binary_file(dest: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| format!("创建目录失败 ({}): {e}", parent.display()))?;
    }
    let mut file = File::create(dest)
        .map_err(|e| format!("写入文件失败 ({}): {e}", dest.display()))?;
    file.write_all(bytes)
        .map_err(|e| format!("写入文件内容失败 ({}): {e}", dest.display()))?;
    file.sync_all()
        .map_err(|e| format!("刷新文件失败 ({}): {e}", dest.display()))?;
    Ok(())
}

fn shortcut_locations(is_all_users: bool) -> (PathBuf, PathBuf) {
    if is_all_users {
        let public_dir = std::env::var("PUBLIC").unwrap_or_else(|_| r"C:\Users\Public".to_string());
        let program_data =
            std::env::var("ProgramData").unwrap_or_else(|_| r"C:\ProgramData".to_string());
        let desktop = PathBuf::from(public_dir).join("Desktop");
        let start_menu = PathBuf::from(program_data)
            .join("Microsoft")
            .join("Windows")
            .join("Start Menu")
            .join("Programs")
            .join("repkg-gui");
        (desktop, start_menu)
    } else {
        let desktop = dirs::desktop_dir().unwrap_or_else(|| {
            PathBuf::from(std::env::var("USERPROFILE").unwrap_or_default()).join("Desktop")
        });
        let start_menu = dirs::data_dir()
            .unwrap_or_else(|| {
                PathBuf::from(std::env::var("APPDATA").unwrap_or_default())
            })
            .join("Microsoft")
            .join("Windows")
            .join("Start Menu")
            .join("Programs")
            .join("repkg-gui");
        (desktop, start_menu)
    }
}

fn create_shortcut_via_powershell(
    lnk_path: &Path,
    target_path: &Path,
    working_dir: &Path,
) -> Result<(), String> {
    if let Some(parent) = lnk_path.parent() {
        fs::create_dir_all(parent)
            .map_err(|e| format!("创建快捷方式目录失败 ({}): {e}", parent.display()))?;
    }

    let script = "$ws = New-Object -ComObject WScript.Shell; \
        $sc = $ws.CreateShortcut($env:REPKG_LNK_PATH); \
        $sc.TargetPath = $env:REPKG_TARGET_PATH; \
        $sc.WorkingDirectory = $env:REPKG_WORK_DIR; \
        $sc.IconLocation = \"$($env:REPKG_TARGET_PATH),0\"; \
        $sc.Save()";

    let mut cmd = Command::new("powershell");
    cmd.args(["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", script])
        .env("REPKG_LNK_PATH", lnk_path)
        .env("REPKG_TARGET_PATH", target_path)
        .env("REPKG_WORK_DIR", working_dir);
    #[cfg(windows)]
    cmd.creation_flags(CREATE_NO_WINDOW);

    let status = cmd
        .status()
        .map_err(|e| format!("创建快捷方式失败: {e}"))?;
    if !status.success() {
        return Err(format!("创建快捷方式失败 ({})", lnk_path.display()));
    }
    Ok(())
}

#[cfg(windows)]
fn write_install_registry(install_dir: &str, is_all_users: bool) -> Result<(), String> {
    use windows_sys::Win32::System::Registry::{RegCloseKey, HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE};

    let root = if is_all_users {
        HKEY_LOCAL_MACHINE
    } else {
        HKEY_CURRENT_USER
    };
    let scope_arg = if is_all_users { "allUsers" } else { "currentUser" };

    let app_key = create_reg_key(root, r"Software\NaiHe\repkg-gui")?;
    let res_app = write_reg_sz(app_key, "", install_dir);
    unsafe { RegCloseKey(app_key) };
    res_app?;

    let uninst_key = create_reg_key(
        root,
        r"Software\Microsoft\Windows\CurrentVersion\Uninstall\repkg-gui",
    )?;

    let main_exe = Path::new(install_dir).join("repkg-gui.exe");
    let uninst_exe = Path::new(install_dir).join("uninstall.exe");
    let estimated_kb = ((MAIN_EXE_BYTES.len() + REPKG_BIN_BYTES.len()) / 1024) as u32;

    let write_res = (|| -> Result<(), String> {
        write_reg_sz(uninst_key, "DisplayName", "repkg-gui")?;
        write_reg_sz(uninst_key, "DisplayVersion", APP_VERSION)?;
        write_reg_sz(uninst_key, "Publisher", "NaiHe")?;
        write_reg_sz(uninst_key, "DisplayIcon", &main_exe.to_string_lossy())?;
        write_reg_sz(uninst_key, "InstallLocation", install_dir)?;
        write_reg_sz(
            uninst_key,
            "UninstallString",
            &format!("\"{}\" --uninstall --scope {scope_arg}", uninst_exe.display()),
        )?;
        write_reg_dword(uninst_key, "NoModify", 1)?;
        write_reg_dword(uninst_key, "NoRepair", 1)?;
        write_reg_dword(uninst_key, "EstimatedSize", estimated_kb)?;
        Ok(())
    })();

    unsafe { RegCloseKey(uninst_key) };
    write_res
}

fn perform_install<F>(
    install_dir: &str,
    create_shortcuts: bool,
    is_all_users: bool,
    emit_progress: &F,
) -> Result<(), String>
where
    F: Fn(u8, &str),
{
    emit_progress(15, "extracting");
    close_running_app()?;

    let dir_path = Path::new(install_dir);
    fs::create_dir_all(dir_path)
        .map_err(|e| format!("创建安装目录失败 ({install_dir}): {e}"))?;

    emit_progress(30, "installing");
    let main_exe = dir_path.join("repkg-gui.exe");
    write_binary_file(&main_exe, MAIN_EXE_BYTES)?;

    emit_progress(55, "installing");
    let bin_exe = dir_path.join("bin").join("RePKG.exe");
    write_binary_file(&bin_exe, REPKG_BIN_BYTES)?;

    emit_progress(72, "installing");
    let uninstall_exe = dir_path.join("uninstall.exe");
    if let Ok(current_exe) = std::env::current_exe() {
        let same_path = current_exe
            .to_string_lossy()
            .eq_ignore_ascii_case(&uninstall_exe.to_string_lossy());
        if !same_path {
            fs::copy(&current_exe, &uninstall_exe)
                .map_err(|e| format!("写入卸载程序失败 ({}): {e}", uninstall_exe.display()))?;
        }
    }

    emit_progress(84, "installing");
    if create_shortcuts {
        let (desktop_dir, start_menu_dir) = shortcut_locations(is_all_users);
        let desktop_lnk = desktop_dir.join("repkg-gui.lnk");
        let start_lnk = start_menu_dir.join("repkg-gui.lnk");
        create_shortcut_via_powershell(&desktop_lnk, &main_exe, dir_path)?;
        create_shortcut_via_powershell(&start_lnk, &main_exe, dir_path)?;
    }

    emit_progress(94, "installing");
    #[cfg(windows)]
    write_install_registry(install_dir, is_all_users)?;

    if !main_exe.exists() {
        return Err(format!("安装校验失败，未找到主程序 ({})", main_exe.display()));
    }

    emit_progress(100, "done");
    Ok(())
}

#[cfg(windows)]
fn run_elevated_install_process<F>(
    install_dir: &str,
    create_shortcuts: bool,
    emit_progress: &F,
) -> Result<(), String>
where
    F: Fn(u8, &str),
{
    use windows_sys::Win32::Foundation::{GetLastError, ERROR_CANCELLED, WAIT_FAILED, WAIT_OBJECT_0};
    use windows_sys::Win32::System::Threading::{GetExitCodeProcess, WaitForSingleObject};
    use windows_sys::Win32::UI::Shell::{ShellExecuteExW, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW};
    use windows_sys::Win32::UI::WindowsAndMessaging::SW_HIDE;

    let current_exe = std::env::current_exe()
        .map_err(|e| format!("无法获取当前安装程序路径: {e}"))?;
    let shortcut_flag = if create_shortcuts { "" } else { " --no-shortcuts" };
    let params = format!("--elevated-install --dir \"{install_dir}\" --scope allUsers{shortcut_flag}");

    let verb_w = to_wide_null("runas");
    let file_w = to_wide_null(&current_exe.to_string_lossy());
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
        return Err(format!("请求管理员权限启动安装失败 (错误码: {err_code})。"));
    }

    let _proc_guard = HandleGuard(sei.hProcess);
    if sei.hProcess.is_null() {
        return Err("未能获取安装进程句柄，请重试。".to_string());
    }

    let started_at = Instant::now();
    let mut last_percent = 25u8;
    emit_progress(last_percent, "installing");

    loop {
        let wait_res = unsafe { WaitForSingleObject(sei.hProcess, 150) };
        if wait_res == WAIT_OBJECT_0 {
            let mut exit_code: u32 = 1;
            let got_code = unsafe { GetExitCodeProcess(sei.hProcess, &mut exit_code) };
            if got_code == 0 || exit_code != 0 {
                return Err(format!(
                    "管理员安装进程异常退出 (退出码: {exit_code})。请确认 repkg-gui 未在运行中，或目标目录具备写入权限。"
                ));
            }
            return Ok(());
        } else if wait_res == WAIT_FAILED {
            let err_code = unsafe { GetLastError() };
            return Err(format!("等待安装进程时出错 (错误码: {err_code})。"));
        }

        let elapsed = started_at.elapsed().as_secs_f64();
        let ratio = 1.0 - (-elapsed / 2.2).exp();
        let next_percent = (25.0 + ratio * 69.0).round() as u8;
        if next_percent > last_percent {
            last_percent = next_percent;
            emit_progress(last_percent, "installing");
        }
    }
}

#[cfg(windows)]
fn has_hklm_write_access() -> bool {
    use windows_sys::Win32::Foundation::ERROR_SUCCESS;
    use windows_sys::Win32::System::Registry::{
        RegCloseKey, RegOpenKeyExW, HKEY, HKEY_LOCAL_MACHINE, KEY_WRITE,
    };
    let subkey_w = to_wide_null(r"SOFTWARE");
    let mut hkey: HKEY = std::ptr::null_mut();
    let res = unsafe { RegOpenKeyExW(HKEY_LOCAL_MACHINE, subkey_w.as_ptr(), 0, KEY_WRITE, &mut hkey) };
    if res == ERROR_SUCCESS {
        unsafe { RegCloseKey(hkey) };
        true
    } else {
        false
    }
}

#[cfg(windows)]
fn run_uninstall_cli(args: &[String]) {
    use windows_sys::Win32::System::Registry::{
        RegDeleteTreeW, HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE,
    };
    use windows_sys::Win32::UI::Shell::{ShellExecuteExW, SHELLEXECUTEINFOW};
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        IDYES, MB_ICONERROR, MB_ICONINFORMATION, MB_ICONQUESTION, MB_OK, MB_YESNO, SW_SHOWNORMAL,
    };

    let mut is_all_users = false;
    let mut already_elevated = false;
    let mut i = 0;
    while i < args.len() {
        if args[i] == "--scope" && i + 1 < args.len() {
            is_all_users = args[i + 1].eq_ignore_ascii_case("allUsers");
            i += 2;
            continue;
        }
        if args[i] == "--elevated" {
            already_elevated = true;
        }
        i += 1;
    }

    if is_all_users && !already_elevated && !has_hklm_write_access() {
        if let Ok(current_exe) = std::env::current_exe() {
            let params = "--uninstall --scope allUsers --elevated";
            let verb_w = to_wide_null("runas");
            let file_w = to_wide_null(&current_exe.to_string_lossy());
            let params_w = to_wide_null(params);
            let mut sei: SHELLEXECUTEINFOW = unsafe { std::mem::zeroed() };
            sei.cbSize = std::mem::size_of::<SHELLEXECUTEINFOW>() as u32;
            sei.lpVerb = verb_w.as_ptr();
            sei.lpFile = file_w.as_ptr();
            sei.lpParameters = params_w.as_ptr();
            sei.nShow = SW_SHOWNORMAL;
            unsafe {
                ShellExecuteExW(&mut sei);
            }
        }
        return;
    }

    let answer = show_message_box(
        "卸载 repkg-gui",
        "确定要从您的计算机中卸载 repkg-gui 吗？",
        MB_YESNO | MB_ICONQUESTION,
    );
    if answer != IDYES {
        return;
    }

    if let Err(err) = close_running_app() {
        show_message_box("卸载失败", &err, MB_OK | MB_ICONERROR);
        return;
    }

    let root = if is_all_users {
        HKEY_LOCAL_MACHINE
    } else {
        HKEY_CURRENT_USER
    };

    let install_dir = read_reg_sz(root, r"Software\NaiHe\repkg-gui", "")
        .or_else(|| {
            std::env::current_exe()
                .ok()
                .and_then(|p| p.parent().map(|d| d.to_string_lossy().to_string()))
        })
        .unwrap_or_default();

    let (desktop_dir, start_menu_dir) = shortcut_locations(is_all_users);
    let _ = fs::remove_file(desktop_dir.join("repkg-gui.lnk"));
    let _ = fs::remove_file(start_menu_dir.join("repkg-gui.lnk"));
    let _ = fs::remove_dir(&start_menu_dir);

    let uninst_w = to_wide_null(r"Software\Microsoft\Windows\CurrentVersion\Uninstall\repkg-gui");
    let app_w = to_wide_null(r"Software\NaiHe\repkg-gui");
    unsafe {
        RegDeleteTreeW(root, uninst_w.as_ptr());
        RegDeleteTreeW(root, app_w.as_ptr());
    }

    if !install_dir.is_empty() {
        let dir_path = Path::new(&install_dir);
        let _ = fs::remove_file(dir_path.join("repkg-gui.exe"));
        let _ = fs::remove_file(dir_path.join("bin").join("RePKG.exe"));
        let _ = fs::remove_dir(dir_path.join("bin"));

        let uninst_exe = dir_path.join("uninstall.exe");
        let cmd_script = format!(
            "ping 127.0.0.1 -n 2 > nul & del /f /q \"{}\" & rmdir \"{}\"",
            uninst_exe.display(),
            dir_path.display()
        );
        let mut cmd = Command::new("cmd");
        cmd.args(["/C", &cmd_script]).creation_flags(CREATE_NO_WINDOW);
        let _ = cmd.spawn();
    }

    show_message_box("卸载完成", "repkg-gui 已成功卸载。", MB_OK | MB_ICONINFORMATION);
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
        required_bytes: required_bytes(),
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

        if install_scope == "allUsers" {
            #[cfg(windows)]
            {
                emit_progress(15, "extracting");
                run_elevated_install_process(&normalized_dir, create_shortcuts, &emit_progress)?;
                emit_progress(100, "done");
            }
            #[cfg(not(windows))]
            {
                perform_install(&normalized_dir, create_shortcuts, true, &emit_progress)?;
            }
        } else {
            perform_install(&normalized_dir, create_shortcuts, false, &emit_progress)?;
        }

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

fn try_run_cli_mode() -> Option<i32> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.iter().any(|a| a == "--elevated-install") {
        let mut dir = String::new();
        let mut is_all_users = true;
        let mut create_shortcuts = true;
        let mut i = 0;
        while i < args.len() {
            if args[i] == "--dir" && i + 1 < args.len() {
                dir = args[i + 1].clone();
                i += 2;
                continue;
            }
            if args[i] == "--scope" && i + 1 < args.len() {
                is_all_users = args[i + 1].eq_ignore_ascii_case("allUsers");
                i += 2;
                continue;
            }
            if args[i] == "--no-shortcuts" {
                create_shortcuts = false;
            }
            i += 1;
        }
        let normalized = normalize_install_dir(&dir);
        let noop = |_pct: u8, _stage: &str| {};
        return match perform_install(&normalized, create_shortcuts, is_all_users, &noop) {
            Ok(()) => Some(0),
            Err(err) => {
                #[cfg(windows)]
                show_message_box(
                    "安装失败",
                    &err,
                    windows_sys::Win32::UI::WindowsAndMessaging::MB_OK
                        | windows_sys::Win32::UI::WindowsAndMessaging::MB_ICONERROR,
                );
                Some(1)
            }
        };
    }

    if args.iter().any(|a| a == "--uninstall") {
        #[cfg(windows)]
        run_uninstall_cli(&args);
        return Some(0);
    }

    None
}

fn main() {
    if let Some(exit_code) = try_run_cli_mode() {
        std::process::exit(exit_code);
    }

    if !is_webview2_installed() {
        #[cfg(windows)]
        show_message_box(
            "缺少 WebView2 运行时",
            "运行 repkg-gui 安装程序需要 Microsoft Edge WebView2 Runtime。\n\n请先从微软官网安装 Evergreen WebView2 Runtime 后重试：\nhttps://go.microsoft.com/fwlink/p/?LinkId=2124703",
            windows_sys::Win32::UI::WindowsAndMessaging::MB_OK
                | windows_sys::Win32::UI::WindowsAndMessaging::MB_ICONWARNING,
        );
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

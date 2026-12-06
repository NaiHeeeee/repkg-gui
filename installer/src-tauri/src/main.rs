#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use serde::Serialize;
use std::fs;
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::Command;
use tauri::Emitter;
use tauri_plugin_dialog::DialogExt;
use windows_sys::Win32::System::Registry::{
    HKEY, HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE, RRF_SUBKEY_WOW6432KEY, RRF_SUBKEY_WOW6464KEY,
};

use processes::close_running_app;

mod payload;
mod payload_format;
mod processes;

const LICENSE_TEXT: &str = concat!(
    include_str!("../../../LICENSE"),
    "\n\n",
    include_str!("../../../src-tauri/crates/repkg-core/THIRD-PARTY-NOTICES.txt"),
);
const APP_VERSION: &str = env!("REPKG_APP_VERSION");
const CREATE_NO_WINDOW: u32 = 0x0800_0000;

fn required_bytes() -> u64 {
    payload::installed_size() + 12 * 1024 * 1024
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

struct HandleGuard(windows_sys::Win32::Foundation::HANDLE);

impl Drop for HandleGuard {
    fn drop(&mut self) {
        if !self.0.is_null() {
            unsafe {
                windows_sys::Win32::Foundation::CloseHandle(self.0);
            }
        }
    }
}

struct RegKeyGuard(windows_sys::Win32::System::Registry::HKEY);

impl Drop for RegKeyGuard {
    fn drop(&mut self) {
        if !self.0.is_null() {
            unsafe {
                windows_sys::Win32::System::Registry::RegCloseKey(self.0);
            }
        }
    }
}

fn to_wide_null(s: &str) -> Vec<u16> {
    s.encode_utf16().chain(std::iter::once(0)).collect()
}

fn show_message_box(title: &str, text: &str, flags: u32) -> i32 {
    use windows_sys::Win32::UI::WindowsAndMessaging::MessageBoxW;
    let title_w = to_wide_null(title);
    let text_w = to_wide_null(text);
    unsafe { MessageBoxW(std::ptr::null_mut(), text_w.as_ptr(), title_w.as_ptr(), flags) }
}

fn read_reg_sz(
    hkey_root: windows_sys::Win32::System::Registry::HKEY,
    subkey: &str,
    value_name: &str,
) -> Option<String> {
    read_reg_sz_in_view(hkey_root, subkey, value_name, 0)
}

fn read_reg_sz_in_view(hkey_root: HKEY, subkey: &str, value_name: &str, view: u32) -> Option<String> {
    use windows_sys::Win32::Foundation::ERROR_SUCCESS;
    use windows_sys::Win32::System::Registry::{RegGetValueW, RRF_RT_REG_SZ};

    let subkey_w = to_wide_null(subkey);
    let value_w = to_wide_null(value_name);
    let mut byte_len: u32 = 0;
    let query = unsafe {
        RegGetValueW(
            hkey_root,
            subkey_w.as_ptr(),
            value_w.as_ptr(),
            RRF_RT_REG_SZ | view,
            std::ptr::null_mut(),
            std::ptr::null_mut(),
            &mut byte_len,
        )
    };
    if query != ERROR_SUCCESS || byte_len < 2 {
        return None;
    }

    let mut buf: Vec<u16> = vec![0; (byte_len as usize).div_ceil(2)];
    let mut actual_len = (buf.len() * 2) as u32;
    let read = unsafe {
        RegGetValueW(
            hkey_root,
            subkey_w.as_ptr(),
            value_w.as_ptr(),
            RRF_RT_REG_SZ | view,
            std::ptr::null_mut(),
            buf.as_mut_ptr() as *mut _,
            &mut actual_len,
        )
    };
    if read != ERROR_SUCCESS {
        return None;
    }

    let slice = &buf[..(actual_len as usize) / 2];
    let len = slice.iter().position(|&c| c == 0).unwrap_or(slice.len());
    let s = String::from_utf16_lossy(&slice[..len]).trim().to_string();
    (!s.is_empty()).then_some(s)
}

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

fn create_reg_key(
    root: windows_sys::Win32::System::Registry::HKEY,
    subkey: &str,
) -> Result<RegKeyGuard, String> {
    use windows_sys::Win32::Foundation::ERROR_SUCCESS;
    use windows_sys::Win32::System::Registry::{RegCreateKeyExW, KEY_WOW64_64KEY, KEY_WRITE};

    let subkey_w = to_wide_null(subkey);
    let mut hkey = std::ptr::null_mut();
    let res = unsafe {
        RegCreateKeyExW(
            root, subkey_w.as_ptr(), 0, std::ptr::null(), 0, KEY_WRITE | KEY_WOW64_64KEY,
            std::ptr::null(), &mut hkey, std::ptr::null_mut(),
        )
    };
    if res != ERROR_SUCCESS {
        return Err(format!("创建注册表项失败 ({subkey}, 错误码: {res})"));
    }
    Ok(RegKeyGuard(hkey))
}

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

    subkeys
        .into_iter()
        .any(|(root, key)| read_reg_sz(root, key, "pv").is_some_and(|pv| pv != "0.0.0.0"))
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

fn normalized_path(path: &Path) -> PathBuf {
    let resolved = path.canonicalize().unwrap_or_else(|_| path.to_owned());
    let text = resolved.to_string_lossy().replace('/', "\\").to_lowercase();
    if let Some(unc) = text.strip_prefix(r"\\?\unc\") {
        PathBuf::from(format!(r"\\{unc}"))
    } else {
        PathBuf::from(text.strip_prefix(r"\\?\").unwrap_or(&text))
    }
}

fn read_exe_file_version(exe_path: &Path) -> Option<String> {
    use std::os::windows::ffi::OsStrExt;
    use windows_sys::Win32::Storage::FileSystem::{
        GetFileVersionInfoSizeW, GetFileVersionInfoW, VerQueryValueW, VS_FIXEDFILEINFO,
    };

    let path: Vec<u16> = exe_path.as_os_str().encode_wide().chain([0]).collect();
    let size = unsafe { GetFileVersionInfoSizeW(path.as_ptr(), std::ptr::null_mut()) };
    if size == 0 {
        return None;
    }
    let mut data = vec![0u32; (size as usize).div_ceil(4)];
    if unsafe { GetFileVersionInfoW(path.as_ptr(), 0, size, data.as_mut_ptr().cast()) } == 0 {
        return None;
    }

    let mut info = std::ptr::null_mut();
    let mut len = 0;
    let root = [u16::from(b'\\'), 0];
    if unsafe { VerQueryValueW(data.as_ptr().cast(), root.as_ptr(), &mut info, &mut len) } == 0
        || info.is_null()
        || (len as usize) < std::mem::size_of::<VS_FIXEDFILEINFO>()
    {
        return None;
    }
    let info = unsafe { info.cast::<VS_FIXEDFILEINFO>().read_unaligned() };
    if info.dwSignature != 0xFEEF_04BD {
        return None;
    }
    let major = info.dwFileVersionMS >> 16;
    let minor = info.dwFileVersionMS & 0xFFFF;
    let patch = info.dwFileVersionLS >> 16;
    let build = info.dwFileVersionLS & 0xFFFF;
    if build == 0 {
        Some(format!("{major}.{minor}.{patch}"))
    } else {
        Some(format!("{major}.{minor}.{patch}.{build}"))
    }
}

fn compare_versions(left: &str, right: &str) -> std::cmp::Ordering {
    use std::cmp::Ordering;

    fn parse(version: &str) -> Option<([u64; 4], Option<&str>)> {
        let version = version.trim().trim_start_matches(['v', 'V']);
        let core = version.split('+').next()?;
        let (numbers, prerelease) = core
            .split_once('-')
            .map_or((core, None), |(numbers, pre)| (numbers, Some(pre)));
        let mut result = [0; 4];
        for (index, number) in numbers.split('.').enumerate() {
            *result.get_mut(index)? = number.parse().ok()?;
        }
        Some((result, prerelease))
    }

    let (Some((left_numbers, left_pre)), Some((right_numbers, right_pre))) =
        (parse(left), parse(right))
    else {
        return parse(left).is_some().cmp(&parse(right).is_some());
    };
    left_numbers.cmp(&right_numbers).then_with(|| match (left_pre, right_pre) {
        (None, None) => Ordering::Equal,
        (None, Some(_)) => Ordering::Greater,
        (Some(_), None) => Ordering::Less,
        (Some(left), Some(right)) => {
            let mut right_parts = right.split('.');
            for left in left.split('.') {
                let Some(right) = right_parts.next() else {
                    return Ordering::Greater;
                };
                let numeric = |part: &str| part.bytes().all(|byte| byte.is_ascii_digit());
                let order = match (numeric(left), numeric(right)) {
                    (true, true) => left.len().cmp(&right.len()).then_with(|| left.cmp(right)),
                    (true, false) => Ordering::Less,
                    (false, true) => Ordering::Greater,
                    (false, false) => left.cmp(right),
                };
                if order != Ordering::Equal {
                    return order;
                }
            }
            if right_parts.next().is_some() { Ordering::Less } else { Ordering::Equal }
        }
    })
}

const APP_REGISTRY_KEY: &str = r"Software\NaiHe\repkg-gui";
const UNINSTALL_REGISTRY_KEY: &str = r"Software\Microsoft\Windows\CurrentVersion\Uninstall\repkg-gui";
const WOW_UNINSTALL_REGISTRY_KEY: &str =
    r"Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\repkg-gui";
const REGISTRY_VIEWS: [(&str, u32); 3] = [
    (UNINSTALL_REGISTRY_KEY, RRF_SUBKEY_WOW6464KEY),
    (UNINSTALL_REGISTRY_KEY, RRF_SUBKEY_WOW6432KEY),
    (WOW_UNINSTALL_REGISTRY_KEY, RRF_SUBKEY_WOW6464KEY),
];

struct RegisteredInstall {
    directory: PathBuf,
    display_version: Option<String>,
}

fn registered_install(root: HKEY, key: &str, view: u32) -> Option<RegisteredInstall> {
    let display_version = read_reg_sz_in_view(root, key, "DisplayVersion", view);
    let location = read_reg_sz_in_view(root, key, "InstallLocation", view);
    if location.is_none() && display_version.is_none() {
        return None;
    }
    let directory = PathBuf::from(location.or_else(|| read_reg_sz_in_view(root, APP_REGISTRY_KEY, "", view))?);
    directory.is_absolute().then_some(RegisteredInstall { directory, display_version })
}

fn version_in_directory(directory: &Path, registry_version: Option<&str>) -> Option<String> {
    let exe = directory.join("repkg-gui.exe");
    if !exe.is_file() {
        return None;
    }
    read_exe_file_version(&exe).or_else(|| registry_version.map(str::to_owned))
}

fn detect_scope_install(root: HKEY, default_dir: &str) -> Option<(PathBuf, String)> {
    REGISTRY_VIEWS
        .into_iter()
        .filter_map(|(key, view)| registered_install(root, key, view))
        .filter_map(|entry| {
            let version = version_in_directory(&entry.directory, entry.display_version.as_deref())?;
            Some((entry.directory, version))
        })
        .max_by(|(_, left), (_, right)| compare_versions(left, right))
        .or_else(|| {
            let directory = PathBuf::from(default_dir);
            let version = version_in_directory(&directory, None)?;
            Some((directory, version))
        })
}

fn detect_existing_install() -> (Option<String>, &'static str, [String; 2]) {
    let mut directories = [current_user_default_dir(), all_users_default_dir()];
    let current = detect_scope_install(HKEY_CURRENT_USER, &directories[0]).map(|(path, version)| {
        directories[0] = path.to_string_lossy().into_owned();
        version
    });
    let machine = detect_scope_install(HKEY_LOCAL_MACHINE, &directories[1]).map(|(path, version)| {
        directories[1] = path.to_string_lossy().into_owned();
        version
    });
    let use_machine = machine.as_ref().is_some_and(|machine| {
        current.as_ref().is_none_or(|current| compare_versions(machine, current).is_gt())
    });
    if use_machine {
        (machine, "allUsers", directories)
    } else {
        (current, "currentUser", directories)
    }
}

#[tauri::command]
fn detect_install_version(install_dir: String, install_scope: String) -> Option<String> {
    if install_dir.trim().is_empty() {
        return None;
    }
    let directory = PathBuf::from(normalize_install_dir(&install_dir));
    let exe = directory.join("repkg-gui.exe");
    if !directory.is_absolute() || !exe.is_file() {
        return None;
    }
    read_exe_file_version(&exe).or_else(|| {
        let root = if install_scope == "allUsers" { HKEY_LOCAL_MACHINE } else { HKEY_CURRENT_USER };
        let directory = normalized_path(&directory);
        REGISTRY_VIEWS
            .into_iter()
            .filter_map(|(key, view)| registered_install(root, key, view))
            .filter(|entry| normalized_path(&entry.directory) == directory)
            .find_map(|entry| entry.display_version)
    })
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

fn create_shortcuts_via_powershell(
    lnk_paths: &[&Path],
    target_path: &Path,
    working_dir: &Path,
) -> Result<(), String> {
    for lnk_path in lnk_paths {
        if let Some(parent) = lnk_path.parent() {
            fs::create_dir_all(parent)
                .map_err(|e| format!("创建快捷方式目录失败 ({}): {e}", parent.display()))?;
        }
    }

    let joined = lnk_paths
        .iter()
        .map(|p| p.to_string_lossy().into_owned())
        .collect::<Vec<_>>()
        .join("\n");

    let script = "$ws = New-Object -ComObject WScript.Shell; \
        foreach ($p in ($env:REPKG_LNK_PATHS -split \"`n\")) { \
            if (-not $p) { continue }; \
            $sc = $ws.CreateShortcut($p); \
            $sc.TargetPath = $env:REPKG_TARGET_PATH; \
            $sc.WorkingDirectory = $env:REPKG_WORK_DIR; \
            $sc.IconLocation = \"$($env:REPKG_TARGET_PATH),0\"; \
            $sc.Save() \
        }";

    let mut cmd = Command::new("powershell");
    cmd.args(["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", script])
        .env("REPKG_LNK_PATHS", joined)
        .env("REPKG_TARGET_PATH", target_path)
        .env("REPKG_WORK_DIR", working_dir)
        .creation_flags(CREATE_NO_WINDOW);

    let status = cmd
        .status()
        .map_err(|e| format!("创建快捷方式失败: {e}"))?;
    if !status.success() {
        return Err("创建快捷方式失败".to_string());
    }
    Ok(())
}

fn clean_stale_install_registry(root: HKEY, directory: &Path) {
    use windows_sys::Win32::System::Registry::{RegDeleteKeyExW, KEY_WOW64_32KEY, KEY_WOW64_64KEY};

    let destination = normalized_path(directory);
    let is_stale = |old: &Path| {
        normalized_path(old) == destination
            || match fs::metadata(old.join("repkg-gui.exe")) {
                Ok(metadata) => !metadata.is_file(),
                Err(error) => matches!(
                    error.kind(),
                    std::io::ErrorKind::NotFound | std::io::ErrorKind::NotADirectory
                ),
            }
    };
    let other = if root == HKEY_LOCAL_MACHINE { HKEY_CURRENT_USER } else { HKEY_LOCAL_MACHINE };
    // Use the explicit WOW subkey for the current hive. In a shared registry view,
    // opening the normal key with the 32-bit flag can return the key just written.
    let candidates = [
        (root, WOW_UNINSTALL_REGISTRY_KEY, RRF_SUBKEY_WOW6464KEY, KEY_WOW64_64KEY),
        (other, UNINSTALL_REGISTRY_KEY, RRF_SUBKEY_WOW6464KEY, KEY_WOW64_64KEY),
        (other, UNINSTALL_REGISTRY_KEY, RRF_SUBKEY_WOW6432KEY, KEY_WOW64_32KEY),
        (other, WOW_UNINSTALL_REGISTRY_KEY, RRF_SUBKEY_WOW6464KEY, KEY_WOW64_64KEY),
    ];
    for (hive, key, read_view, write_view) in candidates {
        if registered_install(hive, key, read_view).is_some_and(|entry| is_stale(&entry.directory)) {
            unsafe { RegDeleteKeyExW(hive, to_wide_null(key).as_ptr(), write_view, 0) };
        }
    }
    for (read_view, write_view) in [
        (RRF_SUBKEY_WOW6464KEY, KEY_WOW64_64KEY),
        (RRF_SUBKEY_WOW6432KEY, KEY_WOW64_32KEY),
    ] {
        if read_reg_sz_in_view(other, APP_REGISTRY_KEY, "", read_view)
            .map(PathBuf::from)
            .is_some_and(|path| path.is_absolute() && is_stale(&path))
        {
            unsafe { RegDeleteKeyExW(other, to_wide_null(APP_REGISTRY_KEY).as_ptr(), write_view, 0) };
        }
    }
}

fn write_install_registry(install_dir: &str, is_all_users: bool) -> Result<(), String> {

    let root = if is_all_users {
        HKEY_LOCAL_MACHINE
    } else {
        HKEY_CURRENT_USER
    };
    let scope_arg = if is_all_users { "allUsers" } else { "currentUser" };

    let app_key = create_reg_key(root, APP_REGISTRY_KEY)?;
    write_reg_sz(app_key.0, "", install_dir)?;

    let uninst_key = create_reg_key(root, UNINSTALL_REGISTRY_KEY)?;

    let main_exe = Path::new(install_dir).join("repkg-gui.exe");
    let uninst_exe = Path::new(install_dir).join("uninstall.exe");
    let estimated_kb = (payload::installed_size() / 1024) as u32;

    write_reg_sz(uninst_key.0, "DisplayName", "repkg-gui")?;
    write_reg_sz(uninst_key.0, "DisplayVersion", APP_VERSION)?;
    write_reg_sz(uninst_key.0, "Publisher", "NaiHe")?;
    write_reg_sz(uninst_key.0, "DisplayIcon", &main_exe.to_string_lossy())?;
    write_reg_sz(uninst_key.0, "InstallLocation", install_dir)?;
    write_reg_sz(
        uninst_key.0,
        "UninstallString",
        &format!("\"{}\" --uninstall --scope {scope_arg}", uninst_exe.display()),
    )?;
    write_reg_dword(uninst_key.0, "NoModify", 1)?;
    write_reg_dword(uninst_key.0, "NoRepair", 1)?;
    write_reg_dword(uninst_key.0, "EstimatedSize", estimated_kb)?;
    clean_stale_install_registry(root, Path::new(install_dir));
    Ok(())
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
    emit_progress(10, "preparing");
    let dir_path = Path::new(install_dir);
    close_running_app(dir_path)?;
    fs::create_dir_all(dir_path)
        .map_err(|e| format!("创建安装目录失败 ({install_dir}): {e}"))?;

    emit_progress(30, "installing");
    let current_exe = std::env::current_exe()
        .map_err(|e| format!("无法获取当前安装程序路径: {e}"))?;
    payload::install(dir_path, &current_exe)?;
    let main_exe = dir_path.join("repkg-gui.exe");

    emit_progress(72, "installing");
    remove_component(dir_path, "bin", "RePKG.exe")?;

    emit_progress(84, "installing");
    if create_shortcuts {
        let (desktop_dir, start_menu_dir) = shortcut_locations(is_all_users);
        let desktop_lnk = desktop_dir.join("repkg-gui.lnk");
        let start_lnk = start_menu_dir.join("repkg-gui.lnk");
        create_shortcuts_via_powershell(&[&desktop_lnk, &start_lnk], &main_exe, dir_path)?;
    }

    emit_progress(94, "installing");
    write_install_registry(install_dir, is_all_users)?;

    if !main_exe.exists() {
        return Err(format!("安装校验失败，未找到主程序 ({})", main_exe.display()));
    }

    emit_progress(100, "done");
    Ok(())
}

fn launch_elevated_self(
    params: &str,
    show_cmd: i32,
    capture_process: bool,
) -> Result<Option<HandleGuard>, String> {
    use windows_sys::Win32::Foundation::{GetLastError, ERROR_CANCELLED};
    use windows_sys::Win32::UI::Shell::{ShellExecuteExW, SEE_MASK_NOCLOSEPROCESS, SHELLEXECUTEINFOW};

    let current_exe = std::env::current_exe()
        .map_err(|e| format!("无法获取当前安装程序路径: {e}"))?;
    let verb_w = to_wide_null("runas");
    let file_w = to_wide_null(&current_exe.to_string_lossy());
    let params_w = to_wide_null(params);

    let mut sei: SHELLEXECUTEINFOW = unsafe { std::mem::zeroed() };
    sei.cbSize = std::mem::size_of::<SHELLEXECUTEINFOW>() as u32;
    if capture_process {
        sei.fMask = SEE_MASK_NOCLOSEPROCESS;
    }
    sei.lpVerb = verb_w.as_ptr();
    sei.lpFile = file_w.as_ptr();
    sei.lpParameters = params_w.as_ptr();
    sei.nShow = show_cmd;

    if unsafe { ShellExecuteExW(&mut sei) } == 0 {
        let err_code = unsafe { GetLastError() };
        if err_code == ERROR_CANCELLED {
            return Err("已取消管理员权限授权。".to_string());
        }
        return Err(format!("请求管理员权限失败 (错误码: {err_code})。"));
    }

    if capture_process {
        if sei.hProcess.is_null() {
            return Err("未能获取安装进程句柄，请重试。".to_string());
        }
        Ok(Some(HandleGuard(sei.hProcess)))
    } else {
        Ok(None)
    }
}

fn run_elevated_install_process<F>(
    install_dir: &str,
    create_shortcuts: bool,
    emit_progress: &F,
) -> Result<(), String>
where
    F: Fn(u8, &str),
{
    use windows_sys::Win32::Foundation::{GetLastError, WAIT_OBJECT_0};
    use windows_sys::Win32::System::Threading::{GetExitCodeProcess, WaitForSingleObject, INFINITE};
    use windows_sys::Win32::UI::WindowsAndMessaging::SW_HIDE;

    let shortcut_flag = if create_shortcuts { "" } else { " --no-shortcuts" };
    let params = format!("--elevated-install --dir \"{install_dir}\" --scope allUsers{shortcut_flag}");
    let proc_guard = launch_elevated_self(&params, SW_HIDE, true)?
        .ok_or_else(|| "未能获取安装进程句柄，请重试。".to_string())?;

    emit_progress(0, "installing_elevated");

    let wait_res = unsafe { WaitForSingleObject(proc_guard.0, INFINITE) };
    if wait_res != WAIT_OBJECT_0 {
        let err_code = unsafe { GetLastError() };
        return Err(format!("等待安装进程时出错 (错误码: {err_code})。"));
    }

    let mut exit_code: u32 = 1;
    let got_code = unsafe { GetExitCodeProcess(proc_guard.0, &mut exit_code) };
    if got_code == 0 || exit_code != 0 {
        return Err(format!(
            "管理员安装进程异常退出 (退出码: {exit_code})。请确认 repkg-gui 未在运行中，或目标目录具备写入权限。"
        ));
    }
    Ok(())
}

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

fn remove_component(install_dir: &Path, name: &str, filename: &str) -> Result<(), String> {
    let directory = install_dir.join(name);
    match fs::symlink_metadata(&directory) {
        Ok(metadata) if payload::is_regular_dir(&metadata) => {}
        Ok(_) => return Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(error) => return Err(format!("无法读取组件目录 {}: {error}", directory.display())),
    }
    remove_file_if_exists(&directory.join(filename))?;
    match fs::remove_dir(&directory) {
        Ok(()) => Ok(()),
        Err(error) if matches!(error.kind(), std::io::ErrorKind::NotFound | std::io::ErrorKind::DirectoryNotEmpty) => Ok(()),
        Err(error) => Err(format!("无法删除组件目录 {}: {error}", directory.display())),
    }
}

fn remove_file_if_exists(path: &Path) -> Result<(), String> {
    match payload::retry_file_operation(|| fs::remove_file(path)) {
        Ok(()) => Ok(()),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(e) => Err(format!("无法删除 {}: {e}", path.display())),
    }
}

fn run_uninstall_cli(args: &[String]) {
    use windows_sys::Win32::Foundation::{ERROR_FILE_NOT_FOUND, ERROR_SUCCESS};
    use windows_sys::Win32::System::Registry::{
        RegDeleteTreeW, HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE,
    };
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        IDYES, MB_ICONERROR, MB_ICONINFORMATION, MB_ICONQUESTION, MB_ICONWARNING, MB_OK, MB_YESNO,
        SW_SHOWNORMAL,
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
        if let Err(err) = launch_elevated_self("--uninstall --scope allUsers --elevated", SW_SHOWNORMAL, false) {
            show_message_box("卸载失败", &err, MB_OK | MB_ICONERROR);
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

    let root = if is_all_users {
        HKEY_LOCAL_MACHINE
    } else {
        HKEY_CURRENT_USER
    };

    let current_exe = std::env::current_exe().ok();
    let uninstaller_dir = current_exe.as_deref().filter(|exe| {
        exe.file_name().is_some_and(|name| name.eq_ignore_ascii_case("uninstall.exe"))
    }).and_then(Path::parent);
    let install_dir = uninstaller_dir.map(|directory| directory.to_string_lossy().into_owned())
        .or_else(|| read_reg_sz(root, APP_REGISTRY_KEY, ""))
        .or_else(|| current_exe.as_deref()?.parent().map(|path| path.to_string_lossy().into_owned()))
        .unwrap_or_default();

    if !install_dir.is_empty() {
        if let Err(err) = close_running_app(Path::new(&install_dir)) {
            show_message_box("卸载失败", &err, MB_OK | MB_ICONERROR);
            return;
        }
    }

    let mut warnings = Vec::new();

    let (desktop_dir, start_menu_dir) = shortcut_locations(is_all_users);
    for shortcut in [desktop_dir.join("repkg-gui.lnk"), start_menu_dir.join("repkg-gui.lnk")] {
        if let Err(err) = remove_file_if_exists(&shortcut) {
            warnings.push(err);
        }
    }
    let _ = fs::remove_dir(&start_menu_dir);

    for subkey in [
        r"Software\Microsoft\Windows\CurrentVersion\Uninstall\repkg-gui",
        r"Software\NaiHe\repkg-gui",
    ] {
        let key_w = to_wide_null(subkey);
        let res = unsafe { RegDeleteTreeW(root, key_w.as_ptr()) };
        if res != ERROR_SUCCESS && res != ERROR_FILE_NOT_FOUND {
            warnings.push(format!("无法删除注册表项 {subkey} (错误码: {res})"));
        }
    }

    if !install_dir.is_empty() {
        let dir_path = Path::new(&install_dir);
        for file in ["repkg-gui.exe", "LICENSE", "THIRD-PARTY-NOTICES.txt"] {
            if let Err(err) = remove_file_if_exists(&dir_path.join(file)) {
                warnings.push(err);
            }
        }
        for (directory, file) in [("lib", "repkg_core.dll"), ("bin", "RePKG.exe")] {
            if let Err(err) = remove_component(dir_path, directory, file) {
                warnings.push(err);
            }
        }
    }

    if warnings.is_empty() {
        show_message_box("卸载完成", "repkg-gui 已卸载。", MB_OK | MB_ICONINFORMATION);
    } else {
        show_message_box(
            "卸载未完全清理",
            &format!("部分项目未能删除：\n{}", warnings.join("\n")),
            MB_OK | MB_ICONWARNING,
        );
    }

    if !install_dir.is_empty() {
        let dir_path = Path::new(&install_dir);
        let _ = uninstall_cleanup_command(dir_path).spawn();
    }
}

fn uninstall_cleanup_command(directory: &Path) -> Command {
    // Delayed expansion inserts paths after cmd parses the command separators.
    let mut command = Command::new("cmd.exe");
    command
        .args(["/D", "/V:ON", "/C"])
        .raw_arg(r#"ping 127.0.0.1 -n 2 > nul & del /f /q "!REPKG_UNINSTALL_EXE!" & rmdir "!REPKG_UNINSTALL_DIR!""#)
        .env("REPKG_UNINSTALL_EXE", directory.join("uninstall.exe"))
        .env("REPKG_UNINSTALL_DIR", directory)
        .creation_flags(CREATE_NO_WINDOW);
    command
}

#[tauri::command]
fn get_installer_info() -> InstallerInfo {
    let (existing_version, default_scope, [current_user_dir, all_users_dir]) = detect_existing_install();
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
        default_scope: default_scope.to_owned(),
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

        if install_scope == "allUsers" && !has_hklm_write_access() {
            run_elevated_install_process(&normalized_dir, create_shortcuts, &emit_progress)?;
            emit_progress(100, "done");
        } else {
            perform_install(&normalized_dir, create_shortcuts, install_scope == "allUsers", &emit_progress)?;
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
            detect_install_version,
            get_disk_free_space,
            pick_install_dir,
            start_install,
            launch_app,
        ])
        .run(tauri::generate_context!())
        .expect("error while running repkg-gui installer");
}

#[cfg(test)]
mod component_tests {
    use super::*;

    #[test]
    fn compares_numeric_versions_and_semver_prereleases() {
        use std::cmp::Ordering::{Equal, Greater, Less};

        for (left, right, order) in [
            ("0.9.2", "1.0.0", Less),
            ("0.10.0", "0.9.2", Greater),
            ("1.0.0", "1.0.0", Equal),
            ("1.2.0", "1.0.0", Greater),
            ("1.0.0.7", "1.0.0.6", Greater),
            ("1.0.0.0", "1.0.0", Equal),
            ("1.0.0-rc.2", "1.0.0-rc.10", Less),
            ("1.0.0-rc.10", "1.0.0", Less),
            ("1.0.0+build1", "1.0.0+build2", Equal),
        ] {
            assert_eq!(compare_versions(left, right), order, "{left} vs {right}");
        }
    }

    #[test]
    fn process_paths_match_exact_install_directory_boundaries() {
        let directory = normalized_path(Path::new(r"C:\App\"));
        for image in [r"c:\app\repkg-gui.exe", r"C:\APP\bin\RePKG.exe", r"\\?\C:\App\repkg-gui.exe"] {
            assert!(processes::path_is_inside(Path::new(image), &directory), "{image}");
        }
        for image in [r"C:\app-2\repkg-gui.exe", r"D:\app\repkg-gui.exe", r"C:\app"] {
            assert!(!processes::path_is_inside(Path::new(image), &directory), "{image}");
        }
    }

    #[test]
    fn shutdown_terminates_target_processes_without_stopping_portable_app() {
        let temporary = tempfile::tempdir().unwrap();
        let installed = temporary.path().join("app");
        let legacy_bin = installed.join("bin");
        let portable = temporary.path().join("app-2");
        fs::create_dir_all(&legacy_bin).unwrap();
        fs::create_dir(&portable).unwrap();

        let ping = PathBuf::from(std::env::var_os("SystemRoot").unwrap())
            .join("System32").join("PING.EXE");
        let start = |directory: &Path, name| {
            let executable = directory.join(name);
            fs::copy(&ping, &executable).unwrap();
            Command::new(executable)
                .args(["-n", "30", "127.0.0.1"])
                .creation_flags(CREATE_NO_WINDOW)
                .spawn()
                .unwrap()
        };
        let mut main = start(&installed, "repkg-gui.exe");
        let mut legacy = start(&legacy_bin, "RePKG.exe");
        let mut other = start(&portable, "repkg-gui.exe");

        let result = close_running_app(&installed);
        let main_status = main.try_wait().unwrap();
        let legacy_status = legacy.try_wait().unwrap();
        let other_status = other.try_wait().unwrap();
        // Clean up the test processes even if a shutdown assertion fails.
        for child in [&mut main, &mut legacy, &mut other] {
            let _ = child.kill();
            let _ = child.wait();
        }
        result.unwrap();
        assert!(main_status.is_some());
        assert!(legacy_status.is_some());
        assert!(other_status.is_none());
    }

    #[test]
    fn reads_version_from_system_pe_and_rejects_non_pe() {
        let system_exe = PathBuf::from(std::env::var_os("SystemRoot").unwrap())
            .join("System32").join("cmd.exe");
        let version = read_exe_file_version(&system_exe).expect("cmd.exe should have fixed PE version info");
        let components: Vec<_> = version.split('.').collect();
        assert!((3..=4).contains(&components.len()));
        assert!(components.iter().all(|component| component.parse::<u16>().is_ok()));
        assert_ne!(components[0], "0");

        let temporary = tempfile::tempdir().unwrap();
        let invalid = temporary.path().join("not-a-pe.exe");
        fs::write(&invalid, b"not a PE file").unwrap();
        assert_eq!(read_exe_file_version(&invalid), None);
    }

    #[test]
    fn registry_version_requires_a_real_executable_and_yields_to_pe() {
        let temporary = tempfile::tempdir().unwrap();
        let directory = temporary.path();
        let exe = directory.join("repkg-gui.exe");
        assert_eq!(version_in_directory(directory, Some("0.8.0")), None);
        fs::create_dir(&exe).unwrap();
        assert_eq!(version_in_directory(directory, Some("0.8.0")), None);
        fs::remove_dir(&exe).unwrap();
        fs::write(&exe, b"no version resource").unwrap();
        assert_eq!(version_in_directory(directory, Some("0.8.0")).as_deref(), Some("0.8.0"));
        assert_eq!(version_in_directory(directory, None), None);

        let system_exe = PathBuf::from(std::env::var_os("SystemRoot").unwrap())
            .join("System32").join("cmd.exe");
        fs::copy(system_exe, &exe).unwrap();
        let pe_version = read_exe_file_version(&exe).unwrap();
        assert_eq!(version_in_directory(directory, Some("0.8.0")), Some(pe_version));
    }

    #[test]
    fn self_removal_handles_spaces_and_shell_metacharacters_in_install_path() {
        let root = tempfile::tempdir().unwrap();
        let directory = root.path().join("test & ! % directory");
        fs::create_dir(&directory).unwrap();
        fs::write(directory.join("uninstall.exe"), b"fixture").unwrap();
        assert!(uninstall_cleanup_command(&directory).status().unwrap().success());
        assert!(!directory.exists());
    }

    #[test]
    fn component_cleanup_removes_only_known_files_and_empty_directories() {
        let root = tempfile::tempdir().unwrap();
        for (directory, file) in [("lib", "repkg_core.dll"), ("bin", "RePKG.exe")] {
            let folder = root.path().join(directory);
            fs::create_dir(&folder).unwrap();
            fs::write(folder.join(file), b"component").unwrap();
            fs::write(folder.join("keep.txt"), b"user file").unwrap();
            remove_component(root.path(), directory, file).unwrap();
            assert!(!folder.join(file).exists());
            assert_eq!(fs::read(folder.join("keep.txt")).unwrap(), b"user file");
            fs::remove_file(folder.join("keep.txt")).unwrap();
            remove_component(root.path(), directory, file).unwrap();
            assert!(!folder.exists());
        }
    }
}

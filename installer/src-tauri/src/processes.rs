use super::{normalized_path, HandleGuard};
use std::ffi::OsString;
use std::io;
use std::os::windows::ffi::OsStringExt;
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};
use windows_sys::Win32::Foundation::{
    ERROR_ACCESS_DENIED, ERROR_INVALID_PARAMETER, ERROR_NO_MORE_FILES, HWND, INVALID_HANDLE_VALUE,
    LPARAM, WAIT_FAILED, WAIT_OBJECT_0,
};
use windows_sys::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, Process32FirstW, Process32NextW, PROCESSENTRY32W, TH32CS_SNAPPROCESS,
};
use windows_sys::Win32::System::Threading::{
    OpenProcess, QueryFullProcessImageNameW, TerminateProcess, WaitForSingleObject,
    PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SYNCHRONIZE, PROCESS_TERMINATE,
};
use windows_sys::Win32::UI::WindowsAndMessaging::{
    EnumWindows, GetWindowThreadProcessId, PostMessageW, WM_CLOSE,
};

struct TargetProcess {
    pid: u32,
    _query_handle: HandleGuard, // Keep the process identity alive until the shutdown attempt ends.
}

pub(super) fn path_is_inside(image: &Path, normalized_directory: &Path) -> bool {
    let image = normalized_path(image);
    image != normalized_directory && image.starts_with(normalized_directory)
}

fn processes_in_directory(directory: &Path) -> io::Result<Vec<TargetProcess>> {
    let snapshot = unsafe { CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0) };
    if snapshot == INVALID_HANDLE_VALUE {
        return Err(io::Error::last_os_error());
    }
    let snapshot = HandleGuard(snapshot);
    let mut entry = PROCESSENTRY32W {
        dwSize: std::mem::size_of::<PROCESSENTRY32W>() as u32,
        ..unsafe { std::mem::zeroed() }
    };
    let mut image = vec![0u16; 32768];
    let mut matches = Vec::new();
    let self_pid = std::process::id();
    let mut success = unsafe { Process32FirstW(snapshot.0, &mut entry) };
    while success != 0 {
        let pid = entry.th32ProcessID;
        if pid != self_pid {
            let handle = unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, pid) };
            if !handle.is_null() {
                let handle = HandleGuard(handle);
                let mut len = image.len() as u32;
                if unsafe { QueryFullProcessImageNameW(handle.0, 0, image.as_mut_ptr(), &mut len) } != 0 {
                    let path = PathBuf::from(OsString::from_wide(&image[..len as usize]));
                    if path_is_inside(&path, directory) {
                        matches.push(TargetProcess { pid, _query_handle: handle });
                    }
                }
            }
        }
        success = unsafe { Process32NextW(snapshot.0, &mut entry) };
    }
    let error = io::Error::last_os_error();
    if error.raw_os_error() != Some(ERROR_NO_MORE_FILES as i32) {
        return Err(error);
    }
    Ok(matches)
}

unsafe extern "system" fn request_window_close(window: HWND, context: LPARAM) -> i32 {
    let processes = unsafe { &*(context as *const Vec<TargetProcess>) };
    let mut pid = 0;
    unsafe { GetWindowThreadProcessId(window, &mut pid) };
    if processes.iter().any(|process| process.pid == pid) {
        unsafe { PostMessageW(window, WM_CLOSE, 0, 0) };
    }
    1
}

fn shutdown_error(error: io::Error) -> String {
    if error.raw_os_error() == Some(ERROR_ACCESS_DENIED as i32) {
        return "目标安装目录内有高权限旧进程正在运行。请手动退出旧程序，或以管理员身份运行安装程序。".into();
    }
    format!("无法关闭目标安装目录内的进程: {error}")
}

fn terminate(process: &TargetProcess) -> Result<(), String> {
    let handle = unsafe { OpenProcess(PROCESS_TERMINATE | PROCESS_SYNCHRONIZE, 0, process.pid) };
    if handle.is_null() {
        let error = io::Error::last_os_error();
        if error.raw_os_error() == Some(ERROR_INVALID_PARAMETER as i32) {
            return Ok(()); // The process exited after the snapshot.
        }
        return Err(shutdown_error(error));
    }
    let handle = HandleGuard(handle);
    if unsafe { TerminateProcess(handle.0, 1) } == 0 {
        let error = io::Error::last_os_error();
        if unsafe { WaitForSingleObject(handle.0, 0) } == WAIT_OBJECT_0 {
            return Ok(());
        }
        return Err(shutdown_error(error));
    }
    if unsafe { WaitForSingleObject(handle.0, 1000) } == WAIT_FAILED {
        return Err(shutdown_error(io::Error::last_os_error()));
    }
    Ok(())
}

pub(super) fn close_running_app(install_dir: &Path) -> Result<(), String> {
    if !install_dir.join("repkg-gui.exe").is_file()
        && !install_dir.join("bin").join("RePKG.exe").is_file()
    {
        return Ok(());
    }
    let directory = normalized_path(install_dir);
    let scan = || {
        processes_in_directory(&directory)
            .map_err(|error| format!("无法枚举目标安装目录内的进程: {error}"))
    };
    let mut processes = scan()?;
    if processes.is_empty() {
        return Ok(());
    }

    unsafe { EnumWindows(Some(request_window_close), &processes as *const _ as LPARAM) };
    let deadline = Instant::now() + Duration::from_secs(3);
    loop {
        let remaining = deadline.saturating_duration_since(Instant::now());
        if remaining.is_zero() {
            break;
        }
        std::thread::sleep(remaining.min(Duration::from_millis(150)));
        processes = scan()?;
        if processes.is_empty() {
            return Ok(());
        }
    }

    for _ in 0..3 {
        for process in &processes {
            terminate(process)?;
        }
        processes = scan()?;
        if processes.is_empty() {
            return Ok(());
        }
    }
    Err("目标安装目录内仍有进程正在运行，请手动退出后重试。".into())
}

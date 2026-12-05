use super::ExtractRequest;
use std::fs::{File, OpenOptions};
use std::io;
use std::os::windows::ffi::OsStrExt;
use std::os::windows::fs::{MetadataExt, OpenOptionsExt};
use std::path::Path;
use windows_sys::Win32::Foundation::{FreeLibrary, HMODULE};
use windows_sys::Win32::Storage::FileSystem::{
    FILE_ATTRIBUTE_REPARSE_POINT, FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT,
    FILE_SHARE_READ, FILE_SHARE_WRITE,
};
use windows_sys::Win32::System::Diagnostics::Debug::{
    GetThreadErrorMode, SetThreadErrorMode, SEM_FAILCRITICALERRORS, SEM_NOOPENFILEERRORBOX,
};
use windows_sys::Win32::System::LibraryLoader::{
    GetProcAddress, LoadLibraryExW, LOAD_LIBRARY_SEARCH_SYSTEM32,
};

const DLL_NAME: &str = "repkg_core.dll";
type Extract = unsafe extern "C" fn(*const u8, usize, *mut u8, usize) -> u32;

struct Module(HMODULE);

impl Drop for Module {
    fn drop(&mut self) {
        unsafe { FreeLibrary(self.0) };
    }
}

pub(crate) fn extract_file(request: &ExtractRequest) -> io::Result<()> {
    #[cfg(not(test))]
    let installation = std::env::current_exe()?.canonicalize()?;
    #[cfg(not(test))]
    let installation = installation
        .parent()
        .ok_or_else(|| io::Error::other("无法获取安装目录"))?;
    #[cfg(test)]
    let installation = test_installation();
    extract_from(installation, request)
}

fn extract_from(installation: &Path, request: &ExtractRequest) -> io::Result<()> {
    let library = installation.join("lib");
    let path = library.join(DLL_NAME);
    // Open the paths themselves and deny replacement until the system loader has
    // opened the verified file. A junction or symbolic link is rejected.
    let _directory = pin_unredirected(&library, true).map_err(core_load_error)?;
    let _file = pin_unredirected(&path, false).map_err(core_load_error)?;
    let wide: Vec<u16> = path.as_os_str().encode_wide().chain(Some(0)).collect();
    let module = load_without_dialogs(&wide).map_err(core_load_error)?;
    let symbol = unsafe { GetProcAddress(module.0, c"repkg_extract_v1".as_ptr().cast()) }
        .ok_or_else(|| core_load_error(io::Error::other("解包引擎接口版本不兼容")))?;
    // The versioned symbol has the signature shared with repkg-core.
    let extract: Extract = unsafe { std::mem::transmute(symbol) };
    let json = serde_json::to_vec(request).map_err(io::Error::other)?;
    let mut message = [0u8; 4096];
    let status = unsafe {
        extract(
            json.as_ptr(),
            json.len(),
            message.as_mut_ptr(),
            message.len(),
        )
    };
    if status == 0 {
        return Ok(());
    }
    let end = message
        .iter()
        .position(|&byte| byte == 0)
        .unwrap_or(message.len());
    if end == 0 {
        return Err(io::Error::other(format!("解包引擎返回错误（{status}）")));
    }
    Err(io::Error::other(
        String::from_utf8_lossy(&message[..end]).into_owned(),
    ))
}

fn load_without_dialogs(path: &[u16]) -> io::Result<Module> {
    let previous = unsafe { GetThreadErrorMode() };
    let mode = previous | SEM_FAILCRITICALERRORS | SEM_NOOPENFILEERRORBOX;
    if unsafe { SetThreadErrorMode(mode, std::ptr::null_mut()) } == 0 {
        return Err(io::Error::last_os_error());
    }
    let module = unsafe {
        LoadLibraryExW(
            path.as_ptr(),
            std::ptr::null_mut(),
            LOAD_LIBRARY_SEARCH_SYSTEM32,
        )
    };
    let result = if module.is_null() {
        Err(io::Error::last_os_error())
    } else {
        Ok(Module(module))
    };
    unsafe { SetThreadErrorMode(previous, std::ptr::null_mut()) };
    result
}

fn pin_unredirected(path: &Path, directory: bool) -> io::Result<File> {
    let file = OpenOptions::new()
        .read(true)
        .share_mode(if directory {
            FILE_SHARE_READ | FILE_SHARE_WRITE
        } else {
            FILE_SHARE_READ
        })
        .custom_flags(FILE_FLAG_OPEN_REPARSE_POINT | FILE_FLAG_BACKUP_SEMANTICS)
        .open(path)?;
    let metadata = file.metadata()?;
    if metadata.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT != 0
        || (directory && !metadata.is_dir())
        || (!directory && !metadata.is_file())
    {
        return Err(io::Error::other(
            "解包引擎路径包含重解析点或不符合安装目录结构",
        ));
    }
    Ok(file)
}

fn core_load_error(error: io::Error) -> io::Error {
    let reason = if error.kind() == io::ErrorKind::NotFound {
        "缺少解包引擎 lib/repkg_core.dll"
    } else {
        "无法加载解包引擎 lib/repkg_core.dll，文件可能损坏或安装目录不安全"
    };
    io::Error::other(format!("{reason}。请重新安装 RePKG-GUI。({error})"))
}

#[cfg(test)]
fn test_installation() -> &'static Path {
    static INSTALLATION: std::sync::OnceLock<tempfile::TempDir> = std::sync::OnceLock::new();
    INSTALLATION
        .get_or_init(|| {
            let temporary = tempfile::tempdir().unwrap();
            let library = temporary.path().join("lib");
            std::fs::create_dir(&library).unwrap();
            let executable = std::env::current_exe().unwrap();
            let built = executable.with_file_name(DLL_NAME);
            std::fs::copy(&built, library.join(DLL_NAME))
                .unwrap_or_else(|error| panic!("Test DLL {}: {error}", built.display()));
            temporary
        })
        .path()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn missing_and_invalid_libraries_produce_friendly_errors() {
        let temporary = tempfile::tempdir().unwrap();
        let library = temporary.path().join("lib");
        std::fs::create_dir(&library).unwrap();
        let request = ExtractRequest {
            input: temporary.path().join("scene.pkg"),
            output: temporary.path().join("output"),
            filter: super::super::FilterMode::All,
            no_tex_convert: false,
            keep_raw_tex: false,
            write_tex_json: false,
            overwrite: false,
        };
        let missing = extract_from(temporary.path(), &request)
            .unwrap_err()
            .to_string();
        assert!(missing.contains("缺少解包引擎 lib/repkg_core.dll"));
        assert!(missing.contains("请重新安装"));
        std::fs::write(library.join(DLL_NAME), b"not a DLL").unwrap();
        let corrupt = extract_from(temporary.path(), &request)
            .unwrap_err()
            .to_string();
        assert!(corrupt.contains("文件可能损坏"));
        assert!(!request.output.exists());
    }
}

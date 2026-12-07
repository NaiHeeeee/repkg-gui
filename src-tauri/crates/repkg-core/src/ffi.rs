use crate::{extract_file, extract_file_with_hooks, ExtractRequest};
use std::ffi::c_void;
use std::io::ErrorKind;
use std::sync::atomic::AtomicBool;
use std::{panic::catch_unwind, ptr, slice};

pub type ProgressCallback =
    unsafe extern "C" fn(current: usize, total: usize, entry: *const u8, entry_len: usize, user_data: *mut c_void);

unsafe fn write_error(message: &str, error: *mut u8, error_capacity: usize) {
    if !error.is_null() && error_capacity > 0 {
        let mut length = message.len().min(error_capacity - 1);
        while !message.is_char_boundary(length) {
            length -= 1;
        }
        ptr::copy_nonoverlapping(message.as_ptr(), error, length);
        error.add(length).write(0);
    }
}

/// Runs a UTF-8 JSON extraction request. Returns 0 on success, 1 on an
/// extraction error, or 2 if the request or engine failed. Error text is
/// NUL-terminated and may be truncated to fit the caller's buffer.
///
/// # Safety
/// The request must cover `request_len` readable bytes. The error buffer, if
/// nonempty, must cover `error_capacity` writable bytes and not overlap the request.
#[no_mangle]
pub unsafe extern "C" fn repkg_extract_v1(
    request: *const u8,
    request_len: usize,
    error: *mut u8,
    error_capacity: usize,
) -> u32 {
    let result = catch_unwind(|| {
        if request.is_null() || request_len > isize::MAX as usize {
            return Err((2, "无效的解包请求".to_owned()));
        }
        let request: ExtractRequest =
            serde_json::from_slice(unsafe { slice::from_raw_parts(request, request_len) })
                .map_err(|error| (2, format!("无效的解包请求: {error}")))?;
        extract_file(&request).map_err(|error| (1, error.to_string()))
    });
    let (status, message) = match result {
        Ok(Ok(())) => return 0,
        Ok(Err((status, ref message))) => (status, message.as_str()),
        Err(_) => (2, "解包引擎发生内部错误"),
    };
    unsafe { write_error(message, error, error_capacity) };
    status
}

/// Runs a UTF-8 JSON extraction request with optional cancellation flag and entry progress callback.
/// Returns 0 on success, 1 on extraction error, 2 on invalid request or internal error, or 3 if cancelled.
///
/// # Safety
/// `request` must cover `request_len` readable bytes. `cancel`, if non-null, must point to a valid
/// `AtomicBool` for the duration of this call. `on_progress`, if `Some`, must be safe to invoke on
/// the calling thread with `user_data`. `error`, if non-null and `error_capacity > 0`, must cover
/// `error_capacity` writable bytes and not overlap `request`.
#[no_mangle]
pub unsafe extern "C" fn repkg_extract_v2(
    request: *const u8,
    request_len: usize,
    cancel: *const AtomicBool,
    on_progress: Option<ProgressCallback>,
    user_data: *mut c_void,
    error: *mut u8,
    error_capacity: usize,
) -> u32 {
    let result = catch_unwind(|| {
        if request.is_null() || request_len > isize::MAX as usize {
            return Err((2, "无效的解包请求".to_owned()));
        }
        let request: ExtractRequest =
            serde_json::from_slice(unsafe { slice::from_raw_parts(request, request_len) })
                .map_err(|error| (2, format!("无效的解包请求: {error}")))?;
        let cancel_ref = if cancel.is_null() {
            None
        } else {
            Some(unsafe { &*cancel })
        };
        extract_file_with_hooks(&request, cancel_ref, &mut |progress| {
            if let Some(callback) = on_progress {
                let bytes = progress.entry_path.as_bytes();
                unsafe {
                    callback(
                        progress.current,
                        progress.total,
                        bytes.as_ptr(),
                        bytes.len(),
                        user_data,
                    );
                }
            }
        })
        .map(|_| ())
        .map_err(|error| {
            let code = if error.kind() == ErrorKind::Interrupted { 3 } else { 1 };
            (code, error.to_string())
        })
    });
    let (status, message) = match result {
        Ok(Ok(())) => return 0,
        Ok(Err((status, ref message))) => (status, message.as_str()),
        Err(_) => (2, "解包引擎发生内部错误"),
    };
    unsafe { write_error(message, error, error_capacity) };
    status
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::FilterMode;
    use std::path::PathBuf;
    use std::sync::atomic::Ordering;

    #[test]
    fn invalid_ffi_json_returns_bounded_terminated_error() {
        let request = b"{?";
        let mut error = [0xff; 5];
        let status = unsafe {
            repkg_extract_v1(
                request.as_ptr(),
                request.len(),
                error.as_mut_ptr(),
                error.len(),
            )
        };
        assert_eq!(status, 2);
        assert_eq!(&error[..3], "无".as_bytes());
        assert_eq!(error[3..], [0, 0xff]);
    }

    #[test]
    fn ffi_v2_respects_cancellation_flag_before_extracting() {
        let cancel = AtomicBool::new(true);
        let request = serde_json::to_vec(&ExtractRequest {
            input: PathBuf::from("nonexistent.pkg"),
            output: PathBuf::from("unused-output"),
            filter: FilterMode::All,
            no_tex_convert: false,
            keep_raw_tex: false,
            write_tex_json: false,
            overwrite: true,
        })
        .unwrap();
        let mut error = [0u8; 256];
        let status = unsafe {
            repkg_extract_v2(
                request.as_ptr(),
                request.len(),
                &cancel,
                None,
                ptr::null_mut(),
                error.as_mut_ptr(),
                error.len(),
            )
        };
        assert_eq!(status, 3);
        assert!(cancel.load(Ordering::Relaxed));
    }

    #[test]
    fn ffi_v2_reports_progress_for_package_entries() {
        use crate::package::{write_package, Package, PackageEntry};

        unsafe extern "C" fn record_progress(
            current: usize,
            total: usize,
            entry: *const u8,
            entry_len: usize,
            user_data: *mut c_void,
        ) {
            let log = unsafe { &mut *(user_data as *mut Vec<(usize, usize, String)>) };
            let name = if entry.is_null() || entry_len == 0 {
                String::new()
            } else {
                String::from_utf8_lossy(unsafe { slice::from_raw_parts(entry, entry_len) }).into_owned()
            };
            log.push((current, total, name));
        }

        let dir = std::env::temp_dir().join(format!("repkg-ffi-v2-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let pkg = dir.join("scene.pkg");
        let mut package = Package {
            magic: "PKGV0001".to_owned(),
            data_start: 0,
            entries: vec![
                PackageEntry::new("a/first.txt".into(), b"one".to_vec()),
                PackageEntry::new("b/second.txt".into(), b"two".to_vec()),
            ],
        };
        write_package(&mut std::fs::File::create(&pkg).unwrap(), &mut package).unwrap();
        let out = dir.join("out");
        let request = serde_json::to_vec(&ExtractRequest {
            input: pkg,
            output: out,
            filter: FilterMode::All,
            no_tex_convert: true,
            keep_raw_tex: true,
            write_tex_json: false,
            overwrite: true,
        })
        .unwrap();
        let cancel = AtomicBool::new(false);
        let mut log: Vec<(usize, usize, String)> = Vec::new();
        let mut error = [0u8; 256];
        let status = unsafe {
            repkg_extract_v2(
                request.as_ptr(),
                request.len(),
                &cancel,
                Some(record_progress),
                (&mut log as *mut Vec<(usize, usize, String)>).cast(),
                error.as_mut_ptr(),
                error.len(),
            )
        };
        let _ = std::fs::remove_dir_all(&dir);
        assert_eq!(status, 0);
        assert_eq!(
            log,
            vec![
                (1, 2, "a/first.txt".to_owned()),
                (2, 2, "b/second.txt".to_owned()),
            ]
        );
    }
}

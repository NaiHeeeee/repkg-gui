use crate::{extract_file, ExtractRequest};
use std::{panic::catch_unwind, ptr, slice};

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
    if !error.is_null() && error_capacity > 0 {
        let mut length = message.len().min(error_capacity - 1);
        while !message.is_char_boundary(length) {
            length -= 1;
        }
        unsafe {
            ptr::copy_nonoverlapping(message.as_ptr(), error, length);
            error.add(length).write(0);
        }
    }
    status
}

#[cfg(test)]
mod tests {
    use super::*;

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
}

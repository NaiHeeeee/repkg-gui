pub(crate) use repkg_core::package::MAX_PACKAGE_ENTRY_PATH_BYTES;
#[cfg(any(not(feature = "dynamic-core"), not(windows)))]
use std::sync::atomic::AtomicBool;

#[cfg(not(feature = "dynamic-core"))]
pub(crate) use repkg_core::{path_safety, ExtractProgress, ExtractRequest, FilterMode};

#[cfg(not(feature = "dynamic-core"))]
pub(crate) fn extract_file_with_hooks(
    request: &ExtractRequest,
    cancel: Option<&AtomicBool>,
    on_progress: &mut dyn FnMut(ExtractProgress<'_>),
) -> std::io::Result<()> {
    repkg_core::extract_file_with_hooks(request, cancel, on_progress).map(|_| ())
}

#[cfg(feature = "dynamic-core")]
#[path = "../crates/repkg-core/src/path_safety.rs"]
pub(crate) mod path_safety;
#[cfg(feature = "dynamic-core")]
#[path = "../crates/repkg-core/src/protocol.rs"]
mod protocol;
#[cfg(feature = "dynamic-core")]
pub(crate) use protocol::{ExtractRequest, FilterMode};

#[cfg(feature = "dynamic-core")]
#[derive(Debug, Clone)]
pub(crate) struct ExtractProgress<'a> {
    pub current: usize,
    pub total: usize,
    pub entry_path: &'a str,
}

#[cfg(all(feature = "dynamic-core", windows))]
#[path = "core_engine/windows.rs"]
mod windows;
#[cfg(all(feature = "dynamic-core", windows))]
pub(crate) use self::windows::extract_file_with_hooks;

#[cfg(all(feature = "dynamic-core", not(windows)))]
pub(crate) fn extract_file_with_hooks(
    _: &ExtractRequest,
    _: Option<&AtomicBool>,
    _: &mut dyn FnMut(ExtractProgress<'_>),
) -> std::io::Result<()> {
    Err(std::io::Error::other("动态解包引擎仅适用于 Windows"))
}

pub(crate) fn extract_file(request: &ExtractRequest) -> std::io::Result<()> {
    extract_file_with_hooks(request, None, &mut |_| {})
}

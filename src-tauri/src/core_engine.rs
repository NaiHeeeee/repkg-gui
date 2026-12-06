pub(crate) use repkg_core::package::MAX_PACKAGE_ENTRY_PATH_BYTES;

#[cfg(not(feature = "dynamic-core"))]
pub(crate) use repkg_core::{extract_file, path_safety, ExtractRequest, FilterMode};

#[cfg(feature = "dynamic-core")]
#[path = "../crates/repkg-core/src/path_safety.rs"]
pub(crate) mod path_safety;
#[cfg(feature = "dynamic-core")]
#[path = "../crates/repkg-core/src/protocol.rs"]
mod protocol;
#[cfg(feature = "dynamic-core")]
pub(crate) use protocol::{ExtractRequest, FilterMode};

#[cfg(all(feature = "dynamic-core", windows))]
#[path = "core_engine/windows.rs"]
mod windows;
#[cfg(all(feature = "dynamic-core", windows))]
pub(crate) use self::windows::extract_file;

#[cfg(all(feature = "dynamic-core", not(windows)))]
pub(crate) fn extract_file(_: &ExtractRequest) -> std::io::Result<()> {
    Err(std::io::Error::other("动态解包引擎仅适用于 Windows"))
}

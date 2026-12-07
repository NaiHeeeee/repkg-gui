use std::{collections::HashMap, ffi::c_void, ptr::null};
use windows_sys::Win32::Foundation::GlobalFree;

#[derive(Default)]
#[repr(C)]
struct UserProxy {
    auto_detect: i32,
    pac_url: *mut u16,
    servers: *mut u16,
    bypass: *mut u16,
}

#[repr(C)]
struct AutoProxyOptions {
    flags: u32,
    detection: u32,
    pac_url: *const u16,
    reserved: *const c_void,
    reserved_flags: u32,
    auto_logon: i32,
}

#[derive(Default)]
#[repr(C)]
struct ProxyInfo {
    access_type: u32,
    servers: *mut u16,
    bypass: *mut u16,
}

#[link(name = "winhttp")]
extern "system" {
    fn WinHttpGetIEProxyConfigForCurrentUser(config: *mut UserProxy) -> i32;
    fn WinHttpOpen(
        agent: *const u16,
        access: u32,
        proxy: *const u16,
        bypass: *const u16,
        flags: u32,
    ) -> *mut c_void;
    fn WinHttpSetTimeouts(
        session: *mut c_void,
        resolve: i32,
        connect: i32,
        send: i32,
        receive: i32,
    ) -> i32;
    fn WinHttpGetProxyForUrl(
        session: *mut c_void,
        url: *const u16,
        options: *mut AutoProxyOptions,
        info: *mut ProxyInfo,
    ) -> i32;
    fn WinHttpCloseHandle(handle: *mut c_void) -> i32;
}

// WinHTTP returns caller-owned, null-terminated strings allocated for GlobalFree.
unsafe fn take_string(value: *mut u16) -> String {
    if value.is_null() {
        return String::new();
    }
    let mut len = 0;
    while *value.add(len) != 0 {
        len += 1;
    }
    let result = String::from_utf16_lossy(std::slice::from_raw_parts(value, len));
    GlobalFree(value.cast());
    result
}

pub(super) fn github_proxies() -> HashMap<&'static str, String> {
    let mut config = UserProxy::default();
    // The C layouts match winhttp.h and all strings are copied before their allocations are freed.
    let (pac, servers, bypass) = unsafe {
        WinHttpGetIEProxyConfigForCurrentUser(&mut config);
        (
            take_string(config.pac_url),
            take_string(config.servers),
            take_string(config.bypass),
        )
    };
    let pac: Vec<u16> = pac.encode_utf16().chain([0]).collect();
    let flags = u32::from(config.auto_detect != 0) | (u32::from(pac.len() > 1) << 1);
    let session = if flags == 0 {
        std::ptr::null_mut()
    } else {
        // WINHTTP_ACCESS_TYPE_NO_PROXY. The session is used only for the OS PAC lookup.
        unsafe { WinHttpOpen(null(), 1, null(), null(), 0) }
    };
    if !session.is_null() {
        unsafe { WinHttpSetTimeouts(session, 3000, 3000, 3000, 3000) };
    }
    let mut proxies = HashMap::new();
    for &host in super::HOSTS {
        let proxy = if session.is_null() {
            proxy_for_host(host, &servers, &bypass)
        } else {
            let url: Vec<u16> = format!("https://{host}/")
                .encode_utf16()
                .chain([0])
                .collect();
            let mut options = AutoProxyOptions {
                flags,
                detection: 3, // DHCP and DNS
                pac_url: if pac.len() > 1 { pac.as_ptr() } else { null() },
                reserved: null(),
                reserved_flags: 0,
                auto_logon: 0,
            };
            let mut info = ProxyInfo::default();
            let result = unsafe {
                let success =
                    WinHttpGetProxyForUrl(session, url.as_ptr(), &mut options, &mut info) != 0;
                (success, take_string(info.servers), take_string(info.bypass))
            };
            if result.0 {
                proxy_for_host(host, &result.1, &result.2)
            } else {
                proxy_for_host(host, &servers, &bypass)
            }
        };
        if let Some(proxy) = proxy {
            proxies.insert(host, proxy);
        }
    }
    if !session.is_null() {
        unsafe { WinHttpCloseHandle(session) };
    }
    proxies
}

fn proxy_for_host(host: &str, servers: &str, bypass: &str) -> Option<String> {
    if bypass
        .split(|ch: char| ch == ';' || ch.is_whitespace())
        .any(|entry| {
            let entry = entry.to_ascii_lowercase();
            entry == "*"
                || entry == host
                || entry
                    .strip_prefix('*')
                    .is_some_and(|suffix| host.ends_with(suffix))
        })
    {
        return None;
    }
    let mut entries = servers
        .split(|ch: char| ch == ';' || ch.is_whitespace())
        .filter(|item| !item.is_empty());
    let first = entries.next()?;
    let server = if first.contains('=') {
        std::iter::once(first).chain(entries).find_map(|entry| {
            let (scheme, proxy) = entry.split_once('=')?;
            scheme.eq_ignore_ascii_case("https").then_some(proxy)
        })?
    } else {
        first
    };
    if server.contains("://") {
        Some(server.to_owned())
    } else {
        Some(format!("http://{server}"))
    }
}

#[cfg(test)]
mod tests {
    use super::proxy_for_host;

    #[test]
    fn uses_windows_https_proxy_and_bypass_rules() {
        let servers = "http=localhost:8080;https=localhost:9000";
        assert_eq!(
            proxy_for_host("github.com", servers, "<local>").as_deref(),
            Some("http://localhost:9000")
        );
        assert_eq!(
            proxy_for_host("api.github.com", servers, "*.github.com"),
            None
        );
        assert_eq!(proxy_for_host("github.com", servers, "github.com"), None);
        assert_eq!(
            proxy_for_host("github.com", "localhost:9000", "").as_deref(),
            Some("http://localhost:9000")
        );
    }
}

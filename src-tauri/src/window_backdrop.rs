use serde::{Deserialize, Serialize};

#[derive(Clone, Copy, Debug, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub(crate) enum Backdrop {
    None,
    Mica,
    Acrylic,
    MicaAlt,
}

#[derive(Debug, Serialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub(crate) enum Status {
    Unsupported,
    Solid,
    Active,
}

#[cfg(any(windows, test))]
impl Backdrop {
    fn frame_insets(self) -> [i32; 4] {
        match self {
            // Keep a bottom frame for the undecorated window's native shadow.
            Self::None => [0, 0, 0, 1],
            Self::Mica | Self::MicaAlt | Self::Acrylic => [-1; 4],
        }
    }

    fn dwm_type(self) -> i32 {
        match self {
            Self::None => 1,
            Self::Mica => 2,
            Self::Acrylic => 3,
            Self::MicaAlt => 4,
        }
    }

    fn apply(self, build: u32, mut set: impl FnMut(Self) -> bool) -> Status {
        if build < 22621 {
            return Status::Unsupported;
        }
        if set(self) {
            return if self == Self::None {
                Status::Solid
            } else {
                Status::Active
            };
        }
        if self != Self::None {
            set(Self::None);
        }
        Status::Unsupported
    }
}

#[tauri::command]
pub(crate) fn set_window_backdrop(
    window: tauri::WebviewWindow,
    backdrop: Backdrop,
    dark: bool,
    follow_system: Option<bool>,
) -> Status {
    #[cfg(windows)]
    {
        windows::apply(&window, backdrop, dark, follow_system.unwrap_or(false))
    }
    #[cfg(not(windows))]
    {
        let _ = (window, backdrop, dark, follow_system);
        Status::Unsupported
    }
}

#[tauri::command]
pub(crate) fn get_system_theme_dark() -> Option<bool> {
    #[cfg(windows)]
    {
        windows::system_dark()
    }
    #[cfg(not(windows))]
    {
        None
    }
}

#[cfg(windows)]
pub(crate) fn install_resize_paint_guard(window: &tauri::WebviewWindow) {
    windows::install_resize_paint_guard(window);
}

#[cfg(windows)]
mod windows {
    use super::{Backdrop, Status};
    use std::mem::size_of;
    use tauri::{window::Color, Theme, WebviewWindow};
    use windows_sys::{
        Wdk::System::SystemServices::RtlGetVersion,
        Win32::{
            Foundation::{HWND, LPARAM, LRESULT, WPARAM},
            Graphics::Dwm::{
                DwmExtendFrameIntoClientArea, DwmSetWindowAttribute, DWMWA_BORDER_COLOR,
                DWMWA_COLOR_NONE, DWMWA_SYSTEMBACKDROP_TYPE, DWMWA_USE_IMMERSIVE_DARK_MODE,
            },
            System::{
                Registry::{RegGetValueW, HKEY_CURRENT_USER, RRF_RT_REG_DWORD},
                SystemInformation::OSVERSIONINFOW,
            },
            UI::{
                Controls::MARGINS,
                Shell::{DefSubclassProc, RemoveWindowSubclass, SetWindowSubclass},
                WindowsAndMessaging::{
                    IsIconic, IsZoomed, SetWindowPos, NCCALCSIZE_PARAMS, SWP_FRAMECHANGED,
                    SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE, SWP_NOZORDER, WM_ENTERSIZEMOVE,
                    WM_ERASEBKGND, WM_EXITSIZEMOVE, WM_MOVING, WM_NCCALCSIZE, WM_NCDESTROY,
                    WM_SIZING,
                },
            },
        },
    };

    // WebView2 paints the client area during a native resize. An intervening
    // background erase can expose a solid frame before the webview repaints.
    // On Windows 11, tao also leaves a 1-2px top non-client inset for undecorated
    // shadow windows, which renders as a solid white line above the webview once
    // the DWM border color is hidden.
    unsafe extern "system" fn resize_paint_proc(
        hwnd: HWND,
        message: u32,
        wparam: WPARAM,
        lparam: LPARAM,
        id: usize,
        resizing: usize,
    ) -> LRESULT {
        match message {
            WM_NCCALCSIZE if wparam != 0 && lparam != 0 => {
                let params = lparam as *mut NCCALCSIZE_PARAMS;
                let original_top = (*params).rgrc[0].top;
                let result = DefSubclassProc(hwnd, message, wparam, lparam);
                if IsZoomed(hwnd) == 0
                    && IsIconic(hwnd) == 0
                    && (*params).rgrc[0].top > original_top
                {
                    (*params).rgrc[0].top = original_top;
                }
                return result;
            }
            WM_ENTERSIZEMOVE | WM_SIZING if resizing == 0 => {
                SetWindowSubclass(hwnd, Some(resize_paint_proc), id, 1);
            }
            WM_EXITSIZEMOVE | WM_MOVING if resizing != 0 => {
                SetWindowSubclass(hwnd, Some(resize_paint_proc), id, 0);
            }
            WM_ERASEBKGND if resizing != 0 => return 1,
            WM_NCDESTROY => {
                RemoveWindowSubclass(hwnd, Some(resize_paint_proc), id);
            }
            _ => {}
        }
        DefSubclassProc(hwnd, message, wparam, lparam)
    }

    pub(super) fn install_resize_paint_guard(window: &WebviewWindow) {
        if let Ok(hwnd) = window.hwnd() {
            attribute(hwnd.0, DWMWA_BORDER_COLOR, DWMWA_COLOR_NONE as i32);
            // Setup runs on the owning UI thread after creating the window.
            unsafe {
                SetWindowSubclass(hwnd.0, Some(resize_paint_proc), 0x52504B47, 0);
                // Recompute the non-client frame immediately so the initial top inset is cleared.
                SetWindowPos(
                    hwnd.0,
                    std::ptr::null_mut(),
                    0,
                    0,
                    0,
                    0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED,
                );
            }
        }
    }

    #[cfg(test)]
    #[test]
    fn edge_resize_suppresses_background_erase_until_exit() {
        use std::ptr::{null, null_mut};
        use windows_sys::Win32::UI::WindowsAndMessaging::{
            CreateWindowExW, DestroyWindow, SendMessageW, HWND_MESSAGE,
        };

        unsafe extern "system" fn paint_probe(
            hwnd: HWND, message: u32, wparam: WPARAM, lparam: LPARAM, _: usize, _: usize,
        ) -> LRESULT {
            if message == WM_ERASEBKGND { return 7; }
            DefSubclassProc(hwnd, message, wparam, lparam)
        }

        let class: Vec<u16> = "STATIC".encode_utf16().chain(Some(0)).collect();
        unsafe {
            let hwnd = CreateWindowExW(0, class.as_ptr(), null(), 0, 0, 0, 0, 0,
                HWND_MESSAGE, null_mut(), null_mut(), null());
            assert!(!hwnd.is_null());
            assert_ne!(SetWindowSubclass(hwnd, Some(paint_probe), 2, 0), 0);
            assert_ne!(SetWindowSubclass(hwnd, Some(resize_paint_proc), 1, 0), 0);
            assert_eq!(SendMessageW(hwnd, WM_ERASEBKGND, 0, 0), 7);
            SendMessageW(hwnd, WM_ENTERSIZEMOVE, 0, 0);
            assert_eq!(SendMessageW(hwnd, WM_ERASEBKGND, 0, 0), 1);
            SendMessageW(hwnd, WM_EXITSIZEMOVE, 0, 0);
            assert_eq!(SendMessageW(hwnd, WM_ERASEBKGND, 0, 0), 7);
            assert_ne!(DestroyWindow(hwnd), 0);
        }
    }

    #[cfg(test)]
    #[test]
    fn nccalcsize_clears_top_inset_while_keeping_side_and_bottom_insets() {
        use std::ptr::{null, null_mut};
        use windows_sys::Win32::{
            Foundation::RECT,
            UI::WindowsAndMessaging::{
                CreateWindowExW, DestroyWindow, SendMessageW, HWND_MESSAGE,
            },
        };

        unsafe extern "system" fn tao_inset_probe(
            hwnd: HWND, message: u32, wparam: WPARAM, lparam: LPARAM, _: usize, _: usize,
        ) -> LRESULT {
            if message == WM_NCCALCSIZE && wparam != 0 && lparam != 0 {
                let params = lparam as *mut NCCALCSIZE_PARAMS;
                (*params).rgrc[0].left += 8;
                (*params).rgrc[0].top += 2;
                (*params).rgrc[0].right -= 8;
                (*params).rgrc[0].bottom -= 8;
                return 0;
            }
            DefSubclassProc(hwnd, message, wparam, lparam)
        }

        let class: Vec<u16> = "STATIC".encode_utf16().chain(Some(0)).collect();
        unsafe {
            let hwnd = CreateWindowExW(0, class.as_ptr(), null(), 0, 0, 0, 0, 0,
                HWND_MESSAGE, null_mut(), null_mut(), null());
            assert!(!hwnd.is_null());
            assert_ne!(SetWindowSubclass(hwnd, Some(tao_inset_probe), 2, 0), 0);
            assert_ne!(SetWindowSubclass(hwnd, Some(resize_paint_proc), 1, 0), 0);

            let mut params: NCCALCSIZE_PARAMS = std::mem::zeroed();
            params.rgrc[0] = RECT { left: 100, top: 200, right: 1300, bottom: 1032 };
            let res = SendMessageW(
                hwnd,
                WM_NCCALCSIZE,
                1,
                (&mut params as *mut NCCALCSIZE_PARAMS) as isize,
            );
            assert_eq!(res, 0);
            assert_eq!(params.rgrc[0].left, 108);
            assert_eq!(params.rgrc[0].top, 200);
            assert_eq!(params.rgrc[0].right, 1292);
            assert_eq!(params.rgrc[0].bottom, 1024);
            assert_ne!(DestroyWindow(hwnd), 0);
        }
    }

    pub(super) fn system_dark() -> Option<bool> {
        let key: Vec<u16> = r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"
            .encode_utf16()
            .chain(Some(0))
            .collect();
        let name: Vec<u16> = "AppsUseLightTheme".encode_utf16().chain(Some(0)).collect();
        let mut value = 0u32;
        let mut size = size_of::<u32>() as u32;
        let status = unsafe {
            RegGetValueW(
                HKEY_CURRENT_USER,
                key.as_ptr(),
                name.as_ptr(),
                RRF_RT_REG_DWORD,
                std::ptr::null_mut(),
                (&mut value as *mut u32).cast(),
                &mut size,
            )
        };
        (status == 0 && size == size_of::<u32>() as u32).then_some(value == 0)
    }

    fn build_number() -> u32 {
        // RtlGetVersion uses the actual OS version regardless of the app manifest.
        let mut info: OSVERSIONINFOW = unsafe { std::mem::zeroed() };
        info.dwOSVersionInfoSize = size_of::<OSVERSIONINFOW>() as u32;
        if unsafe { RtlGetVersion(&mut info) } == 0 {
            info.dwBuildNumber
        } else {
            0
        }
    }

    fn attribute(hwnd: HWND, key: i32, value: i32) -> bool {
        // Both DWMWA_USE_IMMERSIVE_DARK_MODE and SYSTEMBACKDROP_TYPE take 32-bit values.
        unsafe {
            DwmSetWindowAttribute(
                hwnd,
                key as u32,
                (&value as *const i32).cast(),
                size_of::<i32>() as u32,
            ) >= 0
        }
    }

    fn frame(hwnd: HWND, mode: Backdrop) -> bool {
        let [left, right, top, bottom] = mode.frame_insets();
        let margins = MARGINS {
            cxLeftWidth: left,
            cxRightWidth: right,
            cyTopHeight: top,
            cyBottomHeight: bottom,
        };
        unsafe { DwmExtendFrameIntoClientArea(hwnd, &margins) >= 0 }
    }

    pub(super) fn apply(
        window: &WebviewWindow,
        backdrop: Backdrop,
        dark: bool,
        follow_system: bool,
    ) -> Status {
        // Clear the native theme override when following Windows, even when DWM is unavailable.
        let preferred = if follow_system {
            None
        } else {
            Some(if dark { Theme::Dark } else { Theme::Light })
        };
        let _ = window.set_theme(preferred);
        let solid = if dark {
            Color(25, 24, 23, 255)
        } else {
            Color(245, 243, 236, 255)
        };
        let status = backdrop.apply(build_number(), |mode| {
            let Ok(handle) = window.hwnd() else {
                return false;
            };
            let hwnd = handle.0;
            let themed = attribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, dark.into());
            // Cover the client area before removing DWM, expose it only after successful setup.
            if mode == Backdrop::None {
                let opaque = window.set_background_color(Some(solid)).is_ok();
                let disabled = attribute(hwnd, DWMWA_SYSTEMBACKDROP_TYPE, mode.dwm_type());
                return frame(hwnd, mode) && disabled && opaque;
            }
            themed
                && frame(hwnd, mode)
                && attribute(hwnd, DWMWA_SYSTEMBACKDROP_TYPE, mode.dwm_type())
                && window.set_background_color(Some(Color(0, 0, 0, 0))).is_ok()
        });
        if status == Status::Unsupported {
            let _ = window.set_background_color(Some(solid));
        }
        if let Ok(hwnd) = window.hwnd() {
            attribute(hwnd.0, DWMWA_BORDER_COLOR, DWMWA_COLOR_NONE as i32);
        }
        status
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn backdrop_wire_names_and_dwm_types() {
        for (name, value) in [("none", 1), ("mica", 2), ("acrylic", 3), ("mica_alt", 4)] {
            let mode: Backdrop = serde_json::from_value(serde_json::json!(name)).unwrap();
            assert_eq!(mode.dwm_type(), value);
        }
        assert!(serde_json::from_str::<Backdrop>(r#""invalid""#).is_err());
    }

    #[test]
    fn solid_retains_shadow_and_only_materials_extend_the_full_frame() {
        assert_eq!(Backdrop::None.frame_insets(), [0, 0, 0, 1]);
        for mode in [Backdrop::Mica, Backdrop::MicaAlt, Backdrop::Acrylic] {
            assert_eq!(mode.frame_insets(), [-1; 4]);
        }
    }

    #[test]
    fn backdrop_requires_windows_11_22h2() {
        for build in [0, 19045, 22000, 22620] {
            assert_eq!(
                Backdrop::Mica.apply(build, |_| panic!("unsupported DWM call")),
                Status::Unsupported
            );
        }
        assert_eq!(Backdrop::Mica.apply(22621, |_| true), Status::Active);
        assert_eq!(Backdrop::None.apply(26100, |_| true), Status::Solid);
    }

    #[test]
    fn backdrop_failure_restores_solid_once() {
        let mut attempts = Vec::new();
        let status = Backdrop::Acrylic.apply(22621, |mode| {
            attempts.push(mode);
            false
        });
        assert_eq!(status, Status::Unsupported);
        assert_eq!(attempts, [Backdrop::Acrylic, Backdrop::None]);
    }
}

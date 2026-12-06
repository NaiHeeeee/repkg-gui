<h1><img src="./assets/readme/hero-motion.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine scene wallpaper library and cross-platform asset extractor"></h1>

Browse Wallpaper Engine scene wallpapers and batch-extract `.pkg`, `.mpkg`, and `.tex` assets on Windows and Android. Powered by one shared pure-Rust core with zero external `RePKG.exe` dependency; on Windows, you can also import scenes directly into the Wallpaper Engine editor.

**[Download Installer / Portable / APK](https://github.com/NaiHeeeee/repkg-gui/releases)** · [Quick start](#quick-start) · [Platforms](#platforms) · [Architecture](#architecture) · [Settings & data](#settings--data) · [Changelog](./CHANGELOG_en.md) · [简体中文](./README.md)

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-en.webp">
    <img src="./assets/readme/library-light-en.webp" width="600" alt="RePKG-GUI Windows desktop library showing Steam Workshop thumbnails, search input, content-rating filter, and sort controls">
  </picture>&nbsp;&nbsp;<picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/android-dark-en.webp">
    <img src="./assets/readme/android-light-en.webp" width="195" alt="RePKG-GUI Android wallpaper library showing the 1:1 scene cover grid, search bar, and floating Liquid Glass dock">
  </picture>
</p>

## Quick start

### Windows (`x64`)

1. Download the standalone installer (`repkg-gui_*_x64-installer.exe`, supporting per-user or all-users install with built-in uninstaller) or the portable ZIP (`repkg-gui_*_x64.zip`) from [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases) and launch the app.
2. Pick a downloaded scene under **Local wallpapers**. If the list is empty, open **Settings → Steam Workshop** and click **Auto-scan**, or add one or more Steam library folders / `steamapps/workshop/content/431960` paths manually.
3. Click a card to open details (or right-click for quick actions), then choose **Start extraction** to export assets or **Import to Wallpaper Editor** to create an editable project.

### Android (`Android 12+` / `arm64-v8a`)

1. Download and install the signed APK (`repkg-gui_*_android-arm64-v8a.apk`) from [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases).
2. Add folders containing `.pkg` / `.mpkg` files in Settings, or tap `+` in the library to import in bulk. On rooted devices (Magisk / KernelSU / APatch), enable **Root mode** in Settings to read Wallpaper Engine's private directory `/data/user/0/io.wallpaperengine.weclient/files/downloads` directly via an isolated Root service without copying files.
3. Tap a scene card to inspect details and extract assets, then share the extracted results as a single ZIP archive in one tap.

> **Manual extraction (both platforms)**: Switch to **Manual extraction**, select or drop local `.pkg`, `.mpkg`, or `.tex` files or folders (with recursive batch scanning), confirm the output directory, and click **Start extraction**.

## Platforms

| Capability | Windows Desktop | Android App |
| --- | --- | --- |
| **Wallpaper sources** | Multi-library Steam Workshop auto-scan, local file & folder drag-and-drop | Custom scan folders, managed import library, optional zero-copy Root access |
| **Browse & filter** | Search by title / ID, content-rating filter, sort by name / date, pagination, one-click ID copy | 1:1 cover grid, search by title / tags / filename, sort by date / name / size, cross-folder SHA-256 deduplication |
| **Platform workflows** | One-click import to Wallpaper Engine editor, context menu, auto-open output folder | Foreground-service extraction with progress notification, one-tap ZIP share, external share Intent support |
| **Appearance & themes** | Warm light / dark themes, custom image or video backgrounds, opacity & frosted glass | Warm Terracotta default + 6 curated presets & Hue / Saturation / HEX picker, Liquid Glass dock & notification pill |
| **Distribution** | Standalone installer (`.exe`) and single-file portable archive (`.zip`) | Signed APK (`API 31+` / `arm64-v8a`) |

### Shared extraction & localization options

- **Four-mode file filtering**: Switch between **All**, **Media only**, **Include only**, and **Exclude**; custom extension rules match `.tex` entries against their final converted output format.
- **Texture & project preservation**: Independently toggle **Skip TEX conversion**, **Keep original `.tex` files**, **Generate `.tex-json` metadata**, and **Copy project files** (`project.json` and preview image).
- **Output layout & localization**: Organize per wallpaper (optionally named after the wallpaper title), flatten subfolders, or overwrite existing files; both platforms support Light / Dark / System themes, 4 UI languages (English, 简体中文, 繁體中文, 日本語), and built-in update checks.

## Architecture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/architecture-dark.svg">
  <img src="./assets/readme/architecture-light.svg" width="100%" alt="RePKG-GUI architecture diagram: .pkg, .mpkg, .tex, and json inputs decoded by the shared pure-Rust repkg-core engine for both Windows (Tauri + Vue 3) and Android (Jetpack Compose + JNI)">
</picture>

Both Windows and Android link the same native Rust engine (`repkg-core`) directly—as a workspace crate on desktop and via JNI on Android—handling `.pkg` / `.mpkg` unpacking, LZ4 decompression, and DXT1 / DXT1a / DXT3 / DXT5 / ETC2 / RGB888 texture conversion to PNG, GIF, or MP4 with no external `RePKG.exe` or runtime dependencies.

## Settings & data

| Platform | Item | Location / Notes |
| --- | --- | --- |
| Windows | Settings file | `%APPDATA%\repkg-gui\settings.json` (auto-migrates a legacy `settings.json` next to the `.exe` on first launch) |
| Windows | Custom background cache | `%APPDATA%\repkg-gui\backgrounds\` |
| Windows | Import & reset | **Import legacy settings** and **Restore default settings** at the top of **Settings** |
| Android | Default output folder | `Download/RePKG-GUI` (configurable in Settings) |
| Android | Managed import library | `Download/RePKG-GUI/Library` (usage stats, duplicate check, safe migration, one-tap cleanup) |

<details>
<summary>Build from source (Windows &amp; Android)</summary>

### Windows (Desktop)

Install Rust stable, Node.js 22.12+, pnpm, and the [Tauri Windows prerequisites](https://v2.tauri.app/start/prerequisites/#windows):

```sh
git clone https://github.com/NaiHeeeee/repkg-gui.git
cd repkg-gui
pnpm install
pnpm tauri dev --config src-tauri/tauri-dev.conf.json
```

The frontend uses Vue 3, TypeScript, Tailwind CSS, and Vite. Common commands:

- `pnpm dev` — preview the UI in a browser
- `pnpm run build:frontend` — run typechecking and build `dist`
- `pnpm run tauri:build` — build the desktop application
- `pnpm run build:installer` — build the standalone installer

### Android (`arm64-v8a`)

Install JDK 21, Android SDK 36, NDK `27.2.12479018`, the Rust `aarch64-linux-android` target, and `cargo-ndk`, then run in PowerShell:

```powershell
.\android\build-android.ps1 -SdkRoot "<Android SDK path>" -Jdk21Home "<JDK 21 path>" -Variant debug
```

To build a signed release APK, configure `android/keystore.properties` (or `REPKG_ANDROID_KEYSTORE_*` environment variables) and pass `-Variant release`.

</details>

## License & credits

Released under the [MIT license](./LICENSE).

| Project | Role | License |
| --- | --- | --- |
| [notscuffed/repkg](https://github.com/notscuffed/repkg) | Upstream source reference for the built-in pure-Rust `repkg-core` engine | MIT |
| [Tauri](https://tauri.app/) | Windows desktop application and standalone installer framework | MIT / Apache-2.0 |
| [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) | Android Liquid Glass components and interaction physics | Apache-2.0 |
| [topjohnwu/libsu](https://github.com/topjohnwu/libsu) | Isolated Root service access on Android | Apache-2.0 |

Full third-party notices: [Core engine notices](./src-tauri/crates/repkg-core/THIRD-PARTY-NOTICES.txt) · [Android notices](./android/THIRD_PARTY_NOTICES.md).

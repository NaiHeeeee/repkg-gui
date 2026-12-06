<h1><img src="./assets/readme/hero-motion.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine scene wallpaper extraction"></h1>

Browse Wallpaper Engine scene wallpapers and batch-extract `.pkg`, `.mpkg`, and `.tex` assets on Windows and Android; on Windows, you can also import scenes directly into the Wallpaper Engine editor.

**[Download Installer / APK](https://github.com/NaiHeeeee/repkg-gui/releases)** · [Quick start](#quick-start) · [Android App](#android-app) · [Features](#features) · [Changelog](./CHANGELOG_en.md) · [简体中文](./README.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-en.webp">
  <img src="./assets/readme/library-light-en.webp" width="100%" alt="The RePKG-GUI local wallpaper library with Workshop thumbnails and controls for search, content rating, and sorting">
</picture>

## Quick start

1. Download the Windows x64 installer (`.exe`) from [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases) and launch the app.
2. Pick a downloaded scene under **Local wallpapers**. If the list is empty, open **Settings → Steam Workshop** and enter your Steam library folder or the full path to `steamapps/workshop/content/431960`.
3. Click a card to open its details (or right-click for quick actions), then choose **Start extraction** to export assets or **Import to Wallpaper Editor** to continue editing.

If you already have `.pkg`, `.mpkg`, or `.tex` files on disk, switch to **Manual extraction**, drop files or folders to batch-scan, or click to select multiple files, confirm the output folder, and click **Start extraction**. Click **Open output folder** once finished to inspect the extracted files.

## Android App

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/android-dark-en.webp">
    <img src="./assets/readme/android-light-en.webp" width="320" alt="RePKG-GUI Android wallpaper library showing the 1:1 scene cover grid, search bar, and floating Liquid Glass navigation dock">
  </picture>
</p>

- **Requirements & installation**: Supports Android 12+ (`API 31`, `arm64-v8a`). Download the signed APK (`repkg-gui_*_android-arm64-v8a.apk`) from [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases).
- **Library & optional Root access**: Scan custom folders with pull-to-refresh and cross-directory SHA-256 content deduplication. On rooted devices (Magisk / KernelSU / APatch), enable Root mode in Settings to read Wallpaper Engine's private directory `/data/user/0/io.wallpaperengine.weclient/files/downloads` directly via an isolated Root service without manually copying `.mpkg` files.
- **Manual extraction & sharing**: Import local `.pkg`, `.mpkg`, or `.tex` files in bulk (zero-copy path resolution for standard storage locations) with foreground-service progress, one-tap ZIP archive sharing, and managed import storage controls (usage stats, duplicate detection, migration, and one-tap cleanup).
- **Custom appearance**: Ships with Warm Terracotta plus 6 curated presets and a custom Hue / Saturation / HEX accent picker, floating Liquid Glass dock and top notification pill, light / dark / system themes, and 4 UI languages.

## Features

- **Shared Rust extraction engine**: Both Windows and Android run the native `repkg-core` Rust engine to unpack `.pkg` / `.mpkg` archives and convert `.tex` textures into standard image or video files with zero external binaries.
- **Browse & filter your library**: On Windows, automatically scans your Steam Workshop directory with search by title or Workshop ID, content-rating filters, sorting by name or date, pagination, and one-click Workshop ID copy; on Android, offers a 1:1 cover grid, Hero detail view, and multi-facet filtering.
- **Fine-grained extraction options**: Toggle **Extract images and videos only**, **Keep `.tex` files**, **Remove subfolders from output**, **Create a folder for each wallpaper**, **Overwrite files with the same name**, and automatic folder reveal after extraction or import.
- **Adaptive appearance & localization**: Includes warm light, dark, and system-following themes; detects your system language automatically with support for English, 简体中文, 繁體中文, and 日本語; Windows also adds custom image/video backgrounds, opacity slider, and frosted glass effects, with built-in update checks on both platforms.

## Settings & data location

- **Windows settings file**: `%APPDATA%\repkg-gui\settings.json` (`C:\Users\<Username>\AppData\Roaming\repkg-gui\settings.json`)
- **Windows custom backgrounds**: `%APPDATA%\repkg-gui\backgrounds\`
- **Windows migration & reset**: A legacy `settings.json` next to `repkg-gui.exe` is migrated automatically on first launch; you can also use **Import legacy settings** or **Restore default settings** at the top of the **Settings** page.
- **Android default directories**: Extraction output defaults to `Download/RePKG-GUI` and managed imported wallpapers default to `Download/RePKG-GUI/Library` (both configurable in Settings).

<details>
<summary>Run from source</summary>

### Windows (Desktop)

On Windows, install Rust stable, Node.js 22.12+, pnpm, and the [Tauri Windows prerequisites](https://v2.tauri.app/start/prerequisites/#windows).

```sh
git clone https://github.com/NaiHeeeee/repkg-gui.git
cd repkg-gui
pnpm install
pnpm tauri dev --config src-tauri/tauri-dev.conf.json
```

The frontend is built with Vue 3, TypeScript, Tailwind CSS, and Vite. Run `pnpm dev` for a browser preview, or `pnpm run build:frontend` to run typechecking and generate `dist`.

Use `pnpm run tauri:build` to build the app, or `pnpm run build:installer` to build the standalone installer.

### Android (`arm64-v8a`)

Install JDK 21, Android SDK 36, NDK `27.2.12479018`, the Rust `aarch64-linux-android` target, and `cargo-ndk`, then run in PowerShell:

```powershell
.\android\build-android.ps1 -SdkRoot "<Android SDK path>" -Jdk21Home "<JDK 21 path>" -Variant debug
```

To build a signed release APK, configure `android/keystore.properties` (or `REPKG_ANDROID_KEYSTORE_*` environment variables) and pass `-Variant release`.

</details>

## License and credits

Released under the [MIT license](./LICENSE). The built-in Rust extraction engine is based on the MIT-licensed [notscuffed/repkg](https://github.com/notscuffed/repkg) source code; the desktop app is built with [Tauri](https://tauri.app/); and the Android client incorporates or adapts [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) (Apache-2.0) and [topjohnwu/libsu](https://github.com/topjohnwu/libsu) (Apache-2.0) — see [android/THIRD_PARTY_NOTICES.md](./android/THIRD_PARTY_NOTICES.md) for full third-party notices.

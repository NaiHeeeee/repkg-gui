<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/hero-motion-dark.gif">
    <img src="./assets/readme/hero-motion-light.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine scene wallpaper library and cross-platform asset extractor">
  </picture>
</h1>

<p align="center">
  <a href="https://github.com/NaiHeeeee/repkg-gui/releases/latest"><img src="https://img.shields.io/github/v/release/NaiHeeeee/repkg-gui?style=flat-square&label=Release&color=C95B37" alt="Latest Release"></a>
  <a href="https://github.com/NaiHeeeee/repkg-gui/releases"><img src="https://img.shields.io/github/downloads/NaiHeeeee/repkg-gui/total?style=flat-square&label=Downloads&color=4E6E5D" alt="Total Downloads"></a>
  <a href="https://github.com/NaiHeeeee/repkg-gui/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/NaiHeeeee/repkg-gui/ci.yml?branch=main&style=flat-square&label=CI" alt="CI Status"></a>
  <img src="https://img.shields.io/badge/Platform-Windows%20x64%20%7C%20Android%2012%2B-47423B?style=flat-square" alt="Supported Platforms: Windows x64 and Android 12+">
  <a href="./LICENSE"><img src="https://img.shields.io/github/license/NaiHeeeee/repkg-gui?style=flat-square&label=License&color=6F6A61" alt="MIT License"></a>
</p>

<p align="center"><a href="./README.md">简体中文</a> · <strong>English</strong></p>

<p align="center">Browse Wallpaper Engine wallpapers and batch-extract <code>.pkg</code>, <code>.mpkg</code>, and <code>.tex</code> assets on Windows and Android. Powered by one shared pure-Rust core with zero external <code>RePKG.exe</code> dependency; Windows also supports media and project packing, wallpaper backgrounds, and direct scene import into the Wallpaper Engine editor.</p>

<p align="center"><strong><a href="https://github.com/NaiHeeeee/repkg-gui/releases/latest">Download Installer / Portable / APK</a></strong> · <a href="./CHANGELOG_en.md">Changelog</a></p>

<p align="center"><a href="#highlights">Highlights</a> · <a href="#quick-start">Quick start</a> · <a href="#platforms">Platforms</a> · <a href="#updates--security">Updates &amp; security</a> · <a href="#architecture">Architecture</a> · <a href="#faq">FAQ</a></p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-en.webp">
    <img src="./assets/readme/library-light-en.webp" width="600" alt="RePKG-GUI Windows desktop library showing Steam Workshop thumbnails, search input, content-rating filter, and sort controls">
  </picture>&nbsp;&nbsp;<picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/android-dark-en.webp">
    <img src="./assets/readme/android-light-en.webp" width="195" alt="RePKG-GUI Android wallpaper library showing the 1:1 scene cover grid, extracted badges, search bar, and floating Liquid Glass dock">
  </picture>
</p>

## Highlights

- **Built-in pure-Rust engine, zero external tools**: Statically links `repkg-core` for `.pkg` / `.mpkg` unpacking, LZ4 decompression, and `.tex` conversion to PNG, GIF, or MP4—no external `RePKG.exe` or extra runtime required.
- **Live progress and safe cancellation**. Windows shows a floating progress card and taskbar progress, and rolls back staged output on cancellation. One foreground service handles imports from all Android entry points. Extraction and import both offer a cancellable floating progress pill and **native Live Updates on Android 16** while the app is open or in the background.
- **Built for real wallpaper libraries**: Multi-library Steam Workshop and local `myprojects` scanning, Android cross-folder SHA-256 deduplication, extracted-status badges and output folder access on both platforms, and one-click desktop import into the Wallpaper Engine editor.
- **Windows packing workbench**: Batch-wrap images, GIFs and MP4s as TEX, pack project directories as PKG / MPKG, or replace assets in an existing package and save a new copy.
- **Crafted UI & verified delivery**: Warm Paper light / Warm Charcoal dark themes with custom image, video, `.tex`, web, and dynamic scene backgrounds (with layered frosted glass and fullscreen wallpaper mode) on desktop; Liquid Glass navigation, Material 3 HCT colors, eight curated presets, and **AMOLED pure-black dark mode** on Android; plus **SHA-256 verified** in-app updates on both platforms.

## Quick start

### Windows (`x64`)

1. Download either package from [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases/latest):
   - **Standalone Installer (recommended)**: `repkg-gui_*_x64-installer.exe` — custom Tauri installer with per-user / all-users install, seamless upgrades, and a built-in uninstaller.
   - **Portable ZIP**: `repkg-gui_*_x64.zip` — extract and run `repkg-gui.exe` directly with no registry writes.
2. Open **Local wallpapers** to browse downloaded Steam Workshop wallpapers and Wallpaper Engine's local `projects/myprojects` projects. The default filter shows scenes; you can switch to video, web, or all wallpaper types. Asset-type packages are hidden automatically. Settings lists the discovered `myprojects` paths. If the grid is empty, go to **Settings → Steam Workshop** and click **Auto-scan**, or manually add Steam library folders / `steamapps/workshop/content/431960`.
3. Click any card for details (or right-click for quick actions) to see its author, category, tags, and size. Scene packages can be extracted, browsed for assets, or imported into the Wallpaper Engine editor. Enable multi-select to extract several packages and follow their progress on the floating card and Windows taskbar.

> **First-launch note**: Because this is an independent open-source release without a commercial code-signing certificate, Windows SmartScreen may show a warning on first run. After verifying the download came from this repository's official Releases, select **More info → Run anyway**.

### Android (`Android 12+` / `arm64-v8a`)

1. Download and install the officially signed APK (`repkg-gui_*_android-arm64-v8a.apk`) from [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases/latest) (enable "Install unknown apps" for your browser or file manager if prompted).
2. Add wallpaper sources in any combination (duplicates across folders are automatically merged by SHA-256 fingerprint):
   - **Folder scan (no Root)**: Open **Settings → Wallpaper folders**, pick directories containing `.pkg` / `.mpkg` / `.tex` files, and grant access when prompted.
   - **Managed import library (no Root)**: Tap `+` to pick files, import one wallpaper from its details, or long-press to select and import several from the library. Choose a managed folder or use the default `Download/RePKG-GUI/Library`. Imports are deduplicated, and packages imported from the library can retain titles, tags, and other metadata in a sidecar file.
   - **Root zero-copy read (optional)**: On rooted devices (Magisk / KernelSU / APatch), enable **Root mode** in Settings to stream `/data/user/0/io.wallpaperengine.weclient/files/downloads` directly via a UID-verified isolated `RootService` without copying files. Access is read-only by default.
3. Tap a scene card to inspect details and extract assets. Allow notifications to see extraction progress in the background, after which you can jump straight to the output folder or share the results as a ZIP archive in one tap.

> **Manual extraction (both platforms)**: Switch to **Manual extraction**, select or drop local `.pkg`, `.mpkg`, or `.tex` files or folders (with recursive batch scanning), confirm the output directory, and click **Start extraction**.

## Platforms

| Capability | Windows Desktop | Android App |
| --- | --- | --- |
| **Wallpaper sources** | Multi-library Steam Workshop and `projects/myprojects` scanning, automatic Asset-type filtering, local file & folder drag-and-drop | SAF custom scan folders, managed import library, optional zero-copy Root read |
| **Browse & filter** | Search by title / ID, rating and scene / video / web type filters, sort by name / date / size, size and detail metadata, extraction status and output access | 1:1 cover grid, extracted badges & folder jump, search by title / tags / filename, sort by date / name / size, cross-folder SHA-256 deduplication, direct `.tex` scanning with resolution and format details (excludes `.tex` files in the extraction output folder) |
| **Extraction** | Batch extraction with multi-select, in-package asset previews and selective export, manual queue thumbnails including large video TEX files, floating and taskbar progress, cancellation with rollback | Batch extraction with multi-select, in-package asset previews, selective export and sharing, manual queue thumbnails, cancellable background extraction, MediaScanner refresh, ZIP sharing |
| **Exclusive workflows** | Batch TEX packing, PKG / MPKG directory packing, asset replacement and repacking, one-click Wallpaper Engine editor import, context menu | External share Intent support, Predictive Back gesture transitions, interruptible spring animations throughout the app (including overlapping wallpaper detail transitions), managed storage stats and safe migration |
| **Appearance & themes** | Warm Paper light / Warm Charcoal dark / live system theme, custom image, video, TEX, web, and PKG / MPKG scene backgrounds, sound toggle (off by default), opacity & frosted glass | Dedicated Appearance settings, Material 3 HCT, wallpaper-based dynamic color (Material You), eight curated presets, inline 2D saturation / brightness picker with live preview and HEX entry, **AMOLED pure-black dark mode** |
| **Distribution & updates** | Standalone installer (`.exe`) and portable ZIP (`.zip`), verified in-app updater | Signed APK (`API 31+` / `arm64-v8a`), verified in-app updater |

### Shared extraction & localization options

- **Four-mode file filtering**: Switch between **All**, **Media only**, **Include only**, and **Exclude**; custom extension rules match `.tex` entries against their final converted output format.
- **Texture & project controls**: Independently toggle **Skip TEX conversion**, **Keep original `.tex` files**, **Generate `.tex-json` metadata**, and **Copy project files** (`project.json` and preview image).
- **Output layout & languages**: Organize per wallpaper (optionally named after the wallpaper title), flatten subfolders, or overwrite existing files; both platforms support Light / Dark / System themes and 4 UI languages (English, 简体中文, 繁體中文, 日本語).

### Windows wallpaper backgrounds

Choose **Set as background** from wallpaper details or its context menu, or select a local image, video, TEX, PKG / MPKG file in Settings. Scene, video, and web wallpapers support previews for both pending and active backgrounds. Background sound is off by default and can be enabled in Settings.

- **Pure subject mode & performance**: Text overlays, clocks, author prompts, cursor effects, and audio visualizers are pruned automatically, with SceneScript and audio disabled. Choose a **30 or 60 FPS** cap; the built-in [WebWallGL](https://github.com/oneincase/webwallgl) renderer caps effect FBOs to the viewport's pixel density and streams embedded MP4 video textures on demand.
- **Web wallpapers**: WebView2 loads local web projects and their assets, selecting a supported model texture resolution based on screen pixels to reduce loading pressure from high-resolution Spine wallpapers while retaining the project's configured frame rate.
- **Large covers and video textures**: The library reads the preview declared in `project.json` and generates thumbnails for oversized images. Video TEX files support streamed previews and direct background selection.
- **Source retention & static fallback**: Dynamic scenes read assets directly from the original `.pkg` / `.mpkg`, so keep the source file on disk. If a scene relies on scripts or renders unexpectedly, switch to its layered static composite (`scene.png`) or another asset in the candidate picker.

### Windows packing workbench

1. Open **Packing tools** from the sidebar and choose **Media to TEX** or **Package directory**.
2. Media packing accepts PNG, JPG, WebP, BMP, GIF, and MP4 files and folders, with texture format, LZ4 compression, GIF first-frame mode, and overwrite options. Static images use raw pixel encoding; DXT / BCn encoding is currently unavailable.
3. Directory packing supports PKG (`PKGV0005`) and MPKG (`PKGM0019`). Choose a project directory to inspect file count, total size, and project JSON before selecting the output file. Project directories must be smaller than 2 GiB.
4. To modify an existing package, open its resource browser, choose replacement assets, and save a new package. Packing tasks report progress and support cancellation.

## Updates & security

- **ETag-cached update checks**: Both clients check GitHub Releases for newer builds (auto-check can be toggled off under **Settings → About**) using conditional ETag requests to minimize bandwidth.
- **Automatic SHA-256 verification**: When downloading an installer or APK in-app, the client verifies the file's SHA-256 digest against the release manifest before installation and immediately discards corrupted or mismatched files.
- **Safe installation handoff**: Windows installer builds hand off cleanly to the verified custom installer (portable builds guide manual replacement); Android launches the system package installer via `FileProvider` for signature-verified upgrades.
- **Root mode and source deletion**. The isolated `RootService` checks the calling app’s UID. Once you enable Root mode, it streams files from Wallpaper Engine’s download directory in read-only mode by default. **Delete original files after import** is off by default and requires a second confirmation when enabled. Before removing a successfully imported original, the app syncs the destination file and directory with `fsync` and verifies the source identity captured from the file descriptor used to read it.

## Architecture

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/architecture-dark.svg">
  <img src="./assets/readme/architecture-light.svg" width="100%" alt="RePKG-GUI architecture diagram: .pkg, .mpkg, .tex, and json inputs decoded by the shared pure-Rust repkg-core engine for both Windows (Tauri + Vue 3 with live progress and editor import) and Android (Jetpack Compose + JNI with Live Updates, Root read, and ZIP share)">
</picture>

Both Windows and Android link the exact same pure-Rust engine (`repkg-core`) directly—as a workspace crate on desktop and via JNI on Android—handling `.pkg` / `.mpkg` unpacking, LZ4 decompression, and DXT1 / DXT1a / DXT3 / DXT5 / ETC2 / RGB888 texture conversion to PNG, GIF, or MP4 with identical output and zero external runtime dependencies. Thumbnail previews use a zero-copy `SectionReader` to load the needed mipmap and support WebP decoding. Cover selection reads primary material slots from `scene.json` and TEX headers to rank main artwork ahead of auxiliary textures such as depth maps and masks; on desktop, `repkg-core` also handles scene purification, layered static compositing, and streamed video texture serving for the built-in [WebWallGL](https://github.com/oneincase/webwallgl) renderer.

## Settings & data

| Platform | Item | Location / Notes |
| --- | --- | --- |
| Windows | Settings file | `%APPDATA%\repkg-gui\settings.json` (auto-migrates a legacy `settings.json` next to the `.exe` on first launch) |
| Windows | Extraction history | `%APPDATA%\repkg-gui\extracted-index.json` |
| Windows | Custom background cache | `%APPDATA%\repkg-gui\backgrounds\` |
| Windows | Import & reset | **Import legacy settings** and **Restore default settings** at the top of **Settings** |
| Android | Default output folder | `Download/RePKG-GUI` (configurable in Settings) |
| Android | Managed import library | `Download/RePKG-GUI/Library` (usage stats, duplicate check, safe migration, one-tap cleanup) |

## FAQ

**1. Do I still need to download `RePKG.exe` separately?**
No. Since v1.0.0, RePKG-GUI embeds its own pure-Rust `repkg-core` engine, so both Windows and Android work out of the box.

**2. Why don't my subscribed Steam Workshop wallpapers appear on Windows?**
Make sure Wallpaper Engine has actually downloaded the wallpapers locally (subscribed-only items do not have local wallpaper files), then click **Auto-scan** under **Settings → Steam Workshop**. If your Steam library lives on another drive, add its `steamapps\workshop\content\431960` folder manually.

**3. Does the Android app require Root?**
No. Unrooted devices can use **SAF folder scanning**, **`+` bulk import**, **Manual extraction**, and external share Intents. Root mode is strictly optional and only needed for zero-copy direct reading of Wallpaper Engine's private download folder.

**4. Why did a `.tex` file convert to GIF or MP4, and how do I keep the original `.tex`?**
Animated textures and embedded video containers inside `.tex` files are automatically decoded into PNG, GIF, or MP4 according to their actual format. To keep raw files or inspect texture metadata, enable **Keep original `.tex` files** or **Generate `.tex-json` metadata** in extraction settings.

**5. Can I cancel an extraction mid-way without leaving broken files?**
Yes. On Windows, extraction writes through a staging directory and automatically cleans up partial output on cancel; on Android, cancelling stops the foreground service safely while preserving already completed files.

## Build from source

### Windows (Desktop)

Install Rust stable, Node.js 22.12+, pnpm, and the [Tauri Windows prerequisites](https://v2.tauri.app/start/prerequisites/#windows):

```sh
git clone https://github.com/NaiHeeeee/repkg-gui.git
cd repkg-gui
pnpm install
pnpm tauri dev --config src-tauri/tauri-dev.conf.json
```

The frontend uses Vue 3, TypeScript, Tailwind CSS v4, and Vite. Common commands:

- `pnpm dev` — preview the UI in a browser
- `pnpm run build:frontend` — run typechecking and build `dist`
- `pnpm run tauri:build` — build the desktop application
- `pnpm run build:installer` — build the standalone installer

### Android (`arm64-v8a`)

Install JDK 21, Android SDK 37 (`build-tools;37.0.0`), NDK `27.2.12479018`, Gradle 9.3.1 (via wrapper), the Rust `aarch64-linux-android` target, and `cargo-ndk`, then run in PowerShell:

```powershell
.\android\build-android.ps1 -SdkRoot "<Android SDK path>" -Jdk21Home "<JDK 21 path>" -Variant debug
```

To build a signed release APK, configure `android/keystore.properties` (or `REPKG_ANDROID_KEYSTORE_*` environment variables) and pass `-Variant release`.

## License & credits

Released under the [MIT license](./LICENSE).

| Project | Role | License |
| --- | --- | --- |
| [notscuffed/repkg](https://github.com/notscuffed/repkg) | Upstream source reference for the built-in pure-Rust `repkg-core` engine | MIT |
| [oneincase/webwallgl](https://github.com/oneincase/webwallgl) | WebGL2 dynamic scene wallpaper renderer on Windows | MIT |
| [Tauri](https://tauri.app/) | Windows desktop application and standalone installer framework | MIT / Apache-2.0 |
| [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) | Android Liquid Glass components and interaction physics | Apache-2.0 |
| [topjohnwu/libsu](https://github.com/topjohnwu/libsu) | Isolated Root service access on Android | Apache-2.0 |

Full third-party notices: [Core engine notices](./src-tauri/crates/repkg-core/THIRD-PARTY-NOTICES.txt) · [WebWallGL license](./src/public/WebWallGL-LICENSE.txt) · [Android notices](./android/THIRD_PARTY_NOTICES.md).

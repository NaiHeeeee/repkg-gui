# Changelog

[简体中文](./CHANGELOG.md)

All notable changes to **RePKG-GUI** are documented in this file.
The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.6.0] - 2026-12-21

### Cross-platform packing workbench & project resource analysis
- Added media-to-TEX packing (PNG / JPG / WebP / BMP / GIF / MP4 with built-in presets, LZ4 compression, GIF first-frame mode, and overwrite/skip/auto-rename conflict policies), directory-to-PKG/MPKG packing, archive integrity verification, and in-package asset replacement and repacking on both Windows and Android.
- Built a two-column desktop packing workbench with adaptive queues, directory inspection cards, and live progress reporting.
- Added an **Analyze** view inside the Resource Browser on both platforms covering texture resolutions, estimated VRAM, asset dependency graphs, size breakdowns by type and top-level folder, and unused asset detection with direct entry navigation.

### Library collections, Task Center & cover caching
- Added favorites, custom groups, tag filtering, and a Recently Used view across Windows and Android, paired with persistent wallpaper metadata and scaled/compressed caching for high-resolution covers.
- Added a unified **Task Center** on both platforms to track extraction, packing, and import history with retry support.

### Windows
- Added pure dynamic scene backgrounds rendered via embedded WebWallGL alongside layered static fallbacks, with 30 / 60 FPS caps, Eco / Balanced / High performance presets (preserving native sharpness across tiers), pause-on-blur, live render telemetry, and a dedicated wallpaper volume slider for scene, video, and web backgrounds.
- Unified page layout, floating icon sidebar, and aligned two-row library toolbar sized to display a full 5 × 3 wallpaper grid on launch; eliminated the Windows 11 frameless top white line, live edge-resize flicker, and glass-strength selector override.

### Android & cross-platform hardening
- Ported the full packing suite, package verification, and in-package repacking to Android, with JNI panic guards, explicit cancellation reporting, and automatic staging/share cache cleanup.
- Fixed cross-platform concurrency races, path normalization, truncated dependency-graph unused detection, and standalone `.tex` background safety checks.

## [1.5.0] - 2026-12-19

### Package browsing and selective extraction
- Open the resource browser from wallpaper details or the manual extraction queue on Windows and Android. On Windows, you can also right-click a wallpaper card.
- Browse PKG and MPKG folders, search paths, filter by type, review selections, or select all matching files. Preview images, TEX textures and text, and play supported audio and video.
- Extract selected files or convert TEX textures directly to media. Selective exports track their output folders separately from one-click full extraction.

### Windows
- Use full-size images or videos from local wallpapers as the app background. Improved glass effects, native window materials and vertical spacing.
- Click the title bar button or press F11 to show only the wallpaper in fullscreen. Press Esc or F11, or double-click to return.

### Android
- Added first-run permission guidance and a settings page for storage and media access.
- Predictive back now reveals the previous screen as you swipe. Returning from a file preview preserves the list position and selection.

### In-app updates
- Download updates directly from Settings on installed Windows builds and Android. Windows also offers a download button in the update banner. Android shows download progress above the release notes.
- When GitHub rate-limits API requests and no cached release is available, the app checks the official SHA-256 manifest for a matching installer or APK. Installation requires confirmation after verification.

## [1.4.1] - 2026-12-09

### Added · Cross-Platform Preview Engine & Android Managed Import Workflow
- **Manual Extraction Queue Thumbnails & Smart PKG/TEX Previews (Windows + Android)**:
  - Added live `.pkg`, `.mpkg`, and `.tex` thumbnail previews to the desktop manual extraction queue (`render_extract_preview`), supporting static images, animations, and video frames.
  - Upgraded the shared `repkg-core` engine with zero-copy `SectionReader` mipmap preview decoding, WebP support, and content-aware cover ranking using `scene.json` base material slots and `.tex` headers (automatically demoting `R8`/`RG88` depth maps, masks, and effect-only textures with ordered Top-3 fallback). Android library now scans standalone `.tex` files directly (excluding extracted `.tex` artifacts in the output directory), displays texture dimensions/formats, and extracts first-frame thumbnails for embedded MP4 textures.
- **Android Library-to-Managed Import & Optional Source Cleanup**:
  - Added single-item import from wallpaper details and long-press multi-select batch import from the library into managed storage (title-based safe filenames, SHA-256 deduplication, Root IPC `openPackage` streaming, and sidecar metadata preservation).
  - Added a unified `LibraryImportForegroundService` with a cancellable floating progress pill, and extended **Android 16 native Live Updates** notifications to cover both extraction and import across foreground and background states.
  - Added an opt-in **Delete original file after import** setting (disabled by default with destructive confirmation). Before deleting any source file, the app `fsync`s the published destination file and parent directory and validates source identity from the actually read file descriptor (FD) across both regular and Root/JNI TOCTOU-hardened deletion paths.
- **Android Material 3 HCT Theme Engine & Interruptible Motion**:
  - Rebuilt theming on a pure-Kotlin Material 3 HCT color engine with **Dynamic Color (Material You)**, 8 curated presets (including Cobalt Blue and Violet), an inline 2D saturation/value live color picker with HEX input, a dedicated Appearance settings subpage, and three-tone visual hierarchy.
  - Added in-app **Predictive Back** gesture transitions and upgraded interruptible spring animations across the app, including concurrent multi-card wallpaper detail transitions.

### Changed & Fixed · In-App Updater, Docs & Release Notes
- **Cross-Platform In-App Updater & Markdown Release Notes**: Fixed case-sensitive repository owner matching in release asset URL validation on both Windows and Android so in-app downloads work directly with GitHub's `/NaiHeeeee/` paths; stripped leftover presentation HTML tags and download prompt lines from release notes, and added zero-dependency native Markdown rendering to both update dialogs.
- **README & Release Notes Polish**: Fixed corner transparency index artifacts on the dual-theme Hero GIFs; added a total downloads badge and centered header layout to both READMEs; left-aligned the Release Downloads badge container in generated GitHub Release notes.

---

## [1.3.0] - 2026-12-07

### Added · In-App Updates & Live Extraction Progress
- **Cross-Platform In-App Updates & Verified Install (Windows + Android)**:
  - Rebuilt the multi-platform update checker with unified `vX.Y.Z` and `<platform>-vX.Y.Z` tag parsing, strict platform/architecture asset matching, GitHub Releases ETag caching, and safe rate-limit HEAD fallbacks.
  - Added in-app package downloading with live progress, cancellation, `SHA256SUMS.txt` SHA-256 verification, and guided installation (supporting both installed and portable Windows builds, plus FileProvider-based APK handoff on Android).
- **Windows Live Extraction Progress & Taskbar Sync**: Added a live extraction progress card on desktop with smooth single/multi-file percentage tracking, cancellable extraction, and Windows taskbar progress integration.
- **Android 16 Native Live Updates & AMOLED Black Mode**:
  - Upgraded to Android SDK 37 with native Android 16 Live Updates progress notifications and smoother extraction progress animations.
  - Refined the theme settings sheet and preset palette, added an AMOLED pure-black dark mode, and unified the extracted badge accent color in the library.
- **Android Extraction History & iOS-Style Settings Refactor**: Added an atomic `ExtractedWallpaperStore` index (source package fingerprinting, corrupt-snapshot self-healing, and per-directory status tracking) with hardened direct-folder opening; refactored Settings and subpages with iOS-style grouped controls and improved light-theme contrast.

### Changed & Improved · Sorting, Release Pipeline & Docs
- **Natural Library Sorting & Persistence**: Unified locale-aware `Collator` natural numeric sorting, stable multi-level tie-breaking, and persisted sort preferences across desktop and Android without resetting filters on refresh.
- **Unified Release CI & Version Workflow**: Consolidated desktop and Android publishing into a single `release.yml` with automatic `SHA256SUMS.txt` generation and platform-scoped download tables; added path-filtered daily `ci.yml`; removed hardcoded version strings from installer UI and upgraded the version release wizard and CI gates (`Cargo.lock` parity, monotonic Android `versionCode`, and release notes enforcement).
- **Bilingual README Refresh**: Redesigned both English and Chinese READMEs with dual-theme Hero animations, updated architecture diagrams, and clean status-bar-free mobile screenshots.

---

## [1.2.0] - 2026-12-06

### Added · Android Native Client (`arm64-v8a`)
- **Native Android App & Shared Rust Engine**: Added a native Kotlin + Jetpack Compose Android client (`com.naihe.repkggui`, Android 12+ / `arm64-v8a`) that statically reuses the desktop `repkg-core` Rust extraction and TEX conversion engine through a standalone JNI crate (`android/rust-jni`).
- **Wallpaper Library & Detail Experience**:
  - 1:1 immersive two-column cover grid with fixed single-row top bars, pull-to-refresh, sorting by modified time / name / file size (ascending & descending), and age-rating filters.
  - Fast cross-directory content-fingerprint deduplication (file size + head/middle/tail 64 KiB SHA-256) that merges duplicate packages across regular folders, managed storage, and Root directories.
  - Hero container-transform detail overlay expanding/shrinking from the exact clicked card bounds, with a top-left Liquid Glass back button, collapsible 3-line wallpaper description, and a floating Liquid Glass extract button.
- **Root Zero-Copy Channel**: Integrated `topjohnwu/libsu` `RootService` for zero-copy scanning and extraction of restricted paths such as `/data/user/0/io.wallpaperengine.weclient/files/downloads/`; displays a dismissible (persisted) Root hint card on first launch, validates calling host UID in the Binder stub, streams large payloads over pipes, and caches cover thumbnails atomically inside the app process.
- **Manual Extraction & ZIP Sharing**:
  - Zero-copy direct path resolution for trusted system document pickers (`.pkg` / `.mpkg` / `.tex`), recursive folder scanning, and hardened incoming external Share/View Intent handling.
  - Background Android 15 `dataSync` foreground service with live progress notifications, `onTimeout` graceful shutdown, chunked cancellation that preserves already-published outputs, MediaScanner refresh, and isolated per-share ZIP archive creation.
- **Managed Import Storage**: Atomic `.pkg` / `.mpkg` import from the library `+` button with single-pass streaming SHA-256 duplicate detection across both existing storage and the current batch; Settings shows a compact usage summary and a management sheet with Open Folder, confirmed Clear, Restore Default, and optional safe migration when switching directories.
- **Custom Theme Colors, Liquid Glass & Localization**:
  - Preserves the desktop Warm Terracotta light/dark default theme and adds 7 curated presets plus a custom color picker (hue, saturation, and `#RRGGBB` input with automatic WCAG contrast ≥ 4.6:1).
  - Built a floating Liquid Glass bottom navigation Dock, top floating Liquid Glass in-app notification pill, and Liquid Glass filter/action controls using `Kyant0/AndroidLiquidGlass`.
  - Supports Simplified Chinese, Traditional Chinese, English, and Japanese; includes GitHub update checks, a redesigned About sheet, and full third-party license notices bundled inside `assets/licenses/`.
- **Android CI & Release Signing**: Added `.github/workflows/release-android.yml` (supports `vX.Y.Z` unified releases, `android-vX.Y.Z` Android-only hotfixes, and `workflow_dispatch` dry-runs) with Rust JNI tests, `arm64-v8a` cross-compilation, Android Debug/Release unit tests, R8 minification, and APK Signature Scheme v3 verification; added local build helper `android/build-android.ps1`.

### Changed · Core Engine (`repkg-core`), Branding & Docs
- Maintained full compatibility with existing desktop APIs while adding `extract_file_with_hooks` (per-entry progress callbacks and chunked cancellation checks), `inspect_package_summary`, `read_package_entry_by_name`, and `extract_package_entry_to_file`.
- Hardened mobile file publishing with Unix `openat` / `O_NOFOLLOW` symlink-traversal protection and same-directory atomic replacement.
- Unified the redesigned app icon across Windows desktop, custom installer, and Android; added bilingual changelogs with automatic GitHub Release note generation and refreshed bilingual READMEs with light/dark screenshots for both platforms.

---

## [1.1.0] - 2026-12-06

### Added
- Manual extraction now supports Android `.mpkg` packages, recursive batch scanning for dropped folders, and automatic embedded `project.json` & preview extraction with source isolation for standalone `.mpkg` files.
- Extended `repkg-core` with mobile `ETC2_RGB8` / `ETC2_RGBA8`, `RGB888`, and `DXT1a` decoding, `TEXB0004` writing, backend `pack` APIs, >250 MB uncompressed video payload support, and 4096-byte long archive path support.

### Changed & Fixed
- Fixed padding color bleeding when resizing downsampled and mixed-axis textures.
- Streamlined settings persistence to write `workshop-paths` exclusively and clean up redundant legacy `workshop-path` entries while preserving read-only migration and import compatibility.
- Hardened the custom Windows installer: verifies real target directory and PE file versions, detects both HKCU and HKLM scopes with live upgrade/repair/downgrade prompts, terminates legacy `repkg-gui.exe` and `bin\RePKG.exe` precisely by install directory via Win32, and retries transient file locks during publish and cleanup.
- Accelerated the GitHub Release workflow with parallel builds and pre-publish verification.

---

## [1.0.0] - 2026-12-05

### Added
- Rewrote the extraction and texture conversion engine in pure Rust based on `notscuffed/repkg` (MIT), supporting PKG/TEX read & write, LZ4, DXT1/3/5, PNG/GIF/MP4 export, `.tex-json` output, and metadata inspection, completely removing the external `RePKG.exe` subprocess dependency.
- Upgraded extraction settings and manual extraction with 4 mutually exclusive filter modes (matching final converted TEX extensions), raw `.tex` and `.tex-json` retention toggles, project file copying (`project.json` + preview), project-title folder naming, and direct standalone `.tex` conversion.
- Added a confirmed **Reset to defaults** action in Settings.

### Changed & Fixed
- Refined dual distribution packaging: kept the portable build as a single static EXE while splitting the installed build into `repkg-gui.exe` + `lib/repkg_core.dll` + license notices with compressed SHA-256-verified payloads (~51% smaller installer).
- Polished UI layout, dual-theme frosted glass, micro-animations, and unified Settings controls; fixed tab-switch blur flicker, detail drawer alignment/close stutter, and phantom right-edge scrollbars.
- Documented settings/data storage paths in README, strengthened GitHub Release CI caching & test gates, and fixed two recovery tests under Windows 8.3 short paths.

---

## [0.9.2] - 2026-12-01

### Added
- Added automatic startup update checks (toggleable in **Settings → About**) with themed update banners in the main view and Settings badge.

### Changed & Fixed
- Cleaned up redundant code and overly verbose UI copy across frontend, backend, installer, and scripts.
- Fixed swallowed uninstall errors and self-delete race conditions in the custom installer, consolidated shortcut creation, and avoided redundant UAC prompts.
- Improved overwrite-import verification speed in the wallpaper editor and tuned CI caching and Rust Release build performance.

---

## [0.9.1] - 2026-11-30

### Added
- Standardized path separators and added automatic scanning and management for multiple Steam Workshop library paths.
- Introduced a custom Tauri v2 installer and built-in uninstaller (replacing NSIS) with system-following warm light/dark themes and per-user / all-users (UAC) install modes.

### Fixed
- Hardened settings persistence, extraction and wallpaper-editor import transactions, and library scan reliability.
- Updated the GitHub Release workflow for the new installer.

---

## [0.9.0] - 2026-11-29

### Changed
- Migrated the frontend to Vue 3 + TypeScript + Tailwind CSS v4 + Vite and refactored library scanning and preview services.
- Refreshed the visual system with Warm Paper Light and Deep Charcoal Dark themes (terracotta accents, 1px borders, monospace path/ID typography).
- Redesigned the vector unboxing-cube logo, desktop icons, and manual-extraction dropzone artwork.
- Added type-safe i18n with automatic system locale detection, unified terminology across 4 languages, fixed button hover contrast, and updated bilingual README docs and screenshots.

---

## [0.8.2] - 2026-11-21

### Changed & Fixed
- Improved wallpaper detail modal positioning/layout and added one-click Steam Workshop ID copy.
- Fixed **Open in Workshop** to prefer the numeric folder ID.
- Fixed video background playback stalling after window switches and deferred preview loading until local video caching finishes.
- Unified app notifications with the extraction result toast style.

---

## [0.8.1] - 2026-11-21

### Fixed
- Fixed language selector active state in Settings so the selected language stays highlighted with a checkmark and updates labels immediately after switching.

---

## [0.8.0] - 2026-11-21

### Added & Improved
- Added multi-file `.pkg` drag-and-drop to Manual Extraction with per-file results and quick output folder reveal.
- Improved duplicate filename handling, directory structure preservation, media-only filtering, and raw `.tex` retention.
- Improved settings persistence and local background caching (including legacy background recovery) and updated copy across all four languages.

---

## [0.7.2] - 2026-04-18

### Fixed
- Fixed a console window flashing when opening a wallpaper in Steam Workshop and refined localization strings.

---

## [0.6.5] - 2026-04-09

### Added & Improved
- Added GitHub Actions automated release builds, Traditional Chinese and Japanese translations, and installer build optimizations.
- Intermediate tags `v0.6.6` – `v0.7.1` covered release workflow adjustments, Japanese translation updates, and version bumps.

---

## [0.6.4] - 2026-04-06

### Fixed
- Improved local background settings and fixed custom backgrounds failing to persist after app restart.

---

## [0.6.3] - 2026-03-24

### Fixed
- Fixed mismatches between Workshop URL IDs in `project.json` and the actual numeric folder ID.

---

## [0.6.2] - 2025-08-24

### Added
- Added content-rating filtering in the wallpaper library.

---

## [0.5.0] - 2025-08-15

### Added
- Added Wallpaper Engine editor import support and refined Settings.
- Followed by `v0.5.1` (2025-08-16) adding the frosted glass toggle, and `v0.5.2` – `v0.6.1` for script, documentation, and bugfix updates.

---

## [0.3.0] - 2025-08-13

### Added
- Added custom background support (`v0.2.0` and `v0.4.0` were early bugfix releases).

---

## [0.1.0] - 2025-08-13

### Added
- Initial release providing a desktop GUI for browsing and extracting Wallpaper Engine `.pkg` files (`v0.1.1` and `v0.1.2` were initial version bumps).

---

[Unreleased]: https://github.com/NaiHeeeee/repkg-gui/compare/v1.1.0...HEAD
[1.1.0]: https://github.com/NaiHeeeee/repkg-gui/compare/v1.0.0...v1.1.0
[1.0.0]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.9.2...v1.0.0
[0.9.2]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.9.1...v0.9.2
[0.9.1]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.9.0...v0.9.1
[0.9.0]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.8.2...v0.9.0
[0.8.2]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.8.1...v0.8.2
[0.8.1]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.8.0...v0.8.1
[0.8.0]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.7.2...v0.8.0
[0.7.2]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.6.5...v0.7.2
[0.6.5]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.6.4...v0.6.5
[0.6.4]: https://github.com/NaiHeeeee/repkg-gui/compare/0.6.3...v0.6.4
[0.6.3]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.6.2...0.6.3
[0.6.2]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.5.0...v0.6.2
[0.5.0]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.3.0...v0.5.0
[0.3.0]: https://github.com/NaiHeeeee/repkg-gui/compare/v0.1.0...v0.3.0
[0.1.0]: https://github.com/NaiHeeeee/repkg-gui/releases/tag/v0.1.0

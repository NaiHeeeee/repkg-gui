<h1><img src="./assets/readme/hero-motion.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine scene wallpaper extraction"></h1>

Browse your Steam Workshop wallpapers, batch-extract scene `.pkg` / `.mpkg` assets, or import a scene into the Wallpaper Engine editor on Windows.

**[Download for Windows](https://github.com/NaiHeeeee/repkg-gui/releases)** · [Quick start](#quick-start) · [Features](#features) · [简体中文](./README.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-en.webp">
  <img src="./assets/readme/library-light-en.webp" width="100%" alt="The RePKG-GUI local wallpaper library with Workshop thumbnails and controls for search, content rating, and sorting">
</picture>

## Quick start

1. Download the Windows x64 installer (`.exe`) from [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases) and launch the app.
2. Pick a downloaded scene under **Local wallpapers**. If the list is empty, open **Settings → Steam Workshop** and enter your Steam library folder or the full path to `steamapps/workshop/content/431960`.
3. Click a card to open its details (or right-click for quick actions), then choose **Start extraction** to export assets or **Import to Wallpaper Editor** to continue editing.

If you already have `.pkg`, `.mpkg`, or `.tex` files on disk, switch to **Manual extraction**, drop files or folders to batch-scan, or click to select multiple files, confirm the output folder, and click **Start extraction**. Click **Open output folder** once finished to inspect the extracted files.

## Features

- **Browse & filter your library**: Automatically scans your Steam Workshop directory, with search by title or Workshop ID, content-rating filters, sorting by name or date, pagination, and one-click Workshop ID copy in the details drawer.
- **Fine-grained extraction options**: Toggle **Extract images and videos only**, **Keep `.tex` files**, **Remove subfolders from output**, **Create a folder for each wallpaper**, **Overwrite files with the same name**, and automatic folder reveal after extraction or import.
- **Adaptive appearance & localization**: Includes warm light, dark, and system-following themes; detects your system language automatically with support for English, 简体中文, 繁體中文, and 日本語; plus optional custom image/video backgrounds, opacity slider, frosted glass effect, and built-in update checks.

## Settings & data location

- **Settings file**: `%APPDATA%\repkg-gui\settings.json` (`C:\Users\<Username>\AppData\Roaming\repkg-gui\settings.json`)
- **Local custom backgrounds**: `%APPDATA%\repkg-gui\backgrounds\`
- **Migration & reset**: A legacy `settings.json` next to `repkg-gui.exe` is migrated automatically on first launch; you can also use **Import legacy settings** or **Restore default settings** at the top of the **Settings** page.

<details>
<summary>Run from source</summary>

On Windows, install Rust stable, Node.js 22.12+, pnpm, and the [Tauri Windows prerequisites](https://v2.tauri.app/start/prerequisites/#windows).

```sh
git clone https://github.com/NaiHeeeee/repkg-gui.git
cd repkg-gui
pnpm install
pnpm tauri dev --config src-tauri/tauri-dev.conf.json
```

The frontend is built with Vue 3, TypeScript, Tailwind CSS, and Vite. Run `pnpm dev` for a browser preview, or `pnpm run build:frontend` to run typechecking and generate `dist`.

Use `pnpm run tauri:build` to build the app, or `pnpm run build:installer` to build the standalone installer.

</details>

## License and credits

Released under the [MIT license](./LICENSE). The built-in Rust extraction engine is based on the MIT-licensed [notscuffed/repkg](https://github.com/notscuffed/repkg) source code, and the desktop app is built with [Tauri](https://tauri.app/).

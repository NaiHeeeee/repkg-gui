<h1><img src="./assets/readme/hero-motion.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine 场景壁纸解包"></h1>

在 Windows 与 Android 上浏览 Wallpaper Engine 场景壁纸、批量提取 `.pkg` / `.mpkg` / `.tex` 资源；Windows 端还支持将场景导入 Wallpaper Engine 编辑器继续编辑。

**[下载安装包 / APK](https://github.com/NaiHeeeee/repkg-gui/releases)** · [快速上手](#快速上手) · [Android 客户端](#android-客户端) · [功能概览](#功能概览) · [更新日志](./CHANGELOG.md) · [English](./README_en.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-cn.webp">
  <img src="./assets/readme/library-light-cn.webp" width="100%" alt="RePKG-GUI 的本地壁纸库，显示创意工坊壁纸缩略图及搜索、内容评级和排序控件">
</picture>

## 快速上手

1. 前往 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases) 下载 Windows x64 安装包（`.exe`）并启动应用。
2. 在 **本地壁纸** 页面选择已下载的场景壁纸；若列表为空，可在 **设置 → Steam 创意工坊** 中填写 Steam 库文件夹或 `steamapps/workshop/content/431960` 路径。
3. 点击壁纸卡片打开详情（或右键菜单快捷操作），选择 **开始提取** 导出资源，或选择 **导入壁纸编辑器** 生成可编辑项目。

如需直接解包本地 `.pkg`、`.mpkg` 或 `.tex` 文件，可切换到 **手动提取**，拖入文件或文件夹（支持批量扫描），或点击选择多个文件，确认输出目录后点击 **开始提取**，完成后可直接点击 **打开提取文件夹** 查看结果。

## Android 客户端

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/android-dark-cn.webp">
    <img src="./assets/readme/android-light-cn.webp" width="320" alt="RePKG-GUI Android 客户端壁纸库，显示 1:1 场景壁纸封面网格、搜索栏与底部液态玻璃导航栏">
  </picture>
</p>

- **系统要求与安装**：支持 Android 12+（`API 31`、`arm64-v8a`），可从 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases) 下载官方签名 APK（`repkg-gui_*_android-arm64-v8a.apk`）直接安装。
- **壁纸库与 Root 直读（可选）**：支持自定义扫描目录、下拉刷新与跨目录 SHA-256 内容去重；已 Root 设备（Magisk / KernelSU / APatch）可在设置中开启 Root 模式，通过受控 Root 服务直读 Wallpaper Engine 私有目录 `/data/user/0/io.wallpaperengine.weclient/files/downloads`，无需手动复制 `.mpkg`。
- **手动提取与分享**：支持多选导入本地 `.pkg` / `.mpkg` / `.tex`（常见存储路径零拷贝直读），提供前台服务实时进度、提取结果打包 ZIP 一键分享，以及导入文件托管目录管理（占用统计、重复校验、迁移与一键清空）。
- **自定义外观**：默认暖陶红配色，内置 6 组精选预设与色相 / 饱和度 / HEX 自定义主题色，搭配液态玻璃底部导航栏与顶部悬浮通知胶囊，支持浅色 / 深色 / 跟随系统与 4 种界面语言。

## 功能概览

- **共享 Rust 解包引擎**：桌面端与 Android 端共用 `repkg-core` 原生 Rust 引擎，无需外部依赖即可解包 `.pkg` / `.mpkg` 并将 `.tex` 转换为图片或视频资源。
- **浏览与检索壁纸库**：Windows 端自动扫描 Steam 创意工坊目录，支持按名称 / 创意工坊 ID 搜索、内容评级筛选、按名称或修改日期排序、分页浏览与详情抽屉一键复制 ID；Android 端提供 1:1 封面网格、全屏 Hero 详情页与多维筛选。
- **精细控制提取输出**：支持「仅提取图片和视频」「保留 `.tex` 文件」「不保留子文件夹」「按壁纸创建文件夹」「覆盖同名文件」，以及提取或导入后自动打开目标文件夹。
- **外观与本地化体验**：内置暖纸浅色与深炭黑暗色主题（支持浅色、深色与跟随系统），自动识别系统语言并支持简体中文、繁體中文、English、日本語切换；桌面端另支持自定义图片 / 视频背景、不透明度与毛玻璃效果，双端均内置版本更新检查。

## 设置与数据位置

- **Windows 设置文件**：`%APPDATA%\repkg-gui\settings.json`（即 `C:\Users\<用户名>\AppData\Roaming\repkg-gui\settings.json`）
- **Windows 本地自定义背景**：`%APPDATA%\repkg-gui\backgrounds\`
- **Windows 旧版迁移与重置**：首次启动若在程序同目录发现旧版 `settings.json` 将自动迁移；也可在 **设置** 页面顶部使用 **导入旧设置文件** 或 **恢复默认设置**。
- **Android 默认目录**：提取输出目录为 `Download/RePKG-GUI`，导入壁纸托管目录默认为 `Download/RePKG-GUI/Library`（均可在应用设置中更改）。

<details>
<summary>从源码运行</summary>

### Windows（桌面端）

在 Windows 上准备 Rust stable、Node.js 22.12+、pnpm 和 [Tauri 的 Windows 开发依赖](https://v2.tauri.app/start/prerequisites/#windows)。

```sh
git clone https://github.com/NaiHeeeee/repkg-gui.git
cd repkg-gui
pnpm install
pnpm tauri dev --config src-tauri/tauri-dev.conf.json
```

前端采用 Vue 3、TypeScript、Tailwind CSS 和 Vite。运行 `pnpm dev` 可在浏览器中预览界面，运行 `pnpm run build:frontend` 可进行类型检查并构建 `dist`。

使用 `pnpm run tauri:build` 构建应用，或运行 `pnpm run build:installer` 构建独立安装程序。

### Android（`arm64-v8a`）

准备 JDK 21、Android SDK 36、NDK `27.2.12479018`、Rust `aarch64-linux-android` 目标与 `cargo-ndk`，随后在 PowerShell 中运行：

```powershell
.\android\build-android.ps1 -SdkRoot "<Android SDK 路径>" -Jdk21Home "<JDK 21 路径>" -Variant debug
```

如需构建签名 Release APK，可配置 `android/keystore.properties`（或环境变量 `REPKG_ANDROID_KEYSTORE_*`）并传入 `-Variant release`。

</details>

## 许可证与致谢

本项目基于 [MIT 许可证](./LICENSE) 开源。内置 Rust 解包引擎基于 [notscuffed/repkg](https://github.com/notscuffed/repkg) 的 MIT 许可源码实现；桌面端基于 [Tauri](https://tauri.app/) 构建；Android 端界面与 Root 服务分别使用或参考了 [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0）与 [topjohnwu/libsu](https://github.com/topjohnwu/libsu)（Apache-2.0），完整第三方开源声明见 [android/THIRD_PARTY_NOTICES.md](./android/THIRD_PARTY_NOTICES.md)。

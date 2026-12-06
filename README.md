<h1><img src="./assets/readme/hero-motion.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine 场景壁纸库与跨平台资源解包工具"></h1>

在 Windows 与 Android 上浏览 Wallpaper Engine 场景壁纸、批量解包 `.pkg` / `.mpkg` / `.tex` 资源；由同一套纯 Rust 核心引擎驱动，无需外部 `RePKG.exe`，Windows 端还支持将场景一键导入壁纸编辑器继续编辑。

**[下载安装包 / 便携版 / APK](https://github.com/NaiHeeeee/repkg-gui/releases)** · [快速上手](#快速上手) · [双端能力](#双端能力) · [架构与引擎](#架构与引擎) · [设置与数据](#设置与数据) · [更新日志](./CHANGELOG.md) · [English](./README_en.md)

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-cn.webp">
    <img src="./assets/readme/library-light-cn.webp" width="600" alt="RePKG-GUI Windows 桌面端本地壁纸库，展示 Steam 创意工坊缩略图网格、搜索框、内容评级筛选与排序控件">
  </picture>&nbsp;&nbsp;<picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/android-dark-cn.webp">
    <img src="./assets/readme/android-light-cn.webp" width="195" alt="RePKG-GUI Android 客户端壁纸库，展示 1:1 场景封面网格、搜索栏与底部悬浮液态玻璃导航栏">
  </picture>
</p>

## 快速上手

### Windows（`x64`）

1. 前往 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases) 下载安装程序（`repkg-gui_*_x64-installer.exe`，支持「仅为我 / 为所有用户」安装与内置卸载）或便携版压缩包（`repkg-gui_*_x64.zip`）并启动。
2. 在 **本地壁纸** 页面选择已下载的创意工坊场景；若列表为空，可在 **设置 → Steam 创意工坊** 点击 **自动扫描**，或手动添加多个 Steam 库文件夹 / `steamapps/workshop/content/431960` 目录。
3. 点击壁纸卡片打开详情（或右键菜单快捷操作），选择 **开始提取** 导出素材，或选择 **导入壁纸编辑器** 直接生成可编辑项目。

### Android（`Android 12+` / `arm64-v8a`）

1. 前往 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases) 下载官方签名 APK（`repkg-gui_*_android-arm64-v8a.apk`）直接安装。
2. 在设置中添加包含 `.pkg` / `.mpkg` 的扫描目录，或在壁纸库右上角点击 `+` 批量导入；已 Root 设备（Magisk / KernelSU / APatch）可开启 **Root 模式**，通过受控 Root 服务直读 Wallpaper Engine 私有目录 `/data/user/0/io.wallpaperengine.weclient/files/downloads`，无需手动复制文件。
3. 点击壁纸卡片展开详情提取资源，完成后可直接打包 ZIP 一键分享。

> **手动解包本地文件（双端通用）**：切换到 **手动提取**，选择或拖入本地 `.pkg`、`.mpkg`、`.tex` 文件或文件夹（支持递归批量扫描），确认输出目录后点击 **开始提取** 即可直接解包与转码。

## 双端能力

| 维度 | Windows 桌面端 | Android 客户端 |
| --- | --- | --- |
| **壁纸来源** | 多 Steam 创意工坊目录自动扫描、本地文件与文件夹拖放 | 自定义扫描目录、导入托管库、可选 Root 零拷贝直读私有目录 |
| **浏览检索** | 名称 / ID 搜索、内容评级筛选、名称 / 日期排序、分页与一键复制 ID | 1:1 封面网格、标题 / 标签 / 文件名搜索、时间 / 名称 / 大小排序、跨目录 SHA-256 去重 |
| **专属能力** | 一键导入 Wallpaper Engine 编辑器、右键快捷菜单、完成后自动打开目录 | 前台服务后台解包与进度通知、一键打包 ZIP 分享、接收外部分享 Intent |
| **外观主题** | 暖纸浅色 / 深炭暗色、自定义图片或视频背景、不透明度与毛玻璃效果 | 暖陶默认 + 6 组精选预设 & 色相 / 饱和度 / HEX 自定义、液态玻璃底栏与悬浮通知胶囊 |
| **分发形态** | 自研安装器（`.exe`）与单文件便携版（`.zip`） | 官方签名 APK（`API 31+` / `arm64-v8a`） |

### 双端共享的提取与本地化选项

- **四模式文件过滤**：支持「全部」「仅媒体」「仅指定」「排除」互斥模式，自定义扩展名按 `.tex` 最终输出格式智能匹配。
- **纹理与工程控制**：支持跳过 `.tex` 转换、保留原始 `.tex`、生成 `.tex-json` 元数据，以及一并复制 `project.json` 与预览图。
- **输出组织与多语言**：支持按壁纸创建子目录（可选按壁纸标题命名）、不保留子文件夹、覆盖同名文件；双端均支持浅色 / 深色 / 跟随系统、4 种界面语言（简体中文、繁體中文、English、日本語）与内置更新检查。

## 架构与引擎

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/architecture-dark.svg">
  <img src="./assets/readme/architecture-light.svg" width="100%" alt="RePKG-GUI 架构图：.pkg、.mpkg、.tex 和 json 输入经由共享纯 Rust 引擎 repkg-core 解码，分别驱动 Windows（Tauri + Vue 3）与 Android（Jetpack Compose + JNI）客户端">
</picture>

桌面端与 Android 端通过本地 crate 与 JNI 共享同一套纯 Rust 引擎 `repkg-core`，内置 PKG / MPKG 解包、LZ4 解压以及 DXT1 / DXT1a / DXT3 / DXT5 / ETC2 / RGB888 纹理转码（导出 PNG / GIF / MP4），无需携带外部 `RePKG.exe` 或其他运行时依赖。

## 设置与数据

| 平台 | 项目 | 位置 / 说明 |
| --- | --- | --- |
| Windows | 设置文件 | `%APPDATA%\repkg-gui\settings.json`（首次启动自动迁移程序同目录旧版配置） |
| Windows | 自定义背景缓存 | `%APPDATA%\repkg-gui\backgrounds\` |
| Windows | 导入与重置 | **设置** 页顶部提供 **导入旧设置文件** 与 **恢复默认设置** |
| Android | 默认提取输出 | `Download/RePKG-GUI`（可在应用设置中更改） |
| Android | 导入托管目录 | `Download/RePKG-GUI/Library`（支持占用统计、重复校验、安全迁移与清空） |

<details>
<summary>从源码构建（Windows &amp; Android）</summary>

### Windows（桌面端）

准备 Rust stable、Node.js 22.12+、pnpm 以及 [Tauri 的 Windows 开发依赖](https://v2.tauri.app/start/prerequisites/#windows)：

```sh
git clone https://github.com/NaiHeeeee/repkg-gui.git
cd repkg-gui
pnpm install
pnpm tauri dev --config src-tauri/tauri-dev.conf.json
```

前端基于 Vue 3、TypeScript、Tailwind CSS 与 Vite。常用构建命令：

- `pnpm dev`：浏览器预览前端界面
- `pnpm run build:frontend`：类型检查并构建 `dist`
- `pnpm run tauri:build`：构建桌面应用
- `pnpm run build:installer`：构建独立安装程序

### Android（`arm64-v8a`）

准备 JDK 21、Android SDK 36、NDK `27.2.12479018`、Rust `aarch64-linux-android` 目标与 `cargo-ndk`，在 PowerShell 中运行：

```powershell
.\android\build-android.ps1 -SdkRoot "<Android SDK 路径>" -Jdk21Home "<JDK 21 路径>" -Variant debug
```

如需构建签名 Release APK，可配置 `android/keystore.properties`（或环境变量 `REPKG_ANDROID_KEYSTORE_*`）并传入 `-Variant release`。

</details>

## 许可证与致谢

本项目基于 [MIT 许可证](./LICENSE) 开源。

| 项目 | 用途 | 许可证 |
| --- | --- | --- |
| [notscuffed/repkg](https://github.com/notscuffed/repkg) | 内置纯 Rust 解包引擎 `repkg-core` 的源码参考 | MIT |
| [Tauri](https://tauri.app/) | Windows 桌面端与自研安装器应用框架 | MIT / Apache-2.0 |
| [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) | Android 端液态玻璃组件与交互动效参考 | Apache-2.0 |
| [topjohnwu/libsu](https://github.com/topjohnwu/libsu) | Android 端受控 Root 服务直读通道 | Apache-2.0 |

完整第三方开源声明见 [核心引擎声明](./src-tauri/crates/repkg-core/THIRD-PARTY-NOTICES.txt) 与 [Android 端声明](./android/THIRD_PARTY_NOTICES.md)。

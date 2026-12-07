<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/hero-motion-dark.gif">
    <img src="./assets/readme/hero-motion-light.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine 场景壁纸库与跨平台资源解包工具">
  </picture>
</h1>

在 Windows 与 Android 上浏览 Wallpaper Engine 场景壁纸、批量解包 `.pkg` / `.mpkg` / `.tex` 资源；由同一套纯 Rust 核心引擎驱动，无需外部 `RePKG.exe`，Windows 端还支持将场景一键导入壁纸编辑器继续创作。

<p>
  <a href="https://github.com/NaiHeeeee/repkg-gui/releases/latest"><img src="https://img.shields.io/github/v/release/NaiHeeeee/repkg-gui?style=flat-square&label=Release&color=C95B37" alt="Latest Release"></a>
  <a href="https://github.com/NaiHeeeee/repkg-gui/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/NaiHeeeee/repkg-gui/ci.yml?branch=main&style=flat-square&label=CI" alt="CI Status"></a>
  <img src="https://img.shields.io/badge/Platform-Windows%20x64%20%7C%20Android%2012%2B-47423B?style=flat-square" alt="Supported Platforms: Windows x64 and Android 12+">
  <a href="./LICENSE"><img src="https://img.shields.io/github/license/NaiHeeeee/repkg-gui?style=flat-square&label=License&color=6F6A61" alt="MIT License"></a>
</p>

**[下载安装包 / 便携版 / APK](https://github.com/NaiHeeeee/repkg-gui/releases/latest)** · [核心亮点](#核心亮点) · [快速上手](#快速上手) · [双端能力](#双端能力) · [更新与安全校验](#更新与安全校验) · [架构与引擎](#架构与引擎) · [常见问题](#常见问题) · [更新日志](./CHANGELOG.md) · [English](./README_en.md)

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-cn.webp">
    <img src="./assets/readme/library-light-cn.webp" width="600" alt="RePKG-GUI Windows 桌面端本地壁纸库，展示 Steam 创意工坊缩略图网格、搜索框、内容评级筛选与排序控件">
  </picture>&nbsp;&nbsp;<picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/android-dark-cn.webp">
    <img src="./assets/readme/android-light-cn.webp" width="195" alt="RePKG-GUI Android 客户端壁纸库，展示 1:1 场景封面网格、已解包角标、搜索栏与底部悬浮液态玻璃导航栏">
  </picture>
</p>

## 核心亮点

- **内置纯 Rust 引擎，开箱即用**：直接静态链接自研 `repkg-core`，完成 `.pkg` / `.mpkg` 解包、LZ4 解压与 `.tex` 转码（输出 PNG / GIF / MP4），无需配置外部 `RePKG.exe` 或额外运行时。
- **实时提取进度与安全中断**：Windows 端配备右下角实时进度浮卡、随时取消并自动清理临时回滚，以及系统任务栏进度条联动；Android 端支持前台服务后台解包与 **Android 16 原生 Live Updates 上岛**实时进度提示。
- **面向真实壁纸库的高效工作流**：支持多 Steam 创意工坊目录自动扫描、跨目录 SHA-256 指纹去重、壁纸「已解包」状态追踪与输出目录直达，以及桌面端一键导入 Wallpaper Engine 编辑器。
- **现代视觉与可信分发**：桌面端提供暖纸浅色 / 深炭暗色与自定义图/视频背景毛玻璃；Android 端配备液态玻璃控件、7 组主题配色与 **AMOLED 纯黑暗色模式**；双端均内置 **SHA-256 校验**应用内更新。

## 快速上手

### Windows（`x64`）

1. 前往 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases/latest) 按需下载以下任一版本：
   - **独立安装版（推荐）**：`repkg-gui_*_x64-installer.exe`，自研安装器支持「仅为我 / 为所有用户」安装、覆盖升级与内置卸载。
   - **单文件便携版**：`repkg-gui_*_x64.zip`，解压后直接运行 `repkg-gui.exe`，不写系统注册表。
2. 启动后进入 **本地壁纸** 查看已下载的创意工坊场景；若列表为空，请在 **设置 → Steam 创意工坊** 点击 **自动扫描**，或手动添加多个 Steam 库目录 / `steamapps/workshop/content/431960` 路径。
3. 点击壁纸卡片打开详情（或右键呼出快捷菜单），点击 **开始提取** 即可通过右下角实时进度卡与任务栏进度条跟踪解包（支持随时取消并干净回滚），或点击 **导入壁纸编辑器** 直接生成可编辑项目。

> **首次运行提示**：由于个人开源项目未购买商业代码签名证书，Windows SmartScreen 首次运行时可能会弹出保护提醒。核对文件来自本仓库官方 Releases 后，点击「更多信息 → 仍要运行」即可。

### Android（`Android 12+` / `arm64-v8a`）

1. 前往 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases/latest) 下载官方签名 APK（`repkg-gui_*_android-arm64-v8a.apk`）直接安装（首次安装需允许来源应用安装未知应用）。
2. 根据设备情况任选一种壁纸来源（可同时启用，应用会自动按 SHA-256 指纹跨目录去重）：
   - **普通目录扫描（免 Root）**：在 **设置 → 壁纸目录** 添加存放 `.pkg` / `.mpkg` 文件的文件夹，按系统提示授予目录访问权限（SAF）。
   - **导入托管库（免 Root）**：点击壁纸库右上角 `+` 批量挑选文件导入至 `Download/RePKG-GUI/Library`，导入时自动跳过重复包。
   - **Root 零拷贝直读（可选）**：已 Root 设备（Magisk / KernelSU / APatch）可在设置中开启 **Root 模式**，通过校验宿主 UID 的受控 Root 服务只读直连 `/data/user/0/io.wallpaperengine.weclient/files/downloads`，无需手动复制文件。
3. 点击壁纸卡片展开详情提取资源；授予通知权限后可在后台持续解包（Android 16 自动启用原生 Live Updates 实时上岛进度），完成后可直达输出目录或一键打包 ZIP 分享。

> **手动解包本地文件（双端通用）**：切换到 **手动提取**，选择或拖入任意本地 `.pkg`、`.mpkg`、`.tex` 文件或文件夹（支持递归批量扫描），确认输出目录后点击 **开始提取** 即可直接解包与转码。

## 双端能力

| 维度 | Windows 桌面端 | Android 客户端 |
| --- | --- | --- |
| **壁纸来源** | 多 Steam 创意工坊目录自动扫描、本地文件与文件夹拖放 | SAF 自定义扫描目录、导入托管库、可选 Root 零拷贝直读私有目录 |
| **浏览检索** | 名称 / ID 搜索、内容评级筛选、名称 / 日期排序、分页与一键复制 ID | 1:1 封面网格、已解包状态角标与目录直达、标题 / 标签 / 文件名搜索、时间 / 名称 / 大小排序、跨目录 SHA-256 去重 |
| **提取体验** | 右下角实时进度卡片、可取消并自动回滚临时文件、任务栏进度联动、完成后自动打开目录 | 前台服务后台解包、**Android 16 原生 Live Updates 上岛**、可中断取消、MediaScanner 刷新与一键打包 ZIP 分享 |
| **专属能力** | 一键导入 Wallpaper Engine 编辑器、右键快捷菜单 | 接收外部分享 Intent、Hero 容器变换详情页、托管库占用统计与安全迁移 |
| **外观主题** | 暖纸浅色 / 深炭暗色、自定义图片或视频背景、不透明度与毛玻璃效果 | 暖陶默认 + 6 组精选预设 & 色相 / 饱和度 / HEX 自定义、**AMOLED 纯黑暗色模式**、液态玻璃底栏与悬浮胶囊 |
| **分发与更新** | 自研安装器（`.exe`）与单文件便携版（`.zip`）、应用内校验更新 | 官方签名 APK（`API 31+` / `arm64-v8a`）、应用内校验更新 |

### 双端共享的提取与本地化选项

- **四模式文件过滤**：支持「全部」「仅媒体」「仅指定」「排除」互斥模式，自定义扩展名按 `.tex` 最终输出格式智能匹配。
- **纹理与工程控制**：独立开关跳过 `.tex` 转换、保留原始 `.tex`、生成 `.tex-json` 元数据，以及一并复制 `project.json` 与预览图。
- **输出组织与多语言**：支持按壁纸创建子目录（可选按壁纸标题命名）、扁平化输出不保留子目录、覆盖同名文件；双端均支持浅色 / 深色 / 跟随系统与 4 种界面语言（简体中文、繁體中文、English、日本語）。

## 更新与安全校验

- **应用内检测与 ETag 缓存**：双端默认支持轻量检查 GitHub Releases 最新版本（可在 **设置 → 关于** 中关闭自动检查），使用 ETag 条件请求避免冗余流量。
- **SHA-256 完整性校验**：通过应用内更新下载安装包或 APK 时，客户端会自动比对发布清单中的 SHA-256 摘要，校验失败会立即中止并清理缓存文件，不会执行安装。
- **安全安装交接**：Windows 安装版校验通过后自动拉起自研安装器执行无缝升级，便携版提供明确替换指引；Android 端通过系统 `FileProvider` 拉起原生安装器完成覆盖升级（需保留一致的官方签名）。
- **Root 模式边界**：仅在用户主动开启时启用，且 `RootService` 严格校验宿主应用 UID，仅对 Wallpaper Engine 下载目录执行只读流式传输，不会修改系统分区或目标源文件。

## 架构与引擎

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/architecture-dark.svg">
  <img src="./assets/readme/architecture-light.svg" width="100%" alt="RePKG-GUI 架构图：.pkg、.mpkg、.tex 和 json 输入经由共享纯 Rust 引擎 repkg-core 解码，分别驱动 Windows（Tauri + Vue 3，支持实时进度与编辑器导入）与 Android（Jetpack Compose + JNI，支持 Live Updates、Root 直读与 ZIP 分享）客户端">
</picture>

桌面端与 Android 端分别通过本地 Rust crate 与 JNI 静态复用同一套纯 Rust 引擎 `repkg-core`，内置 PKG / MPKG 解包、LZ4 解压以及 DXT1 / DXT1a / DXT3 / DXT5 / ETC2 / RGB888 纹理转码（导出 PNG / GIF / MP4），确保双端解析行为一致且零外部运行时依赖。

## 设置与数据

| 平台 | 项目 | 位置 / 说明 |
| --- | --- | --- |
| Windows | 设置文件 | `%APPDATA%\repkg-gui\settings.json`（首次启动自动迁移程序同目录旧版配置） |
| Windows | 自定义背景缓存 | `%APPDATA%\repkg-gui\backgrounds\` |
| Windows | 导入与重置 | **设置** 页顶部提供 **导入旧设置文件** 与 **恢复默认设置** |
| Android | 默认提取输出 | `Download/RePKG-GUI`（可在应用设置中更改） |
| Android | 导入托管目录 | `Download/RePKG-GUI/Library`（支持占用统计、重复校验、安全迁移与清空） |

## 常见问题

**1. 还需要单独下载 `RePKG.exe` 吗？**
不需要。从 v1.0.0 起项目已内置纯 Rust 重写的 `repkg-core` 引擎，Windows 与 Android 均开箱即用。

**2. Windows 端打开后看不到已订阅的创意工坊壁纸怎么办？**
请确认 Wallpaper Engine 已将壁纸下载到本地（仅订阅未下载不会产生 `.pkg` 文件），然后在 **设置 → Steam 创意工坊** 点击 **自动扫描**；如果 Steam 库安装在非默认盘符，直接手动添加对应的 `steamapps\workshop\content\431960` 目录即可。

**3. Android 端必须 Root 才能使用吗？**
不需要。未 Root 设备完全可以通过 **普通目录扫描（SAF）**、壁纸库右上角 **`+` 导入**、**手动提取** 或外部应用分享来解包；Root 模式仅用于免复制直读 Wallpaper Engine 私有下载目录。

**4. 为什么部分 `.tex` 文件导出成了 GIF 或 MP4，或者我想保留原始 `.tex`？**
Wallpaper Engine 的动态纹理或内嵌视频容器会按实际编码自动转码为 PNG、GIF 或 MP4。如需保留源文件或查看纹理元数据，可在 **提取设置** 中开启「保留原始 `.tex`」或「生成 `.tex-json`」。

**5. 提取中途可以取消吗？会产生残缺文件吗？**
可以随时取消。Windows 端采用临时暂存目录策略，取消后会自动回滚清理未完成的输出；Android 端取消后会安全停止后台前台服务并保留已完整落盘的文件。

## 从源码构建

### Windows（桌面端）

准备 Rust stable、Node.js 22.12+、pnpm 以及 [Tauri 的 Windows 开发依赖](https://v2.tauri.app/start/prerequisites/#windows)：

```sh
git clone https://github.com/NaiHeeeee/repkg-gui.git
cd repkg-gui
pnpm install
pnpm tauri dev --config src-tauri/tauri-dev.conf.json
```

前端基于 Vue 3、TypeScript、Tailwind CSS v4 与 Vite。常用命令：

- `pnpm dev`：浏览器预览前端界面
- `pnpm run build:frontend`：类型检查并构建 `dist`
- `pnpm run tauri:build`：构建桌面应用
- `pnpm run build:installer`：构建独立安装程序

### Android（`arm64-v8a`）

准备 JDK 21、Android SDK 37（`build-tools;37.0.0`）、NDK `27.2.12479018`、Gradle 9.3.1（Wrapper 自动拉取）、Rust `aarch64-linux-android` 目标与 `cargo-ndk`，在 PowerShell 中运行：

```powershell
.\android\build-android.ps1 -SdkRoot "<Android SDK 路径>" -Jdk21Home "<JDK 21 路径>" -Variant debug
```

如需构建签名 Release APK，可配置 `android/keystore.properties`（或环境变量 `REPKG_ANDROID_KEYSTORE_*`）并传入 `-Variant release`。

## 许可证与致谢

本项目基于 [MIT 许可证](./LICENSE) 开源。

| 项目 | 用途 | 许可证 |
| --- | --- | --- |
| [notscuffed/repkg](https://github.com/notscuffed/repkg) | 内置纯 Rust 解包引擎 `repkg-core` 的源码参考 | MIT |
| [Tauri](https://tauri.app/) | Windows 桌面端与自研安装器应用框架 | MIT / Apache-2.0 |
| [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) | Android 端液态玻璃组件与交互动效参考 | Apache-2.0 |
| [topjohnwu/libsu](https://github.com/topjohnwu/libsu) | Android 端受控 Root 服务直读通道 | Apache-2.0 |

完整第三方开源声明见 [核心引擎声明](./src-tauri/crates/repkg-core/THIRD-PARTY-NOTICES.txt) 与 [Android 端声明](./android/THIRD_PARTY_NOTICES.md)。

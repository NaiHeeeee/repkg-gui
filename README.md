<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/hero-motion-dark.gif">
    <img src="./assets/readme/hero-motion-light.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine 场景壁纸库与跨平台资源解包工具">
  </picture>
</h1>

<p align="center">
  <a href="https://github.com/NaiHeeeee/repkg-gui/releases/latest"><img src="https://img.shields.io/github/v/release/NaiHeeeee/repkg-gui?style=flat-square&label=Release&color=C95B37" alt="Latest Release"></a>
  <a href="https://github.com/NaiHeeeee/repkg-gui/releases"><img src="https://img.shields.io/github/downloads/NaiHeeeee/repkg-gui/total?style=flat-square&label=Downloads&color=4E6E5D" alt="Total Downloads"></a>
  <a href="https://github.com/NaiHeeeee/repkg-gui/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/NaiHeeeee/repkg-gui/ci.yml?branch=main&style=flat-square&label=CI" alt="CI Status"></a>
  <img src="https://img.shields.io/badge/Platform-Windows%20x64%20%7C%20Android%2012%2B-47423B?style=flat-square" alt="Supported Platforms: Windows x64 and Android 12+">
  <a href="./LICENSE"><img src="https://img.shields.io/github/license/NaiHeeeee/repkg-gui?style=flat-square&label=License&color=6F6A61" alt="MIT License"></a>
</p>

<p align="center"><strong>简体中文</strong> · <a href="./README_en.md">English</a></p>

<p align="center">在 Windows 与 Android 上浏览 Wallpaper Engine 壁纸、批量解包与打包 <code>.pkg</code> / <code>.mpkg</code> / <code>.tex</code> 资源并分析工程素材；由同一套纯 Rust 核心引擎驱动，无需外部 <code>RePKG.exe</code>，Windows 端还支持动态壁纸背景以及将场景一键导入壁纸编辑器继续创作。</p>

<p align="center"><strong><a href="https://github.com/NaiHeeeee/repkg-gui/releases/latest">下载安装包 / 便携版 / APK</a></strong> · <a href="./CHANGELOG.md">更新日志</a></p>

<p align="center"><a href="#核心亮点">核心亮点</a> · <a href="#快速上手">快速上手</a> · <a href="#双端能力">双端能力</a> · <a href="#更新与安全校验">更新与安全校验</a> · <a href="#架构与引擎">架构与引擎</a> · <a href="#常见问题">常见问题</a></p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-cn.webp">
    <img src="./assets/readme/library-light-cn.webp" width="600" alt="RePKG-GUI Windows 桌面端本地壁纸库，展示悬浮图标侧栏、5×3 创意工坊缩略图网格及对齐的双排搜索、收藏、标签、内容评级与排序工具栏">
  </picture>&nbsp;&nbsp;<picture>
    <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/android-dark-cn.webp">
    <img src="./assets/readme/android-light-cn.webp" width="201" alt="RePKG-GUI Android 客户端壁纸库，展示 1:1 场景封面网格、已解包角标、搜索栏与底部悬浮液态玻璃导航栏">
  </picture>
</p>

## 核心亮点

- **内置纯 Rust 引擎，开箱即用**：直接静态链接自研 `repkg-core`，完成 `.pkg` / `.mpkg` 解包、打包校验、LZ4 解压与 `.tex` 转码（输出 PNG / GIF / MP4），无需配置外部 `RePKG.exe` 或额外运行时。
- **实时进度、任务中心与安全取消**：双端内置 **任务中心** 记录提取、打包与导入任务进度历史并支持失败重试；Windows 端提供实时进度浮卡、任务栏联动和取消回滚；Android 端统一通过前台服务处理提取与导入，并提供可取消的悬浮进度胶囊和 **Android 16 原生 Live Updates 上岛**通知。
- **面向真实壁纸库的高效工作流**：支持多 Steam 创意工坊与本地 `myprojects` 项目扫描、Android 跨目录 SHA-256 指纹去重，双端均支持 **收藏分组、标签筛选、最近使用**、持久化元数据与高分辨率封面缩略图缓存、「已解包」状态追踪与输出目录直达，桌面端还支持一键导入 Wallpaper Engine 编辑器。
- **双端打包与工程资源分析**：Windows（宽屏双栏工作台与目录体检卡）与 Android 均支持图片 / GIF / MP4 批量封装为 TEX（含参数预设与输出冲突策略）、目录打包为 PKG / MPKG、包完整性校验、包内资源替换重打包，以及 **资源分析**（纹理分辨率、显存估算、依赖关系图、按类型/目录体积分布与未使用素材检测）。
- **现代视觉与可信分发**：桌面端提供暖纸浅色 / 深炭暗色、Windows 11 原生窗口材质（Mica / Acrylic / Mica Alt）、分层毛玻璃、自定义图片 / 视频 / TEX / 网页及动态场景背景（含音量控制、三档性能预设与全屏壁纸模式）；Android 端采用 Material 3 HCT 色彩引擎、液态玻璃控件、8 组精选预设和 **AMOLED 纯黑暗色模式**；双端均内置 **SHA-256 校验**应用内更新。

## 快速上手

### Windows（`x64`）

1. 前往 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases/latest) 按需下载以下任一版本：
   - **独立安装版（推荐）**：`repkg-gui_*_x64-installer.exe`，自研安装器支持「仅为我 / 为所有用户」安装、覆盖升级与内置卸载。
   - **单文件便携版**：`repkg-gui_*_x64.zip`，解压后直接运行 `repkg-gui.exe`，不写系统注册表。
2. 启动后进入 **本地壁纸** 查看已下载的创意工坊壁纸及 Wallpaper Engine 的 `projects/myprojects` 本地项目，默认显示场景类壁纸；设置中会列出发现的 `myprojects` 路径。可切换视频、网页或全部类型，Asset 类型资源包自动隐藏。若列表为空，请在 **设置 → Steam 创意工坊** 点击 **自动扫描**，或手动添加多个 Steam 库目录 / `steamapps/workshop/content/431960` 路径。
3. 点击壁纸卡片打开详情（或右键呼出快捷菜单），查看作者、分类、标签、大小等信息；支持场景包提取、包内资源预览及导入壁纸编辑器。开启 **多选** 可批量提取场景包，进度卡与任务栏实时显示任务状态。

> **首次运行提示**：由于个人开源项目未购买商业代码签名证书，Windows SmartScreen 首次运行时可能会弹出保护提醒。核对文件来自本仓库官方 Releases 后，点击「更多信息 → 仍要运行」即可。

### Android（`Android 12+` / `arm64-v8a`）

1. 前往 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases/latest) 下载官方签名 APK（`repkg-gui_*_android-arm64-v8a.apk`）直接安装（首次安装需允许来源应用安装未知应用）。
2. 根据设备情况任选一种壁纸来源（可同时启用，应用会自动按 SHA-256 指纹跨目录去重）：
   - **普通目录扫描（免 Root）**：在 **设置 → 壁纸目录** 添加存放 `.pkg` / `.mpkg` / `.tex` 文件的文件夹，按系统提示授予访问权限。
   - **导入托管库（免 Root）**：点击壁纸库右上角 `+` 批量挑选文件，或在壁纸详情导入单张、长按多选后批量导入。托管目录可自定义，默认为 `Download/RePKG-GUI/Library`。导入会自动去重，从壁纸库导入包时可将标题、标签等保存为旁置元数据。
   - **Root 零拷贝直读（可选）**：已 Root 设备（Magisk / KernelSU / APatch）可在设置中开启 **Root 模式**，通过校验宿主 UID 的受控 Root 服务默认只读直连 `/data/user/0/io.wallpaperengine.weclient/files/downloads`，无需手动复制文件。
3. 点击壁纸卡片展开详情提取资源；授予通知权限后可在后台查看解包进度，完成后可直达输出目录或一键打包 ZIP 分享。

> **手动解包本地文件（双端通用）**：切换到 **手动提取**，选择或拖入任意本地 `.pkg`、`.mpkg`、`.tex` 文件或文件夹（支持递归批量扫描），确认输出目录后点击 **开始提取** 即可直接解包与转码。

## 双端能力

| 维度 | Windows 桌面端 | Android 客户端 |
| --- | --- | --- |
| **壁纸来源** | 多 Steam 创意工坊与 `projects/myprojects` 扫描、自动隐藏 Asset 类型、本地文件与文件夹拖放 | SAF 自定义扫描目录、导入托管库、可选 Root 零拷贝直读私有目录 |
| **浏览检索** | 名称 / ID 搜索、收藏分组 / 最近使用 / 标签筛选、内容评级与场景 / 视频 / 网页类型过滤、名称 / 日期 / 体积排序、高分辨率封面缩放压缩与持久化元数据缓存、已提取状态与输出直达 | 1:1 封面网格、已解包状态角标与目录直达、收藏分组 / 最近使用 / 标签筛选、标题 / 标签 / 文件名搜索、时间 / 名称 / 大小排序、跨目录 SHA-256 去重、持久化元数据与大图缩略图缓存、直接扫描展示 `.tex` 的分辨率与格式（自动排除提取输出目录内的 `.tex` 产物） |
| **提取与分析** | 多选批量提取、包内资源预览与选择性导出、**工程资源分析**（纹理分辨率、显存估算、依赖图、体积分布、未使用素材）、**任务中心**进度历史与重试、手动提取队列缩略图（含大体积视频 TEX）、进度浮卡与任务栏联动、取消回滚 | 多选批量提取、包内资源预览、选择性导出与分享、**工程资源分析**、**任务中心**进度历史与重试、手动提取队列缩略图、前台服务后台解包、可取消、MediaScanner 刷新与 ZIP 分享 |
| **打包与专属能力** | 宽屏双栏打包工作台（TEX 批量打包预设与冲突策略、目录体检卡与 PKG / MPKG 打包、完整性校验、包内素材替换重打包）、一键导入 Wallpaper Engine 编辑器、右键快捷菜单 | 完整打包工具（媒体转 TEX、目录打包 PKG / MPKG、完整性校验与包内素材替换重打包）、接收外部分享 Intent、预测性返回（Predictive Back）手势过渡、全应用可打断弹簧动画（含壁纸详情多卡并发切换）、托管库占用统计与安全迁移 |
| **外观主题** | 暖纸浅色 / 深炭暗色 / 实时跟随系统、Windows 11 原生窗口材质（Mica / Acrylic / Mica Alt）与毛玻璃强度调节、自定义图片 / 视频 / TEX / 网页及 PKG / MPKG 场景背景、壁纸声音开关与音量滑块（默认静音）、动态场景性能档位与实时渲染监测 | 独立外观设置子页、Material 3 HCT、「跟随壁纸」动态取色（Material You）、8 组精选预设、内联 2D 饱和度 / 明度实时取色板与 HEX 输入、**AMOLED 纯黑暗色模式** |
| **分发与更新** | 自研安装器（`.exe`）与单文件便携版（`.zip`）、应用内校验更新 | 官方签名 APK（`API 31+` / `arm64-v8a`）、应用内校验更新 |

### 双端共享的提取与本地化选项

- **四模式文件过滤**：支持「全部」「仅媒体」「仅指定」「排除」互斥模式，自定义扩展名按 `.tex` 最终输出格式智能匹配。
- **纹理与工程控制**：独立开关跳过 `.tex` 转换、保留原始 `.tex`、生成 `.tex-json` 元数据，以及一并复制 `project.json` 与预览图。
- **输出组织与多语言**：支持按壁纸创建子目录（可选按壁纸标题命名）、扁平化输出不保留子目录、覆盖同名文件；双端均支持浅色 / 深色 / 跟随系统与 4 种界面语言（简体中文、繁體中文、English、日本語）。

### Windows 壁纸背景

在壁纸详情或右键菜单选择 **设为背景**，也可在设置中直接选择本地图片、视频、TEX 或 PKG / MPKG。支持场景、视频和网页壁纸，并提供当前背景及待应用背景预览。背景声音默认关闭，可在设置中开启并调节独立音量滑块。

- **纯净主体与性能控制**：固定隐藏文字、时钟、作者提示、鼠标特效与频谱等音乐组件，关闭 SceneScript；提供 **30 / 60 FPS** 帧率上限、**省电 / 均衡 / 高画质**三档性能预设、窗口失焦自动暂停与实时渲染监测，内置 [WebWallGL](https://github.com/oneincase/webwallgl) 渲染器并在全档位保留原生清晰度，同时支持流式加载内嵌 MP4 纹理与复杂场景自动兼容降级。
- **网页壁纸**：通过 WebView2 加载本地网页及其资源，根据屏幕像素选择支持的模型纹理分辨率，减少高分辨率 Spine 网页壁纸的加载压力，并保留项目定义的帧率与音量控制。
- **超大封面与视频纹理**：读取 `project.json` 声明的预览图，高分辨率封面自动等比例缩放压缩并持久化缓存缩略图（保留原文件不变）；视频 TEX 支持流式预览与直接设为背景。
- **源文件与静态回退**：动态场景会按需读取原 `.pkg` / `.mpkg`，请保留源文件；若场景依赖脚本动画或显示异常，可在候选列表中选择分层合成的静态图（`scene.png`）或其他独立素材。

### 打包工作台与资源分析（双端支持）

1. 在 Windows 侧栏打开 **打包工具**（宽屏双栏工作台）或在 Android 切换至 **打包** 页，选择 **媒体转 TEX** 或 **目录打包**。
2. 媒体打包支持 PNG、JPG、WebP、BMP、GIF、MP4 文件和文件夹，内置参数预设（RGBA 无损压缩 / RGBA 原始像素 / RGB 无 Alpha 压缩 / 自定义）、LZ4 压缩、GIF 首帧模式及输出冲突策略（覆盖 / 跳过 / 自动重命名），并提供体积统计。静态图片支持原始像素编码，目前不支持 DXT / BCn 压缩编码。
3. 目录打包支持 PKG（`PKGV0005`）和 MPKG（`PKGM0019`），选择工程目录后可通过目录体检卡检查文件数量、总体积及 `project.json`，再指定输出文件（目录总体积须低于 2 GiB）；支持对已生成的包执行 **完整性校验**。
4. 在任意场景包的 **包内资源浏览器** 中，既可切换至 **资源分析** 查看纹理分辨率、预估显存、资源依赖关系、按类型/目录的体积分布及未使用素材，也可直接替换素材并重打包另存为新包。所有打包任务均同步记录在 **任务中心**，支持进度查看与取消。

## 更新与安全校验

- **应用内检测与 ETag 缓存**：双端默认支持轻量检查 GitHub Releases 最新版本（可在 **设置 → 关于** 中关闭自动检查），使用 ETag 条件请求避免冗余流量。
- **SHA-256 完整性校验**：通过应用内更新下载安装包或 APK 时，客户端会自动比对发布清单中的 SHA-256 摘要，校验失败会立即中止并清理缓存文件，不会执行安装。
- **安全安装交接**：Windows 安装版校验通过后自动拉起自研安装器执行无缝升级，便携版提供明确替换指引；Android 端通过系统 `FileProvider` 拉起原生安装器完成覆盖升级（需保留一致的官方签名）。
- **Root 模式与导入删源**：`RootService` 校验宿主应用 UID。Root 模式需手动开启，默认以只读方式流式读取 Wallpaper Engine 下载目录。「导入后删除原文件」默认关闭。用户主动开启并二次确认后，应用会先对目标文件和目录执行 `fsync` 落盘，再用实际读取的文件描述符（FD）所记录的身份校验原文件，仅删除已成功导入的原壁纸文件。

## 架构与引擎

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/architecture-dark.svg">
  <img src="./assets/readme/architecture-light.svg" width="100%" alt="RePKG-GUI 架构图：.pkg、.mpkg、.tex 和 json 输入经由共享纯 Rust 引擎 repkg-core 解码，分别驱动 Windows（Tauri + Vue 3，支持实时进度与编辑器导入）与 Android（Jetpack Compose + JNI，支持 Live Updates、Root 直读与 ZIP 分享）客户端">
</picture>

桌面端与 Android 端分别通过本地 Rust crate 与 JNI 静态复用同一套纯 Rust 引擎 `repkg-core`，内置 PKG / MPKG 解包、LZ4 解压以及 DXT1 / DXT1a / DXT3 / DXT5 / ETC2 / RGB888 纹理转码（导出 PNG / GIF / MP4），确保双端解析行为一致且零外部运行时依赖。缩略图通过零拷贝 `SectionReader` 定位所需 mipmap，支持 WebP 解码。智能选图结合 `scene.json` 的主材质通道与 TEX 头部识别，优先选用主图，降低深度图、遮罩等辅助贴图的排序；桌面端动态场景则由 `repkg-core` 负责场景净化、分层静态合成与流式视频贴图分发，并交由内置 [WebWallGL](https://github.com/oneincase/webwallgl) 实时渲染。

## 设置与数据

| 平台 | 项目 | 位置 / 说明 |
| --- | --- | --- |
| Windows | 设置文件 | `%APPDATA%\repkg-gui\settings.json`（首次启动自动迁移程序同目录旧版配置） |
| Windows | 已提取记录 | `%APPDATA%\repkg-gui\extracted-index.json` |
| Windows | 自定义背景缓存 | `%APPDATA%\repkg-gui\backgrounds\` |
| Windows | 导入与重置 | **设置** 页顶部提供 **导入旧设置文件** 与 **恢复默认设置** |
| Android | 默认提取输出 | `Download/RePKG-GUI`（可在应用设置中更改） |
| Android | 导入托管目录 | `Download/RePKG-GUI/Library`（支持占用统计、重复校验、安全迁移与清空） |

## 常见问题

**1. 还需要单独下载 `RePKG.exe` 吗？**
不需要。从 v1.0.0 起项目已内置纯 Rust 重写的 `repkg-core` 引擎，Windows 与 Android 均开箱即用。

**2. Windows 端打开后看不到已订阅的创意工坊壁纸怎么办？**
请确认 Wallpaper Engine 已将壁纸下载到本地（仅订阅未下载不会产生本地壁纸文件），然后在 **设置 → Steam 创意工坊** 点击 **自动扫描**；如果 Steam 库安装在非默认盘符，直接手动添加对应的 `steamapps\workshop\content\431960` 目录即可。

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
| [oneincase/webwallgl](https://github.com/oneincase/webwallgl) | Windows 端动态场景壁纸 WebGL2 渲染引擎 | MIT |
| [Tauri](https://tauri.app/) | Windows 桌面端与自研安装器应用框架 | MIT / Apache-2.0 |
| [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) | Android 端液态玻璃组件与交互动效参考 | Apache-2.0 |
| [topjohnwu/libsu](https://github.com/topjohnwu/libsu) | Android 端受控 Root 服务直读通道 | Apache-2.0 |

完整第三方开源声明见 [核心引擎声明](./src-tauri/crates/repkg-core/THIRD-PARTY-NOTICES.txt)、[WebWallGL 许可证](./src/public/WebWallGL-LICENSE.txt) 与 [Android 端声明](./android/THIRD_PARTY_NOTICES.md)。

# 更新日志 (Changelog)

[English](./CHANGELOG_en.md)

本文件记录 **RePKG-GUI** 的主要版本变更，格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [1.4.1] - 2026-12-09

### 新增 · 跨端预览引擎升级与 Android 托管导入工作流
- **桌面端与 Android 手动提取缩略图预览**：
  - 桌面端手动提取队列新增 `.pkg` / `.mpkg` / `.tex` 实时缩略图预览（`render_extract_preview`），支持嵌入式图片、动图与视频帧。
  - 共享核心 `repkg-core` 升级零拷贝 `SectionReader` mipmap 预览管线，新增 WebP 解码支持，并结合 `scene.json` 主材质通道与 `.tex` 头部识别实现智能封面选图（自动降级 `R8` / `RG88` 深度图、遮罩与效果贴图，支持 Top-3 候选有序回退）；Android 壁纸库现支持直接扫描 `.tex` 文件（自动排除提取输出目录产物）并展示分辨率与格式信息，支持内嵌 MP4 首帧缩略图。
- **Android 壁纸库导入托管存储与可选删源**：
  - 支持在壁纸详情页单张导入或壁纸库长按多选批量导入至自定义托管存储（支持标题安全文件名、SHA-256 去重、Root IPC `openPackage` 零拷贝读取与旁置元数据保留）。
  - 新增统一 `LibraryImportForegroundService` 前台服务与可取消悬浮进度胶囊，并将 **Android 16 原生 Live Updates 上岛通知** 扩展至提取与导入两类任务、在前台与后台统一展示。
  - 托管目录设置新增「导入后删除原文件」选项（默认关闭，执行前二次确认）；删源前先对目标文件与目标目录执行 `fsync` 落盘，并基于实际读取文件描述符（FD）身份执行普通与 Root/JNI 防 TOCTOU 校验后删除。
- **Android Material 3 HCT 主题引擎与动效体验**：
  - 重构纯 Kotlin Material 3 HCT 色彩引擎，支持「跟随壁纸」动态取色（Material You）、8 组精选预设（新增钴蓝、紫罗兰）、内联 2D 饱和度/明度实时取色板与 HEX 输入、独立「外观与主题」设置子页与全局三色视觉层次。
  - 新增应用内预测性返回（Predictive Back）手势过渡，并全面优化可打断弹簧物理动画与壁纸详情多卡并发切换体验。

### 变更与修复 · 应用内更新、文档与发布体验
- **双端应用内更新下载与更新日志渲染修复**：修复 Windows 与 Android 资产 URL 校验对仓库所有者大小写敏感导致无法应用内直接下载更新的问题；彻底清除更新内容中的 HTML 展示标签与下载模板残留，并为双端更新弹窗新增原生安全 Markdown 解析渲染。
- **双语 README 与发布模板优化**：修复双主题 Hero GIF 四角透明索引异常；在 README 顶部新增全版本下载总量徽章并重构 Hero 下方居中头部排版；将 GitHub Releases 下载统计徽章容器调整为左对齐。

---

## [1.3.0] - 2026-12-07

### 新增 · 双端应用内更新与提取进度体验
- **双端应用内更新与安全安装（Windows + Android）**：
  - 重构多平台检查更新引擎，统一支持 `vX.Y.Z` 与 `<platform>-vX.Y.Z` 分端标签解析、平台与架构产物严格校验、GitHub Releases ETag 缓存复用与限流时的安全 HEAD 回退。
  - 新增应用内下载更新包、实时进度显示、可取消下载、`SHA256SUMS.txt` SHA-256 完整性校验与一键安全安装（Windows 同时支持安装版与便携版更新，Android 支持 FileProvider 调起系统安装器）。
- **Windows 实时提取进度与任务栏联动**：为桌面端新增实时提取进度卡片，支持单/多文件平滑百分比计算、可中断取消提取，并与 Windows 任务栏进度条联动。
- **Android 16 原生 Live Updates 上岛与 AMOLED 纯黑模式**：
  - 升级至 Android SDK 37，接入 Android 16 原生 Live Updates 实时进度通知上岛与平滑提取进度动画。
  - 优化主题设置抽屉布局与预设色盘，新增 AMOLED 纯黑暗色模式并统一壁纸库已解包角标主题色。
- **Android 解包记录追踪与 iOS 风格组件重构**：新增 `ExtractedWallpaperStore` 原子持久化索引（支持源包指纹追踪、损坏快照自愈与目录状态区分）及加固的外部存储目录直达；重构设置页与子页 iOS 风格分组组件并优化浅色对比度与交互细节。

### 变更与优化 · 排序体验、发布工程与文档
- **双端壁纸库自然排序与偏好持久化**：桌面端与 Android 端统一接入本地化 `Collator` 自然数字排序、稳定多级兜底与排序偏好持久化，刷新不再重置排序与分级筛选。
- **多平台 CI 与版本发布链路升级**：整合统一多平台发布工作流（`release.yml`），自动生成 `SHA256SUMS.txt` 与按平台过滤的下载表格；新增按变更路径触发的日常 `ci.yml`；移除安装器 UI 静态版本号硬编码，升级本地版本发布向导与 CI 统一校验门禁（覆盖 `Cargo.lock` 一致性、Android `versionCode` 严格递增与更新日志存在性）。
- **双语 README 视觉升级**：重塑中英文 README 排版，升级深/浅双主题 Hero 动图、双端架构图与新版无状态栏手机截图。

---

## [1.2.0] - 2026-12-06

### 新增 · Android 原生客户端 (`arm64-v8a`)
- **原生客户端与 Rust 共享引擎**：新增基于 Kotlin + Jetpack Compose 的 Android 原生应用（`com.naihe.repkggui`，支持 Android 12+ / `arm64-v8a`），通过独立 JNI crate `android/rust-jni` 静态复用桌面端 `repkg-core` Rust 解包与 TEX 转码引擎。
- **壁纸库与详情体验**：
  - 1:1 沉浸式封面双列网格、固定单行顶栏与下拉刷新，支持按修改时间 / 名称 / 文件大小（升序与降序）及年龄分级筛选。
  - 跨目录毫秒级内容指纹去重（基于文件长度与首/中/尾分片 SHA-256），自动合并普通目录、托管目录与 Root 目录中的重复壁纸包。
  - 点击壁纸卡片按卡片原位坐标展开/缩回的 Hero 容器变换详情页，配备左上角液态玻璃返回按钮、默认 3 行可折叠壁纸描述与底部悬浮液态玻璃提取按钮。
- **Root 零拷贝通道**：集成 `topjohnwu/libsu` `RootService`，支持零拷贝扫描与解包 `/data/user/0/io.wallpaperengine.weclient/files/downloads/` 等系统受限目录；首次启动自动展示可持久化关闭的 Root 引导卡片；Binder 服务端校验宿主应用 UID，大负载采用流式管道传输，缩略图由应用进程原子缓存。
- **手动提取与 ZIP 分享**：
  - 支持系统文件选择器零拷贝直读本地 `.pkg` / `.mpkg` / `.tex`、文件夹递归扫描与外部分享 Intent 接收。
  - 基于 Android 15 `dataSync` 前台服务执行后台提取（含实时进度通知、`onTimeout` 超时退出处理、可中断取消并保留已落盘结果、MediaScanner 媒体库刷新），完成后一键打包独立 ZIP 压缩包分享。
- **导入托管存储**：支持壁纸库右上角 `+` 原子导入 `.pkg` / `.mpkg` 并进行单趟流式 SHA-256 重复校验（跨目录与同批次去重）；设置页精简展示占用摘要，面板内支持打开目录、二次确认清空、恢复默认与切换目录时可选安全迁移。
- **主题配色、液态玻璃与多语言**：
  - 沿用桌面端「暖陶土」浅/深色默认主题，并支持 7 组精选预设色与自定义主题色（色相、饱和度与 `#RRGGBB` 输入，自动保证文字对比度 ≥ 4.6:1）。
  - 基于 `Kyant0/AndroidLiquidGlass` 实现底部悬浮液态玻璃导航栏、顶部悬浮液态玻璃应用内通知胶囊与液态玻璃筛选/操作控件。
  - 支持简体中文、繁體中文、English、日本語；内置 GitHub 版本更新检查与「关于」页，并在 APK 内完整打包 `assets/licenses/` 第三方开源许可。
- **Android 构建与发布工作流**：新增 `.github/workflows/release-android.yml`（支持随 `vX.Y.Z` 同步发版、`android-vX.Y.Z` 独立热更与 `workflow_dispatch` 手动演练），覆盖 Rust JNI 单测、交叉编译、Android Debug/Release 单测、R8 混淆与 V3 正式签名校验；提供本地构建脚本 `android/build-android.ps1`。

### 变更 · 核心引擎 (`repkg-core`) 与视觉文档
- 保持桌面端现有公开 API 与行为完全兼容，新增 `extract_file_with_hooks`（条目级进度回调与分块复制取消检查）、`inspect_package_summary`、`read_package_entry_by_name` 与 `extract_package_entry_to_file`。
- 在移动端发布层新增 Unix `openat` / `O_NOFOLLOW` 无符号链接穿越保护与同目录临时文件原子替换机制。
- 统一升级 Windows 桌面端、自研安装器与 Android 客户端的新版应用图标，新增中英文 `CHANGELOG` 并在 GitHub Release 工作流自动提取双语发布说明；更新中英文 `README` 与双端浅/深色截图。

---

## [1.1.0] - 2026-12-06

### 新增
- 手动提取新增安卓 `.mpkg` 支持、拖入文件夹递归批量扫描，以及独立 `.mpkg` 内嵌 `project.json` 与预览图的自动读取和来源隔离。
- `repkg-core` 引擎新增移动端 `ETC2_RGB8` / `ETC2_RGBA8`、`RGB888` 与 `DXT1a` 解码、`TEXB0004` 写入和后端 `pack` 打包 API；放宽未压缩视频 >250 MB 载荷上限与 4096 字节长路径支持。

### 变更与修复
- 修复降采样及混合轴纹理裁剪缩放的填充色污染问题。
- 精简设置持久化字段，统一仅写入 `workshop-paths` 并在合并写入时自动清理存量冗余 `workshop-path`，同时保留旧配置的只读迁移与导入兼容。
- 加固自研安装程序：优先校验真实目标目录及 PE 文件版本号，支持 HKCU/HKLM 双作用域识别与切目录实时刷新提示（区分升级/修复/降级）；升级与卸载改用 Win32 按安装目录精准关闭旧版 `repkg-gui.exe` 与旧大版本 `bin\RePKG.exe`，并为文件发布与清理增加瞬态锁重试。
- 优化 GitHub Release 工作流并行构建加速与发布前校验。

---

## [1.0.0] - 2026-12-05

### 新增
- 使用纯 Rust 基于 `notscuffed/repkg` (MIT) 源码完整重写解包与纹理转换引擎（支持 PKG/TEX 读写、LZ4、DXT1/3/5、PNG/GIF/MP4 导出、`.tex-json` 生成与元数据查询），彻底移除外部 `RePKG.exe` 与子进程依赖。
- 全面升级提取设置与手动提取：新增 4 选 1 互斥文件过滤模式（支持按 TEX 最终输出扩展名智能匹配）、原始 `.tex` 与 `.tex-json` 保留子开关、复制工程文件（`project.json` 与预览图）、按壁纸标题命名文件夹，以及手动提取直接转换独立 `.tex` 文件。
- 设置页新增带二次确认的「恢复默认设置」。

### 变更与修复
- 优化双形态打包：便携版保持单文件静态 EXE，安装版拆分为 `repkg-gui.exe` + `lib/repkg_core.dll` + 许可文档并采用压缩载荷与 SHA-256 校验，安装器体积较旧版缩减约 51%。
- 全面打磨界面体验：统一设置页布局与控件尺寸、升级无缝全高左侧毛玻璃栏与透明顶栏、优化双主题毛玻璃通透度与全站微动效，修复切页毛玻璃闪变、详情抽屉顶/底对齐与关闭动画卡顿以及右侧假滚动条问题。
- 补充 README 设置与数据存储路径说明，加固 GitHub Release 工作流缓存与发布前测试门禁，并修复 Windows 8.3 短路径环境下的回滚恢复测试路径比对。

---

## [0.9.2] - 2026-12-01

### 新增
- 支持启动时自动检查更新（设置页「关于」可开关），发现新版本时在主界面右下角与设置图标展示主题化提示。

### 变更与修复
- 清理前后端、自研安装器与仓库脚本的冗余代码与过度说明文案。
- 修复自研安装器卸载失败吞错与自删除竞态，合并快捷方式创建并避免管理员重复提权。
- 优化壁纸编辑器覆盖导入校验性能，以及 GitHub Release 工作流缓存与 Rust Release 构建速度。

---

## [0.9.1] - 2026-11-30

### 新增
- 支持多 Steam 创意工坊路径自动扫描与管理，并统一路径分隔符。
- 新增基于 Tauri v2 的纯自研安装器与内置卸载引擎，移除 NSIS 依赖，支持暖陶浅色与暖炭暗色主题跟随系统及「仅为我安装 / 为所有用户安装（UAC 提权）」双模式。

### 修复
- 加固设置持久化、壁纸提取与编辑器导入事务以及壁纸库扫描稳定性。
- 更新 GitHub Release 自动构建与发布工作流。

---

## [0.9.0] - 2026-11-29

### 变更
- 前端架构重构为 Vue 3 + TypeScript + Tailwind CSS v4 + Vite，并重构壁纸库扫描与预览服务。
- 焕新应用视觉系统，推出暖纸浅色与深炭黑暖灰暗色主题（配陶土橘强调色、1px 细微边框与等宽字体路径/ID 排版）。
- 重新设计纯矢量开箱解包立方体 Logo、全平台桌面图标及手动提取拖拽区图标。
- 新增类型安全的 i18n 实现与系统语言自动识别，修复繁体中文用词混用并统一四语种术语与标点。
- 修复「选择文件」按钮悬停白字问题，更新中英文 README 文档与界面截图。

---

## [0.8.2] - 2026-11-21

### 变更与修复
- 优化壁纸详情弹窗的位置和布局，支持一键复制 Steam 创意工坊 ID。
- 修正「在创意工坊中打开」的目标，优先使用壁纸文件夹的数字 ID。
- 修复切换窗口后视频背景可能卡住的问题，本地视频在缓存完成后再加载预览。
- 统一应用提示与提取结果弹窗的样式。

---

## [0.8.1] - 2026-11-21

### 修复
- 修复设置页语言选择器的选中状态，当前语言持续高亮并显示勾选标记，切换语言后同步更新选中状态与按钮文字。

---

## [0.8.0] - 2026-11-21

### 新增与改进
- 手动提取支持拖放多个 `.pkg` 文件，提取后可查看每个文件的结果并打开输出位置。
- 改进提取的同名文件处理，支持保留目录结构、仅提取图片和视频以及保留原始 `.tex` 纹理。
- 改进设置保存和本地背景缓存，支持恢复部分旧版背景文件，并更新四种界面语言文案。

---

## [0.7.2] - 2026-04-18

### 修复
- 修复在创意工坊中打开壁纸时弹出终端窗口的问题，并补充国际化文案调整。

---

## [0.6.5] - 2026-04-09

### 新增与优化
- 新增 GitHub Actions 自动构建与发布流程，新增繁体中文与日语翻译，优化安装包构建。
- 同期小版本 `v0.6.6` – `v0.7.1` 主要用于发布工作流调试、日语翻译修正与版本号迭代。

---

## [0.6.4] - 2026-04-06

### 修复
- 优化本地背景设置功能，修复重启应用后自定义背景不生效的问题。

---

## [0.6.3] - 2026-03-24

### 修复
- 修复创意工坊链接 ID 与实际文件夹 ID 不一致的问题，当检测到不一致时自动以实际文件夹数字 ID 替换。

---

## [0.6.2] - 2025-08-24

### 新增
- 壁纸库新增内容评级筛选功能。

---

## [0.5.0] - 2025-08-15

### 新增
- 新增导入 Wallpaper Engine 编辑器功能并优化设置界面。
- 随后在 `v0.5.1`（2025-08-16）新增毛玻璃效果开关；`v0.5.2` – `v0.6.1` 为脚本调整、文档更新与常规问题修复。

---

## [0.3.0] - 2025-08-13

### 新增
- 新增应用自定义背景功能（`v0.2.0`、`v0.4.0` 为早期问题修复）。

---

## [0.1.0] - 2025-08-13

### 新增
- 项目初始提交，提供基础的 Wallpaper Engine `.pkg` 壁纸浏览与解包桌面端界面（`v0.1.1`、`v0.1.2` 为初期版本更新）。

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

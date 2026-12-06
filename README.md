<h1><img src="./assets/readme/hero-motion.gif" width="100%" alt="RePKG-GUI · Wallpaper Engine 场景壁纸解包"></h1>

在 Windows 上浏览 Steam 创意工坊壁纸、批量提取场景 `.pkg` / `.mpkg` 资源，或将场景导入 Wallpaper Engine 编辑器继续编辑。

**[下载 Windows 安装包](https://github.com/NaiHeeeee/repkg-gui/releases)** · [快速上手](#快速上手) · [功能概览](#功能概览) · [English](./README_en.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/readme/library-dark-cn.webp">
  <img src="./assets/readme/library-light-cn.webp" width="100%" alt="RePKG-GUI 的本地壁纸库，显示创意工坊壁纸缩略图及搜索、内容评级和排序控件">
</picture>

## 快速上手

1. 前往 [GitHub Releases](https://github.com/NaiHeeeee/repkg-gui/releases) 下载 Windows x64 安装包（`.exe`）并启动应用。
2. 在 **本地壁纸** 页面选择已下载的场景壁纸；若列表为空，可在 **设置 → Steam 创意工坊** 中填写 Steam 库文件夹或 `steamapps/workshop/content/431960` 路径。
3. 点击壁纸卡片打开详情（或右键菜单快捷操作），选择 **开始提取** 导出资源，或选择 **导入壁纸编辑器** 生成可编辑项目。

如需直接解包本地 `.pkg`、`.mpkg` 或 `.tex` 文件，可切换到 **手动提取**，拖入文件或文件夹（支持批量扫描），或点击选择多个文件，确认输出目录后点击 **开始提取**，完成后可直接点击 **打开提取文件夹** 查看结果。

## 功能概览

- **浏览与检索壁纸库**：自动扫描 Steam 创意工坊目录，支持按名称/创意工坊 ID 搜索、内容评级筛选、按名称或修改日期排序、分页浏览，以及在详情抽屉中一键复制创意工坊 ID。
- **精细控制提取输出**：支持「仅提取图片和视频」「保留 `.tex` 文件」「不保留子文件夹」「按壁纸创建文件夹」「覆盖同名文件」，以及提取或导入后自动打开目标文件夹。
- **外观与本地化体验**：内置暖纸浅色与深炭黑暗色主题（支持浅色、深色与跟随系统），自动识别系统语言并支持简体中文、繁體中文、English、日本語切换；可选自定义图片/视频背景、不透明度、毛玻璃效果及内置版本更新检查。

## 设置与数据位置

- **设置文件**：`%APPDATA%\repkg-gui\settings.json`（即 `C:\Users\<用户名>\AppData\Roaming\repkg-gui\settings.json`）
- **本地自定义背景**：`%APPDATA%\repkg-gui\backgrounds\`
- **旧版配置迁移与重置**：首次启动若在程序同目录发现旧版 `settings.json` 将自动迁移；也可在 **设置** 页面顶部使用 **导入旧设置文件** 或 **恢复默认设置**。

<details>
<summary>从源码运行</summary>

在 Windows 上准备 Rust stable、Node.js 22.12+、pnpm 和 [Tauri 的 Windows 开发依赖](https://v2.tauri.app/start/prerequisites/#windows)。

```sh
git clone https://github.com/NaiHeeeee/repkg-gui.git
cd repkg-gui
pnpm install
pnpm tauri dev --config src-tauri/tauri-dev.conf.json
```

前端采用 Vue 3、TypeScript、Tailwind CSS 和 Vite。运行 `pnpm dev` 可在浏览器中预览界面，运行 `pnpm run build:frontend` 可进行类型检查并构建 `dist`。

使用 `pnpm run tauri:build` 构建应用，或运行 `pnpm run build:installer` 构建独立安装程序。

</details>

## 许可证与致谢

本项目基于 [MIT 许可证](./LICENSE) 开源。内置 Rust 解包引擎基于 [notscuffed/repkg](https://github.com/notscuffed/repkg) 的 MIT 许可源码实现，桌面应用框架基于 [Tauri](https://tauri.app/) 构建。

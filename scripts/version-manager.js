#!/usr/bin/env node

/**
 * 版本管理脚本
 * 统一管理桌面端与 Android 端版本号（支持 --desktop / --android 单独更新）
 */

import fs from 'fs';
import path from 'path';
import readline from 'readline';
import { fileURLToPath } from 'url';

const colors = {
  reset: '\x1b[0m',
  red: '\x1b[31m',
  green: '\x1b[32m',
  yellow: '\x1b[33m',
  blue: '\x1b[34m',
  cyan: '\x1b[36m',
  magenta: '\x1b[35m',
  white: '\x1b[37m',
  gray: '\x1b[90m'
};

const jsonVersion = /"version":\s*"([0-9]+\.[0-9]+\.[0-9]+)"/;
const cargoVersion = /^version[ \t]*=[ \t]*"([0-9]+\.[0-9]+\.[0-9]+)"/m;
const gradleVersionName = /^([ \t]*versionName[ \t]*=[ \t]*)"([0-9]+\.[0-9]+\.[0-9]+)"/m;
const gradleVersionCode = /^([ \t]*versionCode[ \t]*=[ \t]*)(\d+)/m;

export const DESKTOP_VERSION_FILES = [
  { path: 'package.json', pattern: jsonVersion, scope: 'desktop' },
  { path: 'src-tauri/tauri.conf.json', pattern: jsonVersion, scope: 'desktop' },
  { path: 'src-tauri/Cargo.toml', pattern: cargoVersion, scope: 'desktop' },
  {
    path: 'src-tauri/Cargo.lock',
    pattern: /^\[\[package\]\]\r?\nname = "repkg-gui"\r?\nversion = "([0-9]+\.[0-9]+\.[0-9]+)"/m,
    scope: 'desktop'
  },
  { path: 'installer/src-tauri/tauri.conf.json', pattern: jsonVersion, scope: 'desktop' },
  { path: 'installer/src-tauri/Cargo.toml', pattern: cargoVersion, scope: 'desktop' },
  {
    path: 'installer/src-tauri/Cargo.lock',
    pattern: /^\[\[package\]\]\r?\nname = "repkg-gui-installer"\r?\nversion = "([0-9]+\.[0-9]+\.[0-9]+)"/m,
    scope: 'desktop'
  }
];

export const ANDROID_VERSION_FILES = [
  {
    path: 'android/app/build.gradle.kts',
    pattern: gradleVersionName,
    versionGroup: 2,
    bumpVersionCode: true,
    scope: 'android'
  }
];

export const VERSION_FILES = [...DESKTOP_VERSION_FILES, ...ANDROID_VERSION_FILES];

function resolveFiles(scope = 'all') {
  if (scope === 'desktop') return DESKTOP_VERSION_FILES;
  if (scope === 'android') return ANDROID_VERSION_FILES;
  return VERSION_FILES;
}

function readVersionFromConfig(content, fileConfig) {
  const match = content.match(fileConfig.pattern);
  if (!match) return null;
  return match[fileConfig.versionGroup ?? 1];
}

function getCurrentVersion(scope = 'all') {
  try {
    if (scope === 'android') {
      const gradle = fs.readFileSync('android/app/build.gradle.kts', 'utf8');
      const match = gradle.match(gradleVersionName);
      if (!match) throw new Error('在 android/app/build.gradle.kts 中未找到 versionName');
      return match[2];
    }
    const packageJson = JSON.parse(fs.readFileSync('package.json', 'utf8'));
    return packageJson.version;
  } catch (error) {
    console.error(`${colors.red}❌ 无法读取当前版本号:${colors.reset}`, error.message);
    process.exit(1);
  }
}

function isValidVersion(version) {
  return /^\d+\.\d+\.\d+$/.test(version);
}

function compareVersions(v1, v2) {
  const parts1 = v1.split('.').map(Number);
  const parts2 = v2.split('.').map(Number);
  for (let i = 0; i < 3; i++) {
    if (parts1[i] > parts2[i]) return 1;
    if (parts1[i] < parts2[i]) return -1;
  }
  return 0;
}

async function getNewVersion(currentVersion) {
  const rl = readline.createInterface({
    input: process.stdin,
    output: process.stdout
  });

  return new Promise((resolve) => {
    function ask() {
      rl.question(
        `${colors.cyan}请输入新版本号${colors.reset} (当前: ${colors.yellow}v${currentVersion}${colors.reset}, 直接回车取消): `,
        (input) => {
          const cleanInput = input.replace(/[^\d.]/g, '').replace(/\.{2,}/g, '.');
          const newVersion = cleanInput.trim();

          if (newVersion === '') {
            console.log(`${colors.gray}❌ 已取消版本更新${colors.reset}`);
            rl.close();
            resolve(null);
            return;
          }

          if (!isValidVersion(newVersion)) {
            console.log(`${colors.red}❌ 无效的版本号格式！${colors.reset}`);
            console.log(`${colors.yellow}💡 提示：请使用 x.y.z 格式（如 1.2.3），只能包含数字和点${colors.reset}`);
            ask();
            return;
          }

          if (compareVersions(newVersion, currentVersion) <= 0) {
            console.log(`${colors.red}❌ 新版本号必须大于当前版本 ${currentVersion}${colors.reset}`);
            ask();
            return;
          }

          rl.question(
            `${colors.yellow}⚠️  确认将版本从 ${colors.cyan}v${currentVersion}${colors.reset} ${colors.yellow}更新为 ${colors.green}v${newVersion}${colors.reset} ${colors.yellow}？(Y/n): ${colors.reset}`,
            (confirm) => {
              if (confirm.toLowerCase() === 'y' || confirm.toLowerCase() === 'yes' || confirm === '') {
                rl.close();
                resolve(newVersion);
              } else {
                console.log(`${colors.gray}❌ 已取消版本更新${colors.reset}`);
                rl.close();
                resolve(null);
              }
            }
          );
        }
      );
    }

    ask();
  });
}

function showCurrentVersion(scope = 'all') {
  const currentVersion = getCurrentVersion(scope);
  const files = resolveFiles(scope);
  console.log(`${colors.cyan}📋 当前项目版本: ${colors.yellow}v${currentVersion}${colors.reset}\n`);

  const versionDetails = [];
  files.forEach((fileConfig) => {
    try {
      const content = fs.readFileSync(fileConfig.path, 'utf8');
      const version = readVersionFromConfig(content, fileConfig);
      let extra = '';
      if (fileConfig.bumpVersionCode) {
        const codeMatch = content.match(gradleVersionCode);
        if (codeMatch) extra = ` (versionCode=${codeMatch[2]})`;
      }
      versionDetails.push({ path: fileConfig.path, version, extra });
    } catch {
      versionDetails.push({ path: fileConfig.path, version: '读取失败', extra: '' });
    }
  });

  versionDetails.forEach((detail) => {
    console.log(
      `  ${detail.path}: ${detail.version ? `${colors.yellow}v${detail.version}${colors.reset}${detail.extra}` : `${colors.red}未找到${colors.reset}`}`
    );
  });

  return { currentVersion, versionDetails };
}

/**
 * 原子更新所有目标文件的版本号：先写入同目录临时文件再替换原文件，任一失败时回滚并抛出错误。
 * Android build.gradle.kts 在 versionName 变更时自动递增 versionCode。
 */
export async function updateAllVersions(newVersion, io = fs, options = {}) {
  const scope = options.scope ?? 'all';
  const files = resolveFiles(scope);
  console.log(`${colors.cyan}🔄 正在更新版本号...${colors.reset}\n`);

  const prepared = [];
  for (const [index, fileConfig] of files.entries()) {
    const filePath = fileConfig.path;
    const content = io.readFileSync(filePath, 'utf8');
    const match = content.match(fileConfig.pattern);
    if (!match) {
      throw new Error(`在 ${filePath} 中未找到版本号`);
    }
    const oldVersion = match[fileConfig.versionGroup ?? 1];
    let newContent = content.replace(fileConfig.pattern, match[0].replace(oldVersion, newVersion));
    let extraNote = '';

    if (fileConfig.bumpVersionCode && oldVersion !== newVersion) {
      const codeMatch = newContent.match(gradleVersionCode);
      if (!codeMatch) {
        throw new Error(`在 ${filePath} 中未找到 versionCode`);
      }
      const oldCode = Number(codeMatch[2]);
      const nextCode = oldCode + 1;
      newContent = newContent.replace(gradleVersionCode, `${codeMatch[1]}${nextCode}`);
      extraNote = ` (versionCode ${oldCode} → ${nextCode})`;
    }

    const tempPath = `${filePath}.ver-tmp-${process.pid}-${index}`;
    prepared.push({ filePath, tempPath, originalContent: content, oldVersion, newContent, extraNote });
  }

  const cleanupTemps = (items) => {
    for (const item of items) {
      try {
        io.rmSync(item.tempPath, { force: true });
      } catch {}
    }
  };

  try {
    for (const item of prepared) {
      io.writeFileSync(item.tempPath, item.newContent, 'utf8');
    }
  } catch (error) {
    cleanupTemps(prepared);
    throw error;
  }

  const replaced = [];
  try {
    for (const item of prepared) {
      io.renameSync(item.tempPath, item.filePath);
      replaced.push(item);
      console.log(
        `${colors.green}✅ ${item.filePath}${colors.reset}: ${colors.cyan}${item.oldVersion}${colors.reset} → ${colors.green}${newVersion}${colors.reset}${item.extraNote}`
      );
    }
  } catch (error) {
    cleanupTemps(prepared.slice(replaced.length));
    for (const item of replaced.reverse()) {
      const restoreTemp = `${item.filePath}.ver-restore-${process.pid}`;
      try {
        io.writeFileSync(restoreTemp, item.originalContent, 'utf8');
        io.renameSync(restoreTemp, item.filePath);
      } catch (rollbackError) {
        try {
          io.rmSync(restoreTemp, { force: true });
        } catch {}
        try {
          io.writeFileSync(item.filePath, item.originalContent, 'utf8');
        } catch (fallbackError) {
          console.error(
            `${colors.red}❌ 回滚 ${item.filePath} 失败:${colors.reset}`,
            fallbackError.message ?? rollbackError
          );
        }
      }
    }
    throw error;
  }

  console.log(`\n${colors.green}✅ 版本号更新完成！${colors.reset} ${replaced.length}/${files.length} 个文件已更新`);
}

function promptForUnifiedVersion(versionDetails) {
  const versions = versionDetails
    .map((detail) => detail.version)
    .filter((v) => v !== null && v !== '读取失败');
  const uniqueVersions = [...new Set(versions)];

  if (uniqueVersions.length <= 1) {
    return Promise.resolve(null);
  }

  console.log(`${colors.yellow}⚠️  检测到版本不一致，建议统一版本${colors.reset}`);

  return new Promise((resolve) => {
    const rl = readline.createInterface({
      input: process.stdin,
      output: process.stdout
    });

    const ask = () => {
      rl.question(`${colors.cyan}\n请输入要应用的统一版本号${colors.reset} (直接回车跳过): `, (input) => {
        const cleanInput = input.replace(/[^\d.]/g, '').replace(/\.{2,}/g, '.').trim();

        if (cleanInput === '') {
          console.log(`${colors.gray}跳过版本统一${colors.reset}`);
          rl.close();
          resolve(null);
          return;
        }

        if (!isValidVersion(cleanInput)) {
          console.log(`${colors.red}❌ 无效的版本号格式！${colors.reset}`);
          console.log(`${colors.yellow}💡 提示：请使用 x.y.z 格式（如 1.2.3），只能包含数字和点${colors.reset}`);
          ask();
          return;
        }

        rl.close();
        resolve(cleanInput);
      });
    };

    ask();
  });
}

async function main(scope) {
  console.log(`${colors.magenta}🔧 版本管理工具${colors.reset} (范围: ${scope})\n`);

  const { currentVersion, versionDetails } = showCurrentVersion(scope);

  const unifiedVersion = await promptForUnifiedVersion(versionDetails);
  if (unifiedVersion) {
    await updateAllVersions(unifiedVersion, fs, { scope });
    console.log(`\n${colors.green}🎉 所有文件版本号已统一为 v${unifiedVersion}${colors.reset}`);
    return;
  }

  const newVersion = await getNewVersion(currentVersion);
  if (newVersion === null) return;

  await updateAllVersions(newVersion, fs, { scope });
  console.log(`\n${colors.green}🎉 版本号已成功更新为 v${newVersion}${colors.reset}`);
}

async function checkBuildCommand() {
  const args = process.argv.slice(2);
  const scope = args.includes('--desktop')
    ? 'desktop'
    : args.includes('--android')
      ? 'android'
      : 'all';

  if (args.includes('--build')) {
    console.log(`${colors.cyan}🔨 构建模式检测${colors.reset} (范围: ${scope})\n`);

    const { currentVersion, versionDetails } = showCurrentVersion(scope);

    const unifiedVersion = await promptForUnifiedVersion(versionDetails);
    if (unifiedVersion) {
      await updateAllVersions(unifiedVersion, fs, { scope });
      console.log(`\n${colors.green}🎉 所有文件版本号已统一为 v${unifiedVersion}${colors.reset}`);
      return;
    }

    const rl = readline.createInterface({
      input: process.stdin,
      output: process.stdout
    });

    console.log(`${colors.cyan}💡 构建模式下版本更新${colors.reset}`);
    console.log(`${colors.gray}  直接输入新版本号即可更新${colors.reset}`);
    console.log(`${colors.gray}  直接回车保持当前版本${colors.reset}\n`);

    const input = await new Promise((resolve) => {
      rl.question(
        `${colors.cyan}请输入新版本号${colors.reset} (当前: ${colors.yellow}v${currentVersion}${colors.reset}, 直接回车跳过): `,
        (answer) => {
          rl.close();
          resolve(answer);
        }
      );
    });

    const cleanInput = input.replace(/[^\d.]/g, '').replace(/\.{2,}/g, '.').trim();

    if (cleanInput === '') {
      console.log(`${colors.green}✅ 保持当前版本，继续执行构建命令${colors.reset}`);
    } else if (!isValidVersion(cleanInput)) {
      console.log(`${colors.red}❌ 无效的版本号格式，保持当前版本${colors.reset}`);
    } else if (compareVersions(cleanInput, currentVersion) <= 0) {
      console.log(`${colors.red}❌ 新版本号必须大于当前版本，保持当前版本${colors.reset}`);
    } else {
      await updateAllVersions(cleanInput, fs, { scope });
      console.log(`\n${colors.green}🎉 版本号已更新为 v${cleanInput}${colors.reset}`);
      console.log(`${colors.green}✅ 可以继续执行构建命令${colors.reset}`);
    }
  } else {
    await main(scope);
  }
}

process.on('uncaughtException', (error) => {
  console.error(`${colors.red}❌ 未捕获的错误:${colors.reset}`, error);
  process.exit(1);
});

process.on('unhandledRejection', (reason) => {
  console.error(`${colors.red}❌ 未处理的Promise拒绝:${colors.reset}`, reason);
  process.exit(1);
});

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  checkBuildCommand().catch((error) => {
    console.error(`${colors.red}❌ 版本管理执行失败:${colors.reset}`, error.message ?? error);
    process.exit(1);
  });
}

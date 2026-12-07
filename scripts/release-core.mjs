import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import {
  normalizeVersionFromTag,
  parsePlatformFromTag,
  readGitTagAnnotation,
  resolveReleaseNotesSources
} from './build-release-notes.mjs';

const jsonVersion = /("version"\s*:\s*")([0-9]+\.[0-9]+\.[0-9]+)(")/;
const cargoPackageVersion = /(^\[package\](?:(?!^\[)[\s\S])*?^version[ \t]*=[ \t]*")([0-9]+\.[0-9]+\.[0-9]+)(")/m;
const gradleVersionName = /(^[ \t]*versionName[ \t]*=[ \t]*")([0-9]+\.[0-9]+\.[0-9]+)(")/m;
const gradleVersionCode = /(^[ \t]*versionCode[ \t]*=[ \t]*)(\d+)/m;

export const DESKTOP_VERSION_FILES = [
  { path: 'package.json', pattern: jsonVersion, scope: 'desktop' },
  { path: 'src-tauri/tauri.conf.json', pattern: jsonVersion, scope: 'desktop' },
  { path: 'src-tauri/Cargo.toml', pattern: cargoPackageVersion, scope: 'desktop' },
  {
    path: 'src-tauri/Cargo.lock',
    pattern: /(^\[\[package\]\]\r?\nname = "repkg-gui"\r?\nversion = ")([0-9]+\.[0-9]+\.[0-9]+)(")/m,
    scope: 'desktop'
  },
  { path: 'installer/src-tauri/tauri.conf.json', pattern: jsonVersion, scope: 'desktop' },
  { path: 'installer/src-tauri/Cargo.toml', pattern: cargoPackageVersion, scope: 'desktop' },
  {
    path: 'installer/src-tauri/Cargo.lock',
    pattern: /(^\[\[package\]\]\r?\nname = "repkg-gui-installer"\r?\nversion = ")([0-9]+\.[0-9]+\.[0-9]+)(")/m,
    scope: 'desktop'
  }
];

export const ANDROID_VERSION_FILES = [
  {
    path: 'android/app/build.gradle.kts',
    pattern: gradleVersionName,
    bumpVersionCode: true,
    scope: 'android'
  }
];

export const VERSION_FILES = [...DESKTOP_VERSION_FILES, ...ANDROID_VERSION_FILES];

export function resolveFiles(scope = 'all') {
  if (scope === 'desktop') return DESKTOP_VERSION_FILES;
  if (scope === 'android') return ANDROID_VERSION_FILES;
  return VERSION_FILES;
}

export function isValidVersion(version) {
  return /^\d+\.\d+\.\d+$/.test(String(version ?? '').trim());
}

export function compareVersions(v1, v2) {
  const parts1 = String(v1).split('.').map(Number);
  const parts2 = String(v2).split('.').map(Number);
  for (let i = 0; i < 3; i++) {
    if (parts1[i] > parts2[i]) return 1;
    if (parts1[i] < parts2[i]) return -1;
  }
  return 0;
}

export function maxVersion(versions) {
  const valid = versions.filter((v) => isValidVersion(v));
  if (valid.length === 0) return null;
  return valid.reduce((best, current) => (compareVersions(current, best) > 0 ? current : best));
}

export function bumpSemver(version, kind) {
  if (!isValidVersion(version)) {
    throw new Error(`无效的版本号: ${version}`);
  }
  const [major, minor, patch] = version.split('.').map(Number);
  if (kind === 'major') return `${major + 1}.0.0`;
  if (kind === 'minor') return `${major}.${minor + 1}.0`;
  if (kind === 'patch') return `${major}.${minor}.${patch + 1}`;
  throw new Error(`不支持的递增类型: ${kind}`);
}

export function formatReleaseTag(version, scope = 'all') {
  if (!isValidVersion(version)) {
    throw new Error(`无效的版本号: ${version}`);
  }
  if (scope === 'desktop' || scope === 'windows') return `windows-v${version}`;
  if (scope === 'android') return `android-v${version}`;
  return `v${version}`;
}

export function parseReleaseTagInput(tag) {
  const clean = String(tag ?? '').trim();
  const match = /^(windows-|android-)?v(\d+\.\d+\.\d+)$/.exec(clean);
  if (!match) return null;
  const prefix = match[1] ?? '';
  const version = match[2];
  const scope = prefix === 'windows-' ? 'desktop' : prefix === 'android-' ? 'android' : 'all';
  const platform = prefix === 'windows-' ? 'windows' : prefix === 'android-' ? 'android' : null;
  return { tag: clean, scope, version, platform };
}

function readVersionEntry(fileConfig, io = fs) {
  try {
    const content = io.readFileSync(fileConfig.path, 'utf8');
    const match = content.match(fileConfig.pattern);
    const version = match ? match[2] : null;
    let versionCode = null;
    if (fileConfig.bumpVersionCode) {
      const codeMatch = content.match(gradleVersionCode);
      versionCode = codeMatch ? Number(codeMatch[2]) : null;
    }
    return {
      path: fileConfig.path,
      scope: fileConfig.scope,
      version,
      versionCode,
      error: version ? null : '未找到版本号'
    };
  } catch (error) {
    return {
      path: fileConfig.path,
      scope: fileConfig.scope,
      version: null,
      versionCode: null,
      error: error?.code === 'ENOENT' ? '文件不存在' : (error?.message ?? '读取失败')
    };
  }
}

export function inspectVersions(scope = 'all', io = fs) {
  const includeDesktop = scope === 'all' || scope === 'desktop';
  const includeAndroid = scope === 'all' || scope === 'android';

  const desktopFiles = includeDesktop ? DESKTOP_VERSION_FILES.map((cfg) => readVersionEntry(cfg, io)) : [];
  const androidFiles = includeAndroid ? ANDROID_VERSION_FILES.map((cfg) => readVersionEntry(cfg, io)) : [];

  const desktopVersions = desktopFiles.map((entry) => entry.version).filter(Boolean);
  const desktopUnique = [...new Set(desktopVersions)];
  const desktopMissing = desktopFiles.filter((entry) => Boolean(entry.error));
  const desktopConsistent = includeDesktop && desktopMissing.length === 0 && desktopUnique.length === 1;
  const desktopMax = maxVersion(desktopVersions);

  const androidEntry = androidFiles[0] ?? null;
  const androidMissing = androidFiles.filter((entry) => Boolean(entry.error));
  const androidConsistent =
    includeAndroid &&
    androidMissing.length === 0 &&
    Boolean(androidEntry?.version) &&
    Number.isInteger(androidEntry?.versionCode);

  const scopeVersions = [];
  if (includeDesktop && desktopMax) scopeVersions.push(desktopMax);
  if (includeAndroid && androidEntry?.version) scopeVersions.push(androidEntry.version);

  return {
    scope,
    files: [...desktopFiles, ...androidFiles],
    desktop: includeDesktop
      ? {
          files: desktopFiles,
          version: desktopConsistent ? desktopUnique[0] : desktopMax,
          uniqueVersions: desktopUnique,
          consistent: desktopConsistent,
          missing: desktopMissing
        }
      : null,
    android: includeAndroid
      ? {
          files: androidFiles,
          version: androidEntry?.version ?? null,
          versionCode: androidEntry?.versionCode ?? null,
          consistent: androidConsistent,
          missing: androidMissing
        }
      : null,
    baseVersion: maxVersion(scopeVersions)
  };
}

function runGit(args, cwd = process.cwd()) {
  return execFileSync('git', args, {
    cwd,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe']
  });
}

export function listReleaseTags(cwd = process.cwd()) {
  try {
    const raw = runGit(['tag', '--list'], cwd);
    return raw
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter((tag) => /^(windows-|android-)?v\d+\.\d+\.\d+$/.test(tag));
  } catch {
    return [];
  }
}

export function parseAndroidGradleVersions(gradleText) {
  const versionMatch = String(gradleText ?? '').match(gradleVersionName);
  const codeMatch = String(gradleText ?? '').match(gradleVersionCode);
  return {
    versionName: versionMatch ? versionMatch[2] : null,
    versionCode: codeMatch ? Number(codeMatch[2]) : null
  };
}

/**
 * 查找版本严格低于 targetVersion 的最近一个包含 Android 配置的历史发布标签。
 * 兼容 vX.Y.Z（统一发布）与 android-vX.Y.Z（独立热更），自动跳过不含 android/ 的早期标签。
 */
export function findPreviousAndroidRelease({
  currentTag = '',
  targetVersion = '',
  cwd = process.cwd(),
  tags = null,
  readFileAtTag = null
} = {}) {
  const cleanCurrentTag = String(currentTag ?? '').trim();
  const cleanTargetVersion = isValidVersion(targetVersion)
    ? targetVersion
    : normalizeVersionFromTag(cleanCurrentTag);
  const allTags = Array.isArray(tags) ? tags : listReleaseTags(cwd);

  const candidates = allTags
    .filter((tag) => /^(android-)?v\d+\.\d+\.\d+$/.test(tag))
    .filter((tag) => tag !== cleanCurrentTag)
    .map((tag) => ({
      tag,
      version: normalizeVersionFromTag(tag),
      isAndroidScoped: tag.startsWith('android-v')
    }))
    .filter((entry) => !cleanTargetVersion || compareVersions(entry.version, cleanTargetVersion) < 0)
    .sort((a, b) => {
      const cmp = compareVersions(b.version, a.version);
      if (cmp !== 0) return cmp;
      return Number(b.isAndroidScoped) - Number(a.isAndroidScoped);
    });

  const reader =
    readFileAtTag ??
    ((tag) => {
      try {
        return runGit(['show', `${tag}:android/app/build.gradle.kts`], cwd);
      } catch {
        return null;
      }
    });

  for (const candidate of candidates) {
    const content = reader(candidate.tag);
    if (!content) continue;
    const { versionName, versionCode } = parseAndroidGradleVersions(content);
    if (Number.isInteger(versionCode)) {
      return {
        tag: candidate.tag,
        version: versionName ?? candidate.version,
        versionCode
      };
    }
  }
  return null;
}

export function validateReleaseState({
  scope = 'all',
  tag = '',
  expectedVersion = '',
  checkChangelog = false,
  checkAndroidCode = true,
  io = fs,
  cwd = process.cwd(),
  zhChangelogPath = 'CHANGELOG.md',
  enChangelogPath = 'CHANGELOG_en.md',
  tagAnnotation = null,
  previousAndroidRelease = undefined
} = {}) {
  const errors = [];
  const warnings = [];

  let resolvedScope = scope;
  let resolvedVersion = expectedVersion;
  const cleanTag = String(tag ?? '').trim();

  if (cleanTag) {
    const parsed = parseReleaseTagInput(cleanTag);
    if (!parsed) {
      errors.push(`标签格式无效 '${cleanTag}'，期望 vX.Y.Z、windows-vX.Y.Z 或 android-vX.Y.Z。`);
      return { ok: false, errors, warnings, snapshot: null, previousAndroidRelease: null, changelog: null };
    }
    resolvedScope = parsed.scope;
    resolvedVersion = parsed.version;
  }

  const snapshot = inspectVersions(resolvedScope, io);

  if (snapshot.desktop) {
    for (const item of snapshot.desktop.missing) {
      errors.push(`桌面端版本文件异常 (${item.path}): ${item.error}`);
    }
    if (snapshot.desktop.missing.length === 0 && !snapshot.desktop.consistent) {
      const details = snapshot.desktop.files.map((item) => `${item.path}=${item.version}`).join(', ');
      errors.push(`桌面端版本文件不一致: ${details}`);
    }
    if (resolvedVersion && snapshot.desktop.consistent && snapshot.desktop.version !== resolvedVersion) {
      errors.push(`桌面端版本号 (${snapshot.desktop.version}) 与目标版本 (${resolvedVersion}) 不一致。`);
    }
  }

  let prevAndroid = null;
  if (snapshot.android) {
    for (const item of snapshot.android.missing) {
      errors.push(`Android 版本文件异常 (${item.path}): ${item.error}`);
    }
    const { version, versionCode } = snapshot.android;
    if (snapshot.android.missing.length === 0) {
      if (!Number.isInteger(versionCode) || versionCode < 1) {
        errors.push(`Android versionCode 必须为 >= 1 的整数，当前值: ${versionCode}`);
      }
      if (resolvedVersion && version !== resolvedVersion) {
        errors.push(`Android versionName (${version}) 与目标版本 (${resolvedVersion}) 不一致。`);
      }
      if (checkAndroidCode && Number.isInteger(versionCode)) {
        prevAndroid =
          previousAndroidRelease !== undefined
            ? previousAndroidRelease
            : findPreviousAndroidRelease({
                currentTag: cleanTag,
                targetVersion: resolvedVersion || version || '',
                cwd
              });
        if (prevAndroid && versionCode <= prevAndroid.versionCode) {
          errors.push(
            `Android versionCode (${versionCode}) 必须严格大于上一个已发布标签 ${prevAndroid.tag} 的 versionCode (${prevAndroid.versionCode})。`
          );
        }
      }
    }
  }

  let changelog = null;
  if (checkChangelog) {
    const zhContent = io.existsSync?.(zhChangelogPath) ? io.readFileSync(zhChangelogPath, 'utf8') : '';
    const enContent = io.existsSync?.(enChangelogPath) ? io.readFileSync(enChangelogPath, 'utf8') : '';
    const resolvedAnnotation = tagAnnotation !== null ? tagAnnotation : readGitTagAnnotation(cleanTag, cwd);
    const effectiveTag = cleanTag || (resolvedVersion ? formatReleaseTag(resolvedVersion, resolvedScope) : '');
    changelog = resolveReleaseNotesSources({
      tag: effectiveTag,
      zhChangelog: zhContent,
      enChangelog: enContent,
      tagAnnotation: resolvedAnnotation
    });

    if (!changelog.hasNotes) {
      const label = parsePlatformFromTag(effectiveTag) ? effectiveTag : changelog.version;
      errors.push(
        `未找到 ${effectiveTag || label} 的更新日志：请在 CHANGELOG.md / CHANGELOG_en.md 添加 ## [${label}] 章节，或在 annotated tag 中编写有效更新说明。`
      );
    } else if (changelog.hasChangelog && changelog.missingChangelogs.length > 0) {
      warnings.push(
        `${effectiveTag || changelog.version} 缺少以下更新日志文件的对应章节: ${changelog.missingChangelogs.join(', ')}`
      );
    }
  }

  return {
    ok: errors.length === 0,
    errors,
    warnings,
    scope: resolvedScope,
    tag: cleanTag,
    expectedVersion: resolvedVersion,
    snapshot,
    previousAndroidRelease: prevAndroid,
    changelog
  };
}

/**
 * 原子更新目标文件的版本号：先写入同目录临时文件再替换原文件，任一失败时回滚并抛出错误。
 * Android build.gradle.kts 仅在 versionName 递增变更（或未高于 minVersionCode）时递增 versionCode。
 */
export async function updateAllVersions(newVersion, io = fs, options = {}) {
  if (!isValidVersion(newVersion)) {
    throw new Error(`无效的版本号格式: ${newVersion}`);
  }
  const scope = options.scope ?? 'all';
  const dryRun = Boolean(options.dryRun);
  const silent = Boolean(options.silent);
  const minVersionCode = Number.isInteger(options.minVersionCode) ? options.minVersionCode : null;
  const files = resolveFiles(scope);

  if (!silent) {
    console.log(dryRun ? '🧪 [演练] 预览版本号更新...\n' : '🔄 正在更新版本号...\n');
  }

  const prepared = [];
  for (const [index, fileConfig] of files.entries()) {
    const filePath = fileConfig.path;
    const content = io.readFileSync(filePath, 'utf8');
    const match = content.match(fileConfig.pattern);
    if (!match) {
      throw new Error(`在 ${filePath} 中未找到版本号`);
    }
    const oldVersion = match[2];
    let newContent = content.replace(fileConfig.pattern, `$1${newVersion}$3`);
    let extraNote = '';
    let oldCode = null;
    let nextCode = null;

    if (fileConfig.bumpVersionCode) {
      const codeMatch = newContent.match(gradleVersionCode);
      if (!codeMatch) {
        throw new Error(`在 ${filePath} 中未找到 versionCode`);
      }
      oldCode = Number(codeMatch[2]);
      const isUpgradingVersion = compareVersions(newVersion, oldVersion) > 0;
      const needsMinBump = minVersionCode !== null && oldCode <= minVersionCode;
      if (isUpgradingVersion || needsMinBump) {
        nextCode = Math.max(oldCode, minVersionCode ?? 0) + 1;
        newContent = newContent.replace(gradleVersionCode, `$1${nextCode}`);
        extraNote = ` (versionCode ${oldCode} → ${nextCode})`;
      } else {
        nextCode = oldCode;
      }
    }

    const tempPath = `${filePath}.ver-tmp-${process.pid}-${index}`;
    prepared.push({
      filePath,
      tempPath,
      originalContent: content,
      oldVersion,
      newVersion,
      oldCode,
      nextCode,
      changed: newContent !== content,
      newContent,
      extraNote
    });
  }

  if (dryRun) {
    if (!silent) {
      for (const item of prepared) {
        console.log(`  [dry-run] ${item.filePath}: ${item.oldVersion} → ${newVersion}${item.extraNote}`);
      }
    }
    return prepared.map(({ filePath, oldVersion, oldCode, nextCode, changed, extraNote }) => ({
      filePath,
      oldVersion,
      newVersion,
      oldCode,
      nextCode,
      changed,
      extraNote
    }));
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
      if (!silent) {
        console.log(`✅ ${item.filePath}: ${item.oldVersion} → ${newVersion}${item.extraNote}`);
      }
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
          console.error(`❌ 回滚 ${item.filePath} 失败:`, fallbackError.message ?? rollbackError);
        }
      }
    }
    throw error;
  }

  if (!silent) {
    console.log(`\n✅ 版本号更新完成！ ${replaced.length}/${files.length} 个文件已更新`);
  }

  return replaced.map(({ filePath, oldVersion, oldCode, nextCode, changed, extraNote }) => ({
    filePath,
    oldVersion,
    newVersion,
    oldCode,
    nextCode,
    changed,
    extraNote
  }));
}

export function insertChangelogTemplate(filePath, { label, date, lang = 'zh' }, io = fs) {
  if (!io.existsSync(filePath)) return false;
  const content = io.readFileSync(filePath, 'utf8');
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  if (new RegExp(`^##\\s+\\[${escaped}\\](?:\\s|$)`, 'im').test(content)) {
    return false;
  }

  const eol = content.includes('\r\n') ? '\r\n' : '\n';
  const blockLines =
    lang === 'en'
      ? [
          `## [${label}] - ${date}`,
          '',
          '### Added',
          '- ',
          '',
          '### Changed & Fixed',
          '- ',
          '',
          '---',
          ''
        ]
      : [
          `## [${label}] - ${date}`,
          '',
          '### 新增',
          '- ',
          '',
          '### 变更与修复',
          '- ',
          '',
          '---',
          ''
        ];
  const block = blockLines.join(eol);
  const firstHeading = content.match(/^##\s+\[/m);
  const updated = firstHeading
    ? `${content.slice(0, firstHeading.index)}${block}${eol}${content.slice(firstHeading.index)}`
    : `${content.trimEnd()}${eol}${eol}${block}${eol}`;

  io.writeFileSync(filePath, updated, 'utf8');
  return true;
}

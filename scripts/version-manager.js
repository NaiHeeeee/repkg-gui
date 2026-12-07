#!/usr/bin/env node

/**
 * 版本管理与发布向导
 * - 统一管理桌面端（7 个文件）与 Android 端（versionName + versionCode）版本号
 * - 支持全平台（vX.Y.Z）、仅 Windows（windows-vX.Y.Z）、仅 Android（android-vX.Y.Z）
 * - 支持 --check（本地与 CI 共用校验）、--dry-run、--no-git 与完整交互式发版闭环
 */

import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';
import { fileURLToPath } from 'node:url';
import {
  normalizeVersionFromTag,
  parsePlatformFromTag,
  resolveReleaseNotesSources
} from './build-release-notes.mjs';
import {
  ANDROID_VERSION_FILES,
  DESKTOP_VERSION_FILES,
  VERSION_FILES,
  bumpSemver,
  compareVersions,
  findPreviousAndroidRelease,
  formatReleaseTag,
  insertChangelogTemplate,
  inspectVersions,
  isValidVersion,
  listReleaseTags,
  maxVersion,
  parseReleaseTagInput,
  resolveFiles,
  updateAllVersions,
  validateReleaseState
} from './release-core.mjs';

export {
  ANDROID_VERSION_FILES,
  DESKTOP_VERSION_FILES,
  VERSION_FILES,
  bumpSemver,
  compareVersions,
  findPreviousAndroidRelease,
  formatReleaseTag,
  insertChangelogTemplate,
  inspectVersions,
  isValidVersion,
  parseReleaseTagInput,
  updateAllVersions,
  validateReleaseState
};

const colors = {
  reset: '\x1b[0m',
  red: '\x1b[31m',
  green: '\x1b[32m',
  yellow: '\x1b[33m',
  blue: '\x1b[34m',
  cyan: '\x1b[36m',
  magenta: '\x1b[35m',
  gray: '\x1b[90m'
};

function printHelp() {
  console.log(`用法:
  pnpm run release [patch|minor|major|x.y.z] [选项]
  pnpm run version:manage [patch|minor|major|x.y.z] [选项]
  pnpm run version:check [--tag <tag>] [--check-changelog] [--json]

范围选项（互斥）:
  --all              全平台同步发版 (tag: vX.Y.Z)
  --desktop          仅更新 Windows 桌面端 (tag: windows-vX.Y.Z)
  --android          仅更新 Android 端 (tag: android-vX.Y.Z)

模式选项:
  --check            仅校验版本一致性与发布门禁（供本地与 CI 共用）
  --tag <tag>        配合 --check 指定目标标签 (vX.Y.Z / windows-vX.Y.Z / android-vX.Y.Z)
  --check-changelog  配合 --check 校验更新日志或有效 tag annotation 存在性
  --no-android-code  配合 --check 跳过 Android versionCode 历史递增检查
  --json             配合 --check 输出结构化 JSON
  --dry-run          演练模式：预览变更与发布步骤，不写入文件或执行 Git 写操作
  --no-git           仅更新版本号文件，跳过 Changelog 门禁与 Git commit / tag / push
  --yes, -y          跳过常规确认提示（默认仍不会自动 push，除非同时传入 --push）
  --push             在确认或 --yes 模式下自动执行 git push
  --help, -h         显示此帮助信息`);
}

export function parseCliArgs(argv) {
  const opts = {
    scope: null,
    target: null,
    check: false,
    checkChangelog: false,
    checkAndroidCode: true,
    json: false,
    dryRun: false,
    noGit: false,
    buildCompat: false,
    yes: false,
    push: false,
    tag: '',
    help: false
  };

  const scopes = [];
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--help' || arg === '-h') {
      opts.help = true;
    } else if (arg === '--desktop' || arg === '--windows') {
      scopes.push('desktop');
    } else if (arg === '--android') {
      scopes.push('android');
    } else if (arg === '--all') {
      scopes.push('all');
    } else if (arg === '--check') {
      opts.check = true;
    } else if (arg === '--check-changelog') {
      opts.checkChangelog = true;
    } else if (arg === '--check-android-code') {
      opts.checkAndroidCode = true;
    } else if (arg === '--no-android-code') {
      opts.checkAndroidCode = false;
    } else if (arg === '--json') {
      opts.json = true;
    } else if (arg === '--dry-run') {
      opts.dryRun = true;
    } else if (arg === '--no-git') {
      opts.noGit = true;
    } else if (arg === '--build') {
      opts.buildCompat = true;
      opts.noGit = true;
    } else if (arg === '--yes' || arg === '-y') {
      opts.yes = true;
    } else if (arg === '--push') {
      opts.push = true;
    } else if (arg === '--tag') {
      if (i + 1 >= argv.length) {
        throw new Error('--tag 参数缺少标签值');
      }
      opts.tag = argv[++i];
    } else if (arg.startsWith('--tag=')) {
      opts.tag = arg.slice('--tag='.length);
    } else if (arg.startsWith('-')) {
      throw new Error(`未知参数: ${arg}（使用 --help 查看帮助）`);
    } else if (!opts.target) {
      opts.target = arg;
    } else {
      throw new Error(`多余的位置参数: ${arg}`);
    }
  }

  const uniqueScopes = [...new Set(scopes)];
  if (uniqueScopes.length > 1) {
    throw new Error(`范围参数冲突: 不能同时指定 ${uniqueScopes.map((s) => `--${s}`).join(' 与 ')}`);
  }
  if (uniqueScopes.length === 1) {
    opts.scope = uniqueScopes[0];
  }
  return opts;
}

function createPrompter() {
  const rl = readline.createInterface({
    input: process.stdin,
    output: process.stdout
  });
  let closed = false;
  rl.on('close', () => {
    closed = true;
  });
  return {
    ask(question) {
      if (closed) return Promise.resolve('');
      return new Promise((resolve) => {
        rl.question(question, (answer) => resolve(answer));
      });
    },
    close() {
      if (!closed) {
        closed = true;
        rl.close();
      }
    }
  };
}

function runGit(args, options = {}) {
  return execFileSync('git', args, {
    cwd: options.cwd ?? process.cwd(),
    encoding: 'utf8',
    stdio: options.inherit ? 'inherit' : ['ignore', 'pipe', 'pipe']
  });
}

function isGitRepo() {
  try {
    return runGit(['rev-parse', '--is-inside-work-tree']).trim() === 'true';
  } catch {
    return false;
  }
}

function getCurrentBranch() {
  try {
    const branch = runGit(['symbolic-ref', '--quiet', '--short', 'HEAD']).trim();
    return branch || null;
  } catch {
    return null;
  }
}

function getOriginRemote() {
  try {
    const remotes = runGit(['remote'])
      .split(/\r?\n/)
      .map((item) => item.trim())
      .filter(Boolean);
    if (remotes.includes('origin')) return 'origin';
    return remotes[0] ?? null;
  } catch {
    return null;
  }
}

function localTagExists(tag) {
  try {
    runGit(['show-ref', '--verify', '--quiet', `refs/tags/${tag}`]);
    return true;
  } catch {
    return false;
  }
}

function remoteTagStatus(remote, tag) {
  if (!remote) return 'unknown';
  try {
    const output = execFileSync('git', ['ls-remote', '--tags', remote, `refs/tags/${tag}`], {
      cwd: process.cwd(),
      encoding: 'utf8',
      timeout: 4000,
      env: { ...process.env, GIT_TERMINAL_PROMPT: '0' },
      stdio: ['ignore', 'pipe', 'pipe']
    }).trim();
    return output ? 'exists' : 'absent';
  } catch {
    return 'unknown';
  }
}

function listGitStatusPaths() {
  const raw = runGit(['status', '--porcelain', '-z']);
  const tokens = raw.split('\0').filter(Boolean);
  const changed = [];
  for (let i = 0; i < tokens.length; i++) {
    const entry = tokens[i];
    const status = entry.slice(0, 2);
    const filePath = entry.slice(3).replace(/\\/g, '/');
    changed.push({ status, path: filePath });
    if (status.includes('R') || status.includes('C')) {
      i++;
    }
  }
  return changed;
}

function listStagedPaths() {
  const raw = runGit(['diff', '--cached', '--name-only', '-z']);
  return raw
    .split('\0')
    .filter(Boolean)
    .map((item) => item.replace(/\\/g, '/'));
}

function formatTodayDate() {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, '0');
  const d = String(now.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function hasSubstantiveChangelogBody(section) {
  if (!section) return false;
  const meaningfulLines = section
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => line && !/^#{1,6}\s+/.test(line) && !/^[-*+]\s*$/.test(line));
  return meaningfulLines.length > 0;
}

function printVersionSnapshot(snapshot, prevAndroid) {
  console.log(`${colors.cyan}📋 当前版本状态${colors.reset}`);

  if (snapshot.desktop) {
    const desktopStatus = snapshot.desktop.consistent
      ? `${colors.green}一致 (v${snapshot.desktop.version})${colors.reset}`
      : `${colors.red}存在不一致或缺失${colors.reset}`;
    console.log(`\n  ${colors.blue}[Windows / Desktop]${colors.reset} ${desktopStatus}`);
    for (const file of snapshot.desktop.files) {
      const value = file.version
        ? `${colors.yellow}v${file.version}${colors.reset}`
        : `${colors.red}${file.error}${colors.reset}`;
      console.log(`    ${file.path}: ${value}`);
    }
  }

  if (snapshot.android) {
    const file = snapshot.android.files[0];
    const value = file?.version
      ? `${colors.yellow}v${file.version}${colors.reset} (versionCode=${file.versionCode ?? '?'})`
      : `${colors.red}${file?.error ?? '未找到'}${colors.reset}`;
    const prevHint = prevAndroid
      ? ` ${colors.gray}| 上一发布: ${prevAndroid.tag} (versionCode=${prevAndroid.versionCode})${colors.reset}`
      : '';
    console.log(`\n  ${colors.blue}[Android]${colors.reset}`);
    console.log(`    ${file.path}: ${value}${prevHint}`);
  }

  if (
    snapshot.desktop?.consistent &&
    snapshot.android?.consistent &&
    snapshot.desktop.version !== snapshot.android.version
  ) {
    console.log(
      `\n${colors.gray}ℹ️  当前双端处于分端独立版本状态：Desktop v${snapshot.desktop.version} / Android v${snapshot.android.version}${colors.reset}`
    );
  }
  console.log('');
}

function runCheckMode(opts) {
  const result = validateReleaseState({
    scope: opts.scope ?? 'all',
    tag: opts.tag,
    checkChangelog: opts.checkChangelog,
    checkAndroidCode: opts.checkAndroidCode
  });

  if (opts.json) {
    const payload = {
      ok: result.ok,
      scope: result.scope,
      tag: result.tag || null,
      expectedVersion: result.expectedVersion || null,
      windowsVersion: result.snapshot?.desktop?.version ?? null,
      androidVersion: result.snapshot?.android?.version ?? null,
      androidVersionCode: result.snapshot?.android?.versionCode ?? null,
      previousAndroidRelease: result.previousAndroidRelease,
      changelog: result.changelog
        ? {
            hasChangelog: result.changelog.hasChangelog,
            hasMeaningfulTagAnnotation: result.changelog.hasMeaningfulTagAnnotation,
            hasNotes: result.changelog.hasNotes,
            missingChangelogs: result.changelog.missingChangelogs
          }
        : null,
      warnings: result.warnings,
      errors: result.errors
    };
    process.stdout.write(JSON.stringify(payload, null, 2) + '\n');
  } else {
    const isCI = process.env.GITHUB_ACTIONS === 'true';
    for (const warning of result.warnings) {
      console.warn(isCI ? `::warning::${warning}` : `${colors.yellow}⚠️  ${warning}${colors.reset}`);
    }
    if (result.ok) {
      const parts = [];
      if (result.snapshot?.desktop?.version) parts.push(`Desktop v${result.snapshot.desktop.version}`);
      if (result.snapshot?.android?.version) {
        parts.push(`Android v${result.snapshot.android.version} (code=${result.snapshot.android.versionCode})`);
      }
      console.log(`${colors.green}✅ 版本校验通过${colors.reset} (${parts.join(' | ')})`);
    } else {
      for (const error of result.errors) {
        console.error(isCI ? `::error::${error}` : `${colors.red}❌ ${error}${colors.reset}`);
      }
    }
  }

  if (!result.ok) {
    process.exit(1);
  }
}

async function repairDesktopInconsistency(snapshot, prompter, opts) {
  if (!snapshot.desktop) return false;
  if (snapshot.desktop.missing.length > 0) {
    const missingList = snapshot.desktop.missing.map((item) => `${item.path} (${item.error})`).join(', ');
    throw new Error(`桌面端存在缺失或无法解析的版本文件: ${missingList}`);
  }
  if (snapshot.desktop.consistent) return false;

  console.log(`${colors.yellow}⚠️  检测到桌面端内部版本文件不一致，请先修复统一再继续。${colors.reset}`);
  const minAllowed = snapshot.desktop.version;
  if (opts.yes || opts.buildCompat) {
    throw new Error(`桌面端版本文件不一致（当前最高 v${minAllowed}），请先手动或交互式统一。`);
  }

  while (true) {
    const answer = (
      await prompter.ask(
        `${colors.cyan}请输入要统一的桌面端版本号${colors.reset} (至少 v${minAllowed}，直接回车取消): `
      )
    ).trim();
    if (!answer) return null;
    const cleaned = answer.replace(/^v/i, '');
    if (!isValidVersion(cleaned)) {
      console.log(`${colors.red}❌ 格式无效，请使用 x.y.z 格式。${colors.reset}`);
      continue;
    }
    if (compareVersions(cleaned, minAllowed) < 0) {
      console.log(`${colors.red}❌ 不允许降级，统一版本必须 >= v${minAllowed}。${colors.reset}`);
      continue;
    }
    await updateAllVersions(cleaned, fs, { scope: 'desktop', dryRun: opts.dryRun });
    return true;
  }
}

async function selectScope(opts, prompter, fullSnapshot) {
  if (opts.scope) return opts.scope;
  if (opts.buildCompat) return 'all';
  if (opts.yes) return 'all';

  const desktopVer = fullSnapshot.desktop?.version ?? '?';
  const androidVer = fullSnapshot.android?.version ?? '?';
  console.log(`${colors.cyan}请选择发布范围:${colors.reset}`);
  console.log(`  1) 全平台同步发版 (vX.Y.Z)          [Desktop v${desktopVer} + Android v${androidVer}]`);
  console.log(`  2) 仅 Windows 桌面端 (windows-vX.Y.Z) [当前 v${desktopVer}]`);
  console.log(`  3) 仅 Android 端 (android-vX.Y.Z)     [当前 v${androidVer}]`);

  while (true) {
    const answer = (await prompter.ask(`${colors.cyan}请输入序号${colors.reset} [默认 1，输入 q 取消]: `)).trim().toLowerCase();
    if (answer === '' || answer === '1' || answer === 'all') return 'all';
    if (answer === '2' || answer === 'desktop' || answer === 'windows') return 'desktop';
    if (answer === '3' || answer === 'android') return 'android';
    if (answer === 'q' || answer === 'quit') return null;
    console.log(`${colors.red}❌ 无效选择，请输入 1 / 2 / 3 或 q。${colors.reset}`);
  }
}

function resolveTargetCandidate(rawInput, baseVersion) {
  const trimmed = String(rawInput ?? '').trim().toLowerCase();
  if (!trimmed) return '';
  if (trimmed === '1' || trimmed === 'patch') return bumpSemver(baseVersion, 'patch');
  if (trimmed === '2' || trimmed === 'minor') return bumpSemver(baseVersion, 'minor');
  if (trimmed === '3' || trimmed === 'major') return bumpSemver(baseVersion, 'major');
  return trimmed.replace(/^v/i, '');
}

function validateCandidateVersion(newVersion, { scope, snapshot, checkGitTags, remote }) {
  if (!isValidVersion(newVersion)) {
    return `无效的版本号格式 '${newVersion}'，请使用 x.y.z（如 1.3.0）。`;
  }

  const floorCandidates = [];
  if (snapshot.desktop?.version) floorCandidates.push(snapshot.desktop.version);
  if (snapshot.android?.version) floorCandidates.push(snapshot.android.version);
  const floorVersion = maxVersion(floorCandidates);
  if (floorVersion && compareVersions(newVersion, floorVersion) <= 0) {
    return `新版本号 (v${newVersion}) 必须严格大于当前目标范围最高版本 (v${floorVersion})。`;
  }

  const tag = formatReleaseTag(newVersion, scope);
  if (checkGitTags) {
    if (localTagExists(tag)) {
      return `本地已存在标签 '${tag}'，请更换新版本号或先处理已有标签。`;
    }
    if (remoteTagStatus(remote, tag) === 'exists') {
      return `远程仓库 '${remote}' 已存在标签 '${tag}'，请更换新版本号。`;
    }
  }
  return null;
}

async function promptForTargetVersion(opts, prompter, { scope, snapshot, checkGitTags, remote }) {
  const baseVersion = snapshot.baseVersion;
  if (!baseVersion) {
    throw new Error('无法确定当前基准版本号');
  }

  if (opts.target) {
    const resolved = resolveTargetCandidate(opts.target, baseVersion);
    const error = validateCandidateVersion(resolved, { scope, snapshot, checkGitTags, remote });
    if (error) throw new Error(error);
    return resolved;
  }

  const patchVer = bumpSemver(baseVersion, 'patch');
  const minorVer = bumpSemver(baseVersion, 'minor');
  const majorVer = bumpSemver(baseVersion, 'major');

  if (!opts.buildCompat) {
    console.log(`${colors.cyan}请选择或输入新版本号${colors.reset} (基准: ${colors.yellow}v${baseVersion}${colors.reset}):`);
    console.log(`  1) patch  → ${colors.green}${patchVer}${colors.reset} (${formatReleaseTag(patchVer, scope)})`);
    console.log(`  2) minor  → ${colors.green}${minorVer}${colors.reset} (${formatReleaseTag(minorVer, scope)})`);
    console.log(`  3) major  → ${colors.green}${majorVer}${colors.reset} (${formatReleaseTag(majorVer, scope)})`);
  }

  while (true) {
    const promptText = opts.buildCompat
      ? `${colors.cyan}请输入新版本号${colors.reset} (当前: ${colors.yellow}v${baseVersion}${colors.reset}, 直接回车跳过): `
      : `${colors.cyan}输入 1/2/3 或自定义 x.y.z${colors.reset} (直接回车取消): `;
    const raw = await prompter.ask(promptText);
    const trimmed = raw.trim();
    if (!trimmed) {
      console.log(`${colors.gray}已取消版本更新${colors.reset}`);
      return null;
    }

    const candidate = resolveTargetCandidate(trimmed, baseVersion);
    const error = validateCandidateVersion(candidate, { scope, snapshot, checkGitTags, remote });
    if (error) {
      console.log(`${colors.red}❌ ${error}${colors.reset}`);
      if (opts.buildCompat) return null;
      continue;
    }
    return candidate;
  }
}

async function ensureChangelogGate({ tag, version, scope, prompter, opts }) {
  const label = parsePlatformFromTag(tag) ? tag : version;
  const dateStr = formatTodayDate();

  while (true) {
    const zhContent = fs.existsSync('CHANGELOG.md') ? fs.readFileSync('CHANGELOG.md', 'utf8') : '';
    const enContent = fs.existsSync('CHANGELOG_en.md') ? fs.readFileSync('CHANGELOG_en.md', 'utf8') : '';
    const sources = resolveReleaseNotesSources({ tag, zhChangelog: zhContent, enChangelog: enContent });
    const zhReady = hasSubstantiveChangelogBody(sources.zhSection);
    const enReady = hasSubstantiveChangelogBody(sources.enSection);

    if (zhReady && enReady) {
      console.log(`${colors.green}✅ 已校验中英文更新日志 (${label}) 均包含实质内容${colors.reset}`);
      return { hasChangelog: true, zhReady, enReady, missing: [] };
    }

    const missing = [];
    if (!zhReady) missing.push('CHANGELOG.md');
    if (!enReady) missing.push('CHANGELOG_en.md');

    console.log(
      `\n${colors.yellow}⚠️  更新日志校验未完整通过${colors.reset}: 以下文件缺少 ## [${label}] 实质内容 → ${missing.join(', ')}`
    );

    if (opts.dryRun) {
      console.log(`${colors.gray}  [dry-run] 实际发版时可在此自动插入模板并等待补写。${colors.reset}`);
      return { hasChangelog: zhReady || enReady, zhReady, enReady, missing };
    }

    if (opts.yes) {
      if (!zhReady && !enReady) {
        throw new Error(`未找到 ## [${label}] 的中英文更新日志，已中止发布（请先补充 CHANGELOG.md / CHANGELOG_en.md）。`);
      }
      console.log(`${colors.yellow}⚠️  继续发布，但建议补齐 ${missing.join(', ')}。${colors.reset}`);
      return { hasChangelog: true, zhReady, enReady, missing };
    }

    const choice = (
      await prompter.ask(
        `${colors.cyan}请选择操作${colors.reset}: [T] 自动插入模板并等待补写 / [R] 我已手动写完，重新检查 / [S] 跳过 / [A] 中止向导 (默认 T): `
      )
    )
      .trim()
      .toLowerCase();

    if (choice === 'a' || choice === 'abort' || choice === 'q') {
      console.log(`${colors.gray}已中止发布向导（版本号文件修改已保留，可随时手动提交或重新校验）。${colors.reset}`);
      return null;
    }

    if (choice === 's' || choice === 'skip') {
      if (!zhReady && !enReady) {
        console.log(
          `${colors.yellow}⚠️  中英文更新日志均缺失：下一步创建 tag 时需输入有效更新说明，否则 GitHub Release CI 将拦截。${colors.reset}`
        );
      }
      return { hasChangelog: zhReady || enReady, zhReady, enReady, missing };
    }

    if (choice === '' || choice === 't' || choice === 'template') {
      const inserted = [];
      if (!sources.zhSection && insertChangelogTemplate('CHANGELOG.md', { label, date: dateStr, lang: 'zh' })) {
        inserted.push('CHANGELOG.md');
      }
      if (!sources.enSection && insertChangelogTemplate('CHANGELOG_en.md', { label, date: dateStr, lang: 'en' })) {
        inserted.push('CHANGELOG_en.md');
      }
      if (inserted.length > 0) {
        console.log(`${colors.green}📝 已在 ${inserted.join(', ')} 顶部插入 ## [${label}] - ${dateStr} 模板${colors.reset}`);
      }
      await prompter.ask(`${colors.cyan}请编辑补全更新内容，保存后按回车重新校验...${colors.reset}`);
      continue;
    }

    if (choice === 'r' || choice === 'recheck') {
      continue;
    }
  }
}

async function runGitReleaseSteps({ tag, version, scope, updatedFiles, changelogState, prompter, opts }) {
  if (!isGitRepo()) {
    console.log(`${colors.yellow}⚠️  当前目录不是 Git 仓库，跳过 commit / tag / push。${colors.reset}`);
    return;
  }

  const branch = getCurrentBranch();
  const remote = getOriginRemote();
  if (!branch) {
    console.log(`${colors.yellow}⚠️  当前处于 detached HEAD 状态，无法自动推送分支。${colors.reset}`);
  } else if (branch !== 'main' && branch !== 'master') {
    console.log(`${colors.yellow}⚠️  当前分支为 '${branch}'（非 main 分支）${colors.reset}`);
    if (!opts.yes && !opts.dryRun) {
      const cont = (await prompter.ask(`${colors.yellow}确认在分支 '${branch}' 上执行发布？(y/N): ${colors.reset}`)).trim().toLowerCase();
      if (cont !== 'y' && cont !== 'yes') {
        console.log(`${colors.gray}已中止 Git 发布步骤。${colors.reset}`);
        return;
      }
    }
  }

  const releaseAllowlist = new Set(updatedFiles.map((item) => item.filePath.replace(/\\/g, '/')));
  const statusEntries = listGitStatusPaths();
  for (const changelogFile of ['CHANGELOG.md', 'CHANGELOG_en.md']) {
    if (statusEntries.some((entry) => entry.path === changelogFile)) {
      releaseAllowlist.add(changelogFile);
    }
  }

  const filesToCommit = statusEntries
    .map((entry) => entry.path)
    .filter((filePath) => releaseAllowlist.has(filePath));
  const unrelatedDirty = statusEntries.filter((entry) => !releaseAllowlist.has(entry.path));
  const stagedOther = listStagedPaths().filter((filePath) => !releaseAllowlist.has(filePath));

  if (unrelatedDirty.length > 0) {
    console.log(`\n${colors.yellow}⚠️  检测到工作区存在非发版相关的未提交改动（不会包含进本次发版提交）:${colors.reset}`);
    for (const item of unrelatedDirty.slice(0, 12)) {
      console.log(`    ${colors.gray}${item.status} ${item.path}${colors.reset}`);
    }
    if (unrelatedDirty.length > 12) {
      console.log(`    ${colors.gray}... 其余 ${unrelatedDirty.length - 12} 项${colors.reset}`);
    }
    if (stagedOther.length > 0) {
      console.log(`${colors.gray}ℹ️  将使用 git commit --only 隔离提交，不会误提交你已暂存的其他文件。${colors.reset}`);
    }
  }

  const commitMessage = `release: ${tag}`;
  let tagMessage = `Release ${tag}`;

  if (!changelogState.hasChangelog) {
    if (opts.dryRun) {
      tagMessage = `- ${tag} release notes (dry-run)`;
    } else if (opts.yes) {
      throw new Error('缺少更新日志且非交互模式未提供 tag annotation，已中止打标签。');
    } else {
      while (true) {
        const note = (
          await prompter.ask(
            `${colors.cyan}请输入写入 annotated tag 的更新说明${colors.reset} (CI 要求非空实质内容，直接回车取消打标签): `
          )
        ).trim();
        if (!note) {
          console.log(`${colors.gray}已跳过 commit 与 tag。${colors.reset}`);
          return;
        }
        const check = resolveReleaseNotesSources({ tag, tagAnnotation: note });
        if (!check.hasMeaningfulTagAnnotation) {
          console.log(`${colors.red}❌ 更新说明不能仅为版本号样板，请填写实际变更摘要。${colors.reset}`);
          continue;
        }
        tagMessage = note;
        break;
      }
    }
  }

  console.log(`\n${colors.cyan}📦 Git 发布计划${colors.reset}`);
  console.log(`  分支:    ${branch ?? '(detached HEAD)'}`);
  console.log(`  提交信息: ${commitMessage}`);
  console.log(`  提交文件: ${opts.dryRun ? [...releaseAllowlist].join(', ') : filesToCommit.join(', ') || '(无变更)'}`);
  console.log(`  创建标签: ${tag} (annotated: "${tagMessage}")`);

  if (opts.dryRun) {
    if (branch && remote) {
      console.log(`  [dry-run] 将推送: git push ${remote} ${branch} && git push ${remote} refs/tags/${tag}`);
    }
    console.log(`\n${colors.green}🧪 演练完成，未修改任何文件或 Git 状态。${colors.reset}`);
    return;
  }

  // 提交前最后运行一次严格门禁（不含 tag 自身，因为 tag 还没创建）
  const preCommitCheck = validateReleaseState({
    scope,
    expectedVersion: version,
    checkChangelog: false,
    checkAndroidCode: scope === 'all' || scope === 'android'
  });
  if (!preCommitCheck.ok) {
    throw new Error(`提交前校验失败:\n  - ${preCommitCheck.errors.join('\n  - ')}`);
  }

  if (!opts.yes) {
    const confirmCommit = (
      await prompter.ask(`\n${colors.yellow}确认执行 git commit 并创建标签 ${tag}？(Y/n): ${colors.reset}`)
    )
      .trim()
      .toLowerCase();
    if (confirmCommit !== '' && confirmCommit !== 'y' && confirmCommit !== 'yes') {
      console.log(`${colors.gray}已跳过 commit 与 tag，版本号改动仍保留在工作区。${colors.reset}`);
      return;
    }
  }

  if (filesToCommit.length === 0) {
    throw new Error('未检测到任何待提交的发版文件变更。');
  }

  runGit(['commit', '--only', '-m', commitMessage, '--', ...filesToCommit], { inherit: true });
  console.log(`${colors.green}✅ 已创建提交: ${commitMessage}${colors.reset}`);

  if (localTagExists(tag)) {
    throw new Error(`标签 '${tag}' 已存在，无法重复创建。`);
  }
  runGit(['tag', '-a', tag, '-m', tagMessage], { inherit: true });
  console.log(`${colors.green}✅ 已创建标签: ${tag}${colors.reset}`);

  if (!remote || !branch) {
    console.log(`${colors.yellow}⚠️  未检测到远端仓库或当前无活动分支，请手动推送提交与标签。${colors.reset}`);
    return;
  }

  console.log(`\n${colors.yellow}🚀 推送确认${colors.reset}`);
  console.log(`  将依次执行:`);
  console.log(`    git push ${remote} ${branch}`);
  console.log(`    git push ${remote} refs/tags/${tag}`);
  console.log(`  ${colors.gray}注意：推送标签后将立即触发 GitHub Actions Release 构建与发布。${colors.reset}`);

  let shouldPush = false;
  if (opts.yes) {
    shouldPush = opts.push;
  } else {
    const answer = (await prompter.ask(`${colors.cyan}是否立即推送分支与标签到 ${remote}？(y/N): ${colors.reset}`))
      .trim()
      .toLowerCase();
    shouldPush = answer === 'y' || answer === 'yes';
  }

  if (!shouldPush) {
    console.log(`\n${colors.green}✅ 本地发版已就绪！准备好后可运行以下命令触发发布:${colors.reset}`);
    console.log(`  git push ${remote} ${branch} && git push ${remote} refs/tags/${tag}`);
    return;
  }

  runGit(['push', remote, branch], { inherit: true });
  runGit(['push', remote, `refs/tags/${tag}`], { inherit: true });
  console.log(`\n${colors.green}🎉 已成功推送 ${branch} 与标签 ${tag}！${colors.reset}`);
}

async function runWizard(opts) {
  const prompter = createPrompter();
  try {
    console.log(`${colors.magenta}🚀 RePKG-GUI 版本发布向导${colors.reset}${opts.dryRun ? ` ${colors.yellow}(演练模式)${colors.reset}` : ''}\n`);

    const initialScope = opts.scope ?? 'all';
    let fullSnapshot = inspectVersions(initialScope, fs);

    // 任意目标范围有缺失文件时立即报错退出，避免进入半残状态
    const allMissing = [
      ...(fullSnapshot.desktop?.missing ?? []),
      ...(fullSnapshot.android?.missing ?? [])
    ];
    if (allMissing.length > 0) {
      throw new Error(
        `版本文件缺失或损坏: ${allMissing.map((item) => `${item.path} (${item.error})`).join(', ')}`
      );
    }

    const inGitRepo = isGitRepo();
    const remote = inGitRepo ? getOriginRemote() : null;
    const prevAndroidForDisplay =
      fullSnapshot.android && inGitRepo
        ? findPreviousAndroidRelease({ targetVersion: bumpSemver(fullSnapshot.android.version, 'patch') })
        : null;

    printVersionSnapshot(fullSnapshot, prevAndroidForDisplay);

    const repaired = await repairDesktopInconsistency(fullSnapshot, prompter, opts);
    if (repaired === null) return;
    if (repaired === true && !opts.dryRun) {
      fullSnapshot = inspectVersions(initialScope, fs);
    }

    const scope = await selectScope(opts, prompter, fullSnapshot);
    if (!scope) {
      console.log(`${colors.gray}已取消发布${colors.reset}`);
      return;
    }

    const scopedSnapshot = inspectVersions(scope, fs);
    const newVersion = await promptForTargetVersion(opts, prompter, {
      scope,
      snapshot: scopedSnapshot,
      checkGitTags: inGitRepo && !opts.noGit,
      remote
    });
    if (!newVersion) return;

    const tag = formatReleaseTag(newVersion, scope);
    const prevAndroid =
      (scope === 'all' || scope === 'android') && inGitRepo
        ? findPreviousAndroidRelease({ currentTag: tag, targetVersion: newVersion })
        : null;

    if (!opts.yes && !opts.buildCompat) {
      const files = resolveFiles(scope);
      console.log(`\n${colors.cyan}即将更新 ${files.length} 个文件为 v${newVersion} (目标标签: ${tag})${colors.reset}`);
      const confirm = (
        await prompter.ask(`${colors.yellow}确认写入新版本号？(Y/n): ${colors.reset}`)
      )
        .trim()
        .toLowerCase();
      if (confirm !== '' && confirm !== 'y' && confirm !== 'yes') {
        console.log(`${colors.gray}已取消版本更新${colors.reset}`);
        return;
      }
    }

    const updatedFiles = await updateAllVersions(newVersion, fs, {
      scope,
      dryRun: opts.dryRun,
      minVersionCode: prevAndroid?.versionCode ?? null
    });

    if (opts.noGit) {
      console.log(`\n${colors.green}🎉 版本号已更新为 v${newVersion}${colors.reset} (目标标签: ${tag})`);
      return;
    }

    const changelogState = await ensureChangelogGate({
      tag,
      version: newVersion,
      scope,
      prompter,
      opts
    });
    if (!changelogState) return;

    await runGitReleaseSteps({
      tag,
      version: newVersion,
      scope,
      updatedFiles,
      changelogState,
      prompter,
      opts
    });
  } finally {
    prompter.close();
  }
}

async function main() {
  const opts = parseCliArgs(process.argv.slice(2));
  if (opts.help) {
    printHelp();
    return;
  }
  if (opts.check) {
    runCheckMode(opts);
    return;
  }
  await runWizard(opts);
}

const isMain =
  Boolean(process.argv[1]) &&
  path.resolve(process.argv[1]).toLowerCase() === path.resolve(fileURLToPath(import.meta.url)).toLowerCase();

if (isMain) {
  main().catch((error) => {
    console.error(`${colors.red}❌ 版本发布执行失败:${colors.reset}`, error.message ?? error);
    process.exit(1);
  });
}

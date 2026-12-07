import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {
  bumpSemver,
  findPreviousAndroidRelease,
  formatReleaseTag,
  insertChangelogTemplate,
  inspectVersions,
  parseCliArgs,
  updateAllVersions,
  validateReleaseState
} from '../scripts/version-manager.js';

function writeVersionFixture(root, { desktop = '1.2.0', android = '1.2.0', androidCode = 2, lockVersion = desktop } = {}) {
  const files = [
    ['package.json', JSON.stringify({ name: 'repkg-gui', version: desktop }, null, 2) + '\n'],
    ['src-tauri/tauri.conf.json', JSON.stringify({ productName: 'repkg-gui', version: desktop }, null, 2) + '\n'],
    [
      'src-tauri/Cargo.toml',
      `[package]\nname = "repkg-gui"\nauthors = ["NaiHe"]\nversion = "${desktop}"\n\n[dependencies]\nserde = { version = "1.0.0" }\n`
    ],
    [
      'src-tauri/Cargo.lock',
      `[[package]]\nname = "dep"\nversion = "1.0.0"\n\n[[package]]\nname = "repkg-gui"\nversion = "${lockVersion}"\n`
    ],
    [
      'installer/src-tauri/tauri.conf.json',
      JSON.stringify({ productName: 'repkg-gui-installer', version: desktop }, null, 2) + '\n'
    ],
    [
      'installer/src-tauri/Cargo.toml',
      `[package]\nname = "repkg-gui-installer"\nauthors = ["NaiHe"]\nversion = "${desktop}"\n\n[dependencies]\nserde = "1.0.0"\n`
    ],
    [
      'installer/src-tauri/Cargo.lock',
      `[[package]]\r\nname = "repkg-gui-installer"\r\nversion = "${lockVersion}"\r\n`
    ],
    [
      'android/app/build.gradle.kts',
      `android {\n    defaultConfig {\n        versionCode = ${androidCode}\n        versionName = "${android}"\n    }\n}\n`
    ]
  ];

  for (const [rel, content] of files) {
    const abs = path.join(root, rel);
    fs.mkdirSync(path.dirname(abs), { recursive: true });
    fs.writeFileSync(abs, content, 'utf8');
  }
}

function git(cwd, args) {
  return execFileSync('git', args, {
    cwd,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe']
  });
}

test('parseCliArgs rejects conflicting scopes and unknown flags', () => {
  assert.throws(() => parseCliArgs(['--desktop', '--android']), /范围参数冲突/);
  assert.throws(() => parseCliArgs(['--unknown-flag']), /未知参数/);
  assert.throws(() => parseCliArgs(['--tag']), /缺少标签值/);

  const parsed = parseCliArgs(['minor', '--android', '--dry-run', '--no-git', '-y']);
  assert.equal(parsed.target, 'minor');
  assert.equal(parsed.scope, 'android');
  assert.equal(parsed.dryRun, true);
  assert.equal(parsed.noGit, true);
  assert.equal(parsed.yes, true);

  assert.equal(bumpSemver('1.2.3', 'patch'), '1.2.4');
  assert.equal(bumpSemver('1.2.3', 'minor'), '1.3.0');
  assert.equal(bumpSemver('1.2.3', 'major'), '2.0.0');
  assert.equal(formatReleaseTag('1.3.0', 'all'), 'v1.3.0');
  assert.equal(formatReleaseTag('1.3.0', 'desktop'), 'windows-v1.3.0');
  assert.equal(formatReleaseTag('1.3.0', 'android'), 'android-v1.3.0');
});

test('inspectVersions and validateReleaseState handle cross-platform drift, Cargo.lock mismatch, and dependency safety', async () => {
  const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'repkg-ver-validate-'));
  const prevCwd = process.cwd();
  try {
    writeVersionFixture(tempRoot, { desktop: '1.2.0', android: '1.2.1', androidCode: 3 });
    process.chdir(tempRoot);

    const snap = inspectVersions('all');
    assert.equal(snap.desktop.consistent, true);
    assert.equal(snap.desktop.version, '1.2.0');
    assert.equal(snap.android.version, '1.2.1');
    assert.equal(snap.android.versionCode, 3);
    assert.equal(snap.baseVersion, '1.2.1');

    // Dry-run does not touch disk
    await updateAllVersions('1.3.0', fs, { scope: 'all', dryRun: true, silent: true });
    assert.equal(JSON.parse(fs.readFileSync('package.json', 'utf8')).version, '1.2.0');

    // Same-version or lower-version update never erroneously increments Android versionCode
    await updateAllVersions('1.2.1', fs, { scope: 'android', silent: true });
    assert.match(fs.readFileSync('android/app/build.gradle.kts', 'utf8'), /versionCode = 3/);

    // Upgrading desktop updates [package] version while preserving [dependencies] version
    await updateAllVersions('1.3.0', fs, { scope: 'desktop', silent: true });
    const cargoToml = fs.readFileSync('src-tauri/Cargo.toml', 'utf8');
    assert.match(cargoToml, /version = "1\.3\.0"/);
    assert.match(cargoToml, /serde = \{ version = "1\.0\.0" \}/);

    // Cargo.lock drift is caught by validateReleaseState
    writeVersionFixture(tempRoot, { desktop: '1.3.0', android: '1.3.0', androidCode: 4, lockVersion: '1.2.0' });
    const lockMismatch = validateReleaseState({ tag: 'v1.3.0', checkAndroidCode: false });
    assert.equal(lockMismatch.ok, false);
    assert.ok(lockMismatch.errors.some((e) => e.includes('Cargo.lock')));
  } finally {
    process.chdir(prevCwd);
    fs.rmSync(tempRoot, { recursive: true, force: true });
  }
});

test('findPreviousAndroidRelease and validateReleaseState enforce monotonic Android versionCode', () => {
  const tags = ['v1.1.0', 'v1.2.0', 'windows-v1.2.1', 'android-v1.2.1', 'v1.3.0'];
  const gradleByTag = {
    'v1.1.0': null,
    'v1.2.0': 'defaultConfig {\n    versionCode = 2\n    versionName = "1.2.0"\n}',
    'android-v1.2.1': 'defaultConfig {\n    versionCode = 3\n    versionName = "1.2.1"\n}',
    'v1.3.0': 'defaultConfig {\n    versionCode = 4\n    versionName = "1.3.0"\n}'
  };

  const prevFor130 = findPreviousAndroidRelease({
    currentTag: 'v1.3.0',
    targetVersion: '1.3.0',
    tags,
    readFileAtTag: (tag) => gradleByTag[tag] ?? null
  });
  assert.deepEqual(prevFor130, { tag: 'android-v1.2.1', version: '1.2.1', versionCode: 3 });

  const prevFor120 = findPreviousAndroidRelease({
    currentTag: 'v1.2.0',
    targetVersion: '1.2.0',
    tags,
    readFileAtTag: (tag) => gradleByTag[tag] ?? null
  });
  assert.equal(prevFor120, null);

  const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'repkg-android-code-'));
  const prevCwd = process.cwd();
  try {
    writeVersionFixture(tempRoot, { desktop: '1.3.0', android: '1.3.0', androidCode: 3 });
    process.chdir(tempRoot);

    const staleCode = validateReleaseState({
      tag: 'v1.3.0',
      checkAndroidCode: true,
      previousAndroidRelease: prevFor130
    });
    assert.equal(staleCode.ok, false);
    assert.ok(staleCode.errors.some((e) => e.includes('versionCode (3)') && e.includes('android-v1.2.1')));

    writeVersionFixture(tempRoot, { desktop: '1.3.0', android: '1.3.0', androidCode: 4 });
    const bumpedCode = validateReleaseState({
      tag: 'v1.3.0',
      checkAndroidCode: true,
      previousAndroidRelease: prevFor130
    });
    assert.equal(bumpedCode.ok, true);
  } finally {
    process.chdir(prevCwd);
    fs.rmSync(tempRoot, { recursive: true, force: true });
  }
});

test('insertChangelogTemplate inserts bilingual heading idempotently and preserves EOL', () => {
  const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'repkg-changelog-tpl-'));
  try {
    const zhPath = path.join(tempRoot, 'CHANGELOG.md');
    fs.writeFileSync(zhPath, '# 更新日志\r\n\r\n## [1.2.0] - 2026-12-06\r\n- 旧记录\r\n', 'utf8');

    assert.equal(insertChangelogTemplate(zhPath, { label: '1.3.0', date: '2026-12-08', lang: 'zh' }), true);
    assert.equal(insertChangelogTemplate(zhPath, { label: '1.3.0', date: '2026-12-08', lang: 'zh' }), false);

    const content = fs.readFileSync(zhPath, 'utf8');
    assert.ok(content.includes('## [1.3.0] - 2026-12-08\r\n'));
    assert.ok(content.indexOf('## [1.3.0]') < content.indexOf('## [1.2.0]'));
  } finally {
    fs.rmSync(tempRoot, { recursive: true, force: true });
  }
});

test('release wizard commits only release files, isolates unrelated staged changes, and creates annotated tag', () => {
  const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'repkg-release-e2e-'));
  try {
    git(tempRoot, ['init', '-b', 'main']);
    git(tempRoot, ['config', 'user.name', 'Test User']);
    git(tempRoot, ['config', 'user.email', 'test@example.com']);

    writeVersionFixture(tempRoot, { desktop: '1.2.0', android: '1.2.0', androidCode: 2 });
    fs.writeFileSync(path.join(tempRoot, 'CHANGELOG.md'), '# 更新日志\n\n## [1.2.0] - 2026-12-06\n- 初始版本\n', 'utf8');
    fs.writeFileSync(path.join(tempRoot, 'CHANGELOG_en.md'), '# Changelog\n\n## [1.2.0] - 2026-12-06\n- Initial\n', 'utf8');
    fs.writeFileSync(path.join(tempRoot, 'unrelated.txt'), 'original\n', 'utf8');
    fs.writeFileSync(path.join(tempRoot, 'staged-unrelated.txt'), 'before\n', 'utf8');

    git(tempRoot, ['add', '.']);
    git(tempRoot, ['commit', '-m', 'release: v1.2.0']);
    git(tempRoot, ['tag', '-a', 'v1.2.0', '-m', 'Release v1.2.0']);

    // Prepare 1.3.0 changelog entries + unrelated dirty and staged files
    fs.writeFileSync(
      path.join(tempRoot, 'CHANGELOG.md'),
      '# 更新日志\n\n## [1.3.0] - 2026-12-08\n- 新增发布向导\n\n## [1.2.0] - 2026-12-06\n- 初始版本\n',
      'utf8'
    );
    fs.writeFileSync(
      path.join(tempRoot, 'CHANGELOG_en.md'),
      '# Changelog\n\n## [1.3.0] - 2026-12-08\n- Added release wizard\n\n## [1.2.0] - 2026-12-06\n- Initial\n',
      'utf8'
    );
    fs.writeFileSync(path.join(tempRoot, 'unrelated.txt'), 'dirty\n', 'utf8');
    fs.writeFileSync(path.join(tempRoot, 'staged-unrelated.txt'), 'staged\n', 'utf8');
    git(tempRoot, ['add', 'staged-unrelated.txt']);

    const scriptPath = path.resolve('scripts/version-manager.js');
    const run = spawnSync(process.execPath, [scriptPath, 'minor', '--all', '--yes'], {
      cwd: tempRoot,
      encoding: 'utf8'
    });
    assert.equal(run.status, 0, run.stderr || run.stdout);

    assert.equal(git(tempRoot, ['log', '-1', '--pretty=%s']).trim(), 'release: v1.3.0');
    const committedFiles = git(tempRoot, ['show', '--pretty=format:', '--name-only', 'HEAD'])
      .split(/\r?\n/)
      .map((item) => item.trim())
      .filter(Boolean)
      .sort();
    assert.ok(committedFiles.includes('package.json'));
    assert.ok(committedFiles.includes('src-tauri/Cargo.lock'));
    assert.ok(committedFiles.includes('android/app/build.gradle.kts'));
    assert.ok(committedFiles.includes('CHANGELOG.md'));
    assert.ok(committedFiles.includes('CHANGELOG_en.md'));
    assert.equal(committedFiles.includes('unrelated.txt'), false);
    assert.equal(committedFiles.includes('staged-unrelated.txt'), false);

    // Unrelated staged file remains staged and untouched
    assert.equal(git(tempRoot, ['diff', '--cached', '--name-only']).trim(), 'staged-unrelated.txt');

    // Tag exists and is annotated
    assert.equal(git(tempRoot, ['for-each-ref', '--format=%(objecttype)', 'refs/tags/v1.3.0']).trim(), 'tag');

    // CI check command passes against new tag
    const check = spawnSync(
      process.execPath,
      [scriptPath, '--check', '--tag', 'v1.3.0', '--check-changelog', '--json'],
      { cwd: tempRoot, encoding: 'utf8' }
    );
    assert.equal(check.status, 0, check.stderr || check.stdout);
    const payload = JSON.parse(check.stdout);
    assert.equal(payload.ok, true);
    assert.equal(payload.windowsVersion, '1.3.0');
    assert.equal(payload.androidVersion, '1.3.0');
    assert.equal(payload.androidVersionCode, 3);
    assert.equal(payload.previousAndroidRelease.tag, 'v1.2.0');
    assert.equal(payload.previousAndroidRelease.versionCode, 2);
  } finally {
    fs.rmSync(tempRoot, { recursive: true, force: true });
  }
});

test('installer UI does not hardcode static release versions', () => {
  const html = fs.readFileSync('installer/ui/index.html', 'utf8');
  const js = fs.readFileSync('installer/ui/main.js', 'utf8');

  assert.match(html, /<span class="version-pill" id="app-version" hidden><\/span>/);
  assert.match(js, /version:\s*''/);
});

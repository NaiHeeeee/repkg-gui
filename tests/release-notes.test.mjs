import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  buildDownloadSection,
  composeReleaseNotes,
  extractChangelogSection,
  isMeaningfulTagAnnotation,
  normalizeVersionFromTag,
  parsePlatformFromTag,
  resolveReleaseNotesSources
} from '../scripts/build-release-notes.mjs';

test('normalizeVersionFromTag and parsePlatformFromTag handle unified and platform tags', () => {
  assert.equal(normalizeVersionFromTag('v1.1.0'), '1.1.0');
  assert.equal(normalizeVersionFromTag('android-v1.2.3'), '1.2.3');
  assert.equal(normalizeVersionFromTag('macos-v2.0.0'), '2.0.0');
  assert.equal(normalizeVersionFromTag('0.6.3'), '0.6.3');

  assert.equal(parsePlatformFromTag('v1.2.0'), null);
  assert.equal(parsePlatformFromTag('android-v1.2.3'), 'android');
  assert.equal(parsePlatformFromTag('windows-v1.2.3'), 'windows');
  assert.equal(parsePlatformFromTag('macos-v2.0.0'), 'macos');
});

test('extractChangelogSection extracts matching version cleanly from repo changelogs', () => {
  const zh = readFileSync('CHANGELOG.md', 'utf8');
  const en = readFileSync('CHANGELOG_en.md', 'utf8');
  const zhSection = extractChangelogSection(zh, '1.1.0');
  const enSection = extractChangelogSection(en, '1.1.0');

  assert.match(zhSection, /安卓 `\.mpkg` 支持/);
  assert.doesNotMatch(zhSection, /## \[1\.0\.0\]/);
  assert.match(enSection, /Android `\.mpkg` packages|Android \.mpkg packages/);
  assert.doesNotMatch(enSection, /## \[1\.0\.0\]/);
});

test('composeReleaseNotes embeds download badges, OS table, bilingual sections, and full changelog links', () => {
  const zh = readFileSync('CHANGELOG.md', 'utf8');
  const en = readFileSync('CHANGELOG_en.md', 'utf8');
  const notes = composeReleaseNotes({
    tag: 'v1.1.0',
    repo: 'NaiHeeeee/repkg-gui',
    zhChangelog: zh,
    enChangelog: en,
    tagAnnotation: 'ignored when changelog section exists'
  });

  assert.match(
    notes,
    /<div align="left">\n\n\[!\[Release Downloads\]\(https:\/\/img\.shields\.io\/github\/downloads\/NaiHeeeee\/repkg-gui\/v1\.1\.0\/total\?style=flat-square&logo=github\)\]\([^\n]+\)\n\n<\/div>/
  );
  assert.match(
    notes,
    /https:\/\/github\.com\/NaiHeeeee\/repkg-gui\/releases\/download\/v1\.1\.0\/repkg-gui_1\.1\.0_x64-installer\.exe/
  );
  assert.match(
    notes,
    /https:\/\/github\.com\/NaiHeeeee\/repkg-gui\/releases\/download\/v1\.1\.0\/repkg-gui_1\.1\.0_x64\.zip/
  );
  assert.match(
    notes,
    /https:\/\/github\.com\/NaiHeeeee\/repkg-gui\/releases\/download\/v1\.1\.0\/repkg-gui_1\.1\.0_android-arm64-v8a\.apk/
  );
  assert.match(notes, /<td>Windows<\/td>/);
  assert.match(notes, /<td>Android<\/td>/);
  assert.doesNotMatch(notes, /<div align="center">/);
  assert.match(notes, /repkg-core/);
  assert.match(notes, /<summary>English Changelog<\/summary>/);
  assert.match(notes, /https:\/\/github\.com\/NaiHeeeee\/repkg-gui\/blob\/v1\.1\.0\/CHANGELOG\.md/);
  assert.match(notes, /https:\/\/github\.com\/NaiHeeeee\/repkg-gui\/blob\/v1\.1\.0\/CHANGELOG_en\.md/);
});

test('composeReleaseNotes scopes platform tags to matching OS downloads and falls back to git tag annotation', () => {
  const notes = composeReleaseNotes({
    tag: 'android-v9.9.9',
    repo: 'NaiHeeeee/repkg-gui',
    zhChangelog: '# Changelog\n',
    enChangelog: '# Changelog\n',
    tagAnnotation: '- Hotfix release note from git tag'
  });

  assert.match(notes, /<td>Android<\/td>/);
  assert.match(
    notes,
    /https:\/\/github\.com\/NaiHeeeee\/repkg-gui\/releases\/download\/android-v9\.9\.9\/repkg-gui_9\.9\.9_android-arm64-v8a\.apk/
  );
  assert.doesNotMatch(notes, /<td>Windows<\/td>/);
  assert.doesNotMatch(notes, /x64-installer\.exe/);
  assert.match(notes, /Hotfix release note from git tag/);
  assert.match(notes, /blob\/android-v9\.9\.9\/CHANGELOG\.md/);

  assert.equal(buildDownloadSection({ tag: '', repo: 'NaiHeeeee/repkg-gui' }), '');

  const windowsOnly = buildDownloadSection({
    tag: 'v1.2.0',
    repo: 'NaiHeeeee/repkg-gui',
    platformIds: ['windows']
  });
  assert.match(windowsOnly, /<div align="left">\n\n\[!\[Release Downloads\][^\n]+\n\n<\/div>/);
  assert.doesNotMatch(windowsOnly, /<div align="center">/);
  assert.match(windowsOnly, /<td>Windows<\/td>/);
  assert.doesNotMatch(windowsOnly, /<td>Android<\/td>/);
});

test('extractChangelogSection prefers platform-scoped heading before generic version heading', () => {
  const md = [
    '# Changelog',
    '',
    '## [android-v1.2.1] - 2026-12-08',
    '- Android hotfix only',
    '',
    '## [windows-v1.2.1] - 2026-12-08',
    '- Windows hotfix only',
    '',
    '## [1.2.1] - 2026-12-08',
    '- Shared fallback'
  ].join('\n');

  assert.equal(extractChangelogSection(md, '1.2.1', { tag: 'android-v1.2.1' }), '- Android hotfix only');
  assert.equal(extractChangelogSection(md, '1.2.1', { tag: 'windows-v1.2.1' }), '- Windows hotfix only');
  assert.equal(extractChangelogSection(md, '1.2.1', { tag: 'v1.2.1' }), '- Shared fallback');
  assert.equal(extractChangelogSection('# Changelog\n\n## [1.2.1]\n- Shared\n', '1.2.1', { tag: 'android-v1.2.1' }), '- Shared');
});

test('isMeaningfulTagAnnotation and --require-notes reject boilerplate-only release notes', () => {
  assert.equal(isMeaningfulTagAnnotation('Release v1.3.0', 'v1.3.0'), false);
  assert.equal(isMeaningfulTagAnnotation('release: android-v1.3.1', 'android-v1.3.1'), false);
  assert.equal(isMeaningfulTagAnnotation('- Fixed crash on startup', 'v1.3.0'), true);

  const missing = resolveReleaseNotesSources({
    tag: 'v1.3.0',
    zhChangelog: '# Changelog\n',
    enChangelog: '# Changelog\n',
    tagAnnotation: 'Release v1.3.0'
  });
  assert.equal(missing.hasNotes, false);

  const zhOnly = resolveReleaseNotesSources({
    tag: 'v1.3.0',
    zhChangelog: '## [1.3.0] - 2026-12-08\n- 仅中文日志\n',
    enChangelog: '# Changelog\n',
    tagAnnotation: 'Release v1.3.0'
  });
  assert.equal(zhOnly.hasNotes, true);
  assert.deepEqual(zhOnly.missingChangelogs, ['CHANGELOG_en.md']);

  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'repkg-notes-cli-'));
  try {
    const zhFile = path.join(tempDir, 'CHANGELOG.md');
    const enFile = path.join(tempDir, 'CHANGELOG_en.md');
    fs.writeFileSync(zhFile, '# Changelog\n', 'utf8');
    fs.writeFileSync(enFile, '# Changelog\n', 'utf8');
    const scriptPath = path.resolve('scripts/build-release-notes.mjs');

    const failRes = spawnSync(
      process.execPath,
      [scriptPath, '--tag', 'v9.8.7', '--zh', zhFile, '--en', enFile, '--require-notes'],
      { encoding: 'utf8' }
    );
    assert.notEqual(failRes.status, 0);
    assert.match(failRes.stderr, /Missing release notes/);

    fs.writeFileSync(zhFile, '# Changelog\n\n## [9.8.7]\n- 修复问题\n', 'utf8');
    const warnRes = spawnSync(
      process.execPath,
      [scriptPath, '--tag', 'v9.8.7', '--zh', zhFile, '--en', enFile, '--require-notes'],
      { encoding: 'utf8' }
    );
    assert.equal(warnRes.status, 0);
    assert.match(warnRes.stderr, /CHANGELOG_en\.md/);
  } finally {
    fs.rmSync(tempDir, { recursive: true, force: true });
  }
});

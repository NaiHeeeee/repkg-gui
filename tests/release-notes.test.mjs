import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  composeReleaseNotes,
  extractChangelogSection,
  normalizeVersionFromTag
} from '../scripts/build-release-notes.mjs';

test('normalizeVersionFromTag handles desktop and android tags', () => {
  assert.equal(normalizeVersionFromTag('v1.1.0'), '1.1.0');
  assert.equal(normalizeVersionFromTag('android-v1.2.3'), '1.2.3');
  assert.equal(normalizeVersionFromTag('0.6.3'), '0.6.3');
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

test('composeReleaseNotes embeds bilingual sections and full changelog links', () => {
  const zh = readFileSync('CHANGELOG.md', 'utf8');
  const en = readFileSync('CHANGELOG_en.md', 'utf8');
  const notes = composeReleaseNotes({
    tag: 'v1.1.0',
    repo: 'NaiHeeeee/repkg-gui',
    zhChangelog: zh,
    enChangelog: en,
    tagAnnotation: 'ignored when changelog section exists'
  });

  assert.match(notes, /repkg-core/);
  assert.match(notes, /<summary>English Changelog<\/summary>/);
  assert.match(notes, /https:\/\/github\.com\/NaiHeeeee\/repkg-gui\/blob\/v1\.1\.0\/CHANGELOG\.md/);
  assert.match(notes, /https:\/\/github\.com\/NaiHeeeee\/repkg-gui\/blob\/v1\.1\.0\/CHANGELOG_en\.md/);
});

test('composeReleaseNotes falls back to git tag annotation when version is not yet in changelog', () => {
  const notes = composeReleaseNotes({
    tag: 'android-v9.9.9',
    repo: 'NaiHeeeee/repkg-gui',
    zhChangelog: '# Changelog\n',
    enChangelog: '# Changelog\n',
    tagAnnotation: '- Hotfix release note from git tag'
  });

  assert.match(notes, /Hotfix release note from git tag/);
  assert.match(notes, /blob\/android-v9\.9\.9\/CHANGELOG\.md/);
});

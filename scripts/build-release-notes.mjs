#!/usr/bin/env node
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

export function normalizeVersionFromTag(tag) {
  return String(tag ?? '')
    .trim()
    .replace(/^android-/i, '')
    .replace(/^v/i, '');
}

export function extractChangelogSection(markdown, version) {
  if (!markdown || !version) return '';
  const escaped = version.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const lines = markdown.replace(/\r\n/g, '\n').split('\n');
  const startPattern = new RegExp(`^##\\s+\\[${escaped}\\](?:\\s|$)`);
  const startIdx = lines.findIndex((line) => startPattern.test(line.trim()));
  if (startIdx === -1) return '';

  const collected = [];
  for (let i = startIdx + 1; i < lines.length; i++) {
    const trimmed = lines[i].trim();
    if (/^##\s+/.test(trimmed) || /^---+$/.test(trimmed)) {
      break;
    }
    collected.push(lines[i]);
  }
  return collected.join('\n').trim();
}

export function composeReleaseNotes({
  tag,
  repo = 'NaiHeeeee/repkg-gui',
  zhChangelog = '',
  enChangelog = '',
  tagAnnotation = ''
}) {
  const version = normalizeVersionFromTag(tag);
  const zhSection = extractChangelogSection(zhChangelog, version);
  const enSection = extractChangelogSection(enChangelog, version);
  const cleanTagNotes = String(tagAnnotation ?? '').trim();

  const parts = [];
  if (zhSection) {
    parts.push(zhSection);
    if (enSection) {
      parts.push(`<details>\n<summary>English Changelog</summary>\n\n${enSection}\n\n</details>`);
    }
  } else if (enSection) {
    parts.push(enSection);
  } else if (cleanTagNotes) {
    parts.push(cleanTagNotes);
  }

  const ref = String(tag ?? '').trim() || 'main';
  const base = `https://github.com/${repo}/blob/${encodeURIComponent(ref)}`;
  parts.push(
    `---\n\n**完整更新日志 / Full Changelog**: [CHANGELOG.md](${base}/CHANGELOG.md) · [CHANGELOG_en.md](${base}/CHANGELOG_en.md)`
  );

  return parts.join('\n\n').trim() + '\n';
}

function readGitTagAnnotation(tag) {
  if (!tag) return '';
  try {
    return execFileSync('git', ['tag', '--list', '--format=%(contents)', tag], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore']
    }).trim();
  } catch {
    return '';
  }
}

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i++) {
    const key = argv[i];
    if (key.startsWith('--') && i + 1 < argv.length) {
      args[key.slice(2)] = argv[++i];
    }
  }
  return args;
}

const isMain =
  Boolean(process.argv[1]) &&
  resolve(fileURLToPath(import.meta.url)).toLowerCase() === resolve(process.argv[1]).toLowerCase();
if (isMain) {
  const args = parseArgs(process.argv.slice(2));
  const tag = args.tag || process.env.GITHUB_REF_NAME || '';
  const repo = args.repo || process.env.GITHUB_REPOSITORY || 'NaiHeeeee/repkg-gui';
  const zhPath = args.zh || 'CHANGELOG.md';
  const enPath = args.en || 'CHANGELOG_en.md';
  const zhChangelog = existsSync(zhPath) ? readFileSync(zhPath, 'utf8') : '';
  const enChangelog = existsSync(enPath) ? readFileSync(enPath, 'utf8') : '';
  const tagAnnotation = readGitTagAnnotation(tag);

  const notes = composeReleaseNotes({ tag, repo, zhChangelog, enChangelog, tagAnnotation });
  if (args.out) {
    writeFileSync(args.out, notes, 'utf8');
  } else {
    process.stdout.write(notes);
  }
}

#!/usr/bin/env node
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

export function parsePlatformFromTag(tag) {
  const match = /^([a-z][a-z0-9]*)-v/i.exec(String(tag ?? '').trim());
  return match ? match[1].toLowerCase() : null;
}

export function normalizeVersionFromTag(tag) {
  return String(tag ?? '')
    .trim()
    .replace(/^[a-z][a-z0-9]*-(?=v)/i, '')
    .replace(/^v/i, '');
}

/**
 * Declarative release download registry.
 * Add future platforms (e.g. macOS / Linux / Windows ARM64) here once CI publishes their assets.
 */
export const RELEASE_DOWNLOAD_PLATFORMS = [
  {
    id: 'windows',
    label: 'Windows',
    assets: [
      {
        file: (version) => `repkg-gui_${version}_x64-installer.exe`,
        badge: 'https://img.shields.io/badge/Setup-x64-2d7d9a.svg?style=flat-square&logo=windows',
        alt: 'Windows x64 Setup'
      },
      {
        file: (version) => `repkg-gui_${version}_x64.zip`,
        badge: 'https://img.shields.io/badge/Portable-x64-67b7d1.svg?style=flat-square&logo=windows',
        alt: 'Windows x64 Portable'
      }
    ]
  },
  {
    id: 'android',
    label: 'Android',
    assets: [
      {
        file: (version) => `repkg-gui_${version}_android-arm64-v8a.apk`,
        badge: 'https://img.shields.io/badge/APK-ARM64--v8a-168039.svg?style=flat-square&logo=android',
        alt: 'Android ARM64-v8a APK'
      }
    ]
  }
];

export function buildDownloadSection({
  tag,
  repo = 'NaiHeeeee/repkg-gui',
  platforms = RELEASE_DOWNLOAD_PLATFORMS,
  platformIds = null
}) {
  const cleanTag = String(tag ?? '').trim();
  const version = normalizeVersionFromTag(cleanTag);
  if (!cleanTag || !version) return '';

  const requestedIds = Array.isArray(platformIds) && platformIds.length > 0
    ? new Set(platformIds.map((id) => String(id).trim().toLowerCase()).filter(Boolean))
    : null;
  const tagPlatform = parsePlatformFromTag(cleanTag);
  const activePlatforms = requestedIds
    ? platforms.filter((entry) => requestedIds.has(entry.id))
    : tagPlatform
      ? platforms.filter((entry) => entry.id === tagPlatform)
      : platforms;
  if (activePlatforms.length === 0) return '';

  const encodedTag = encodeURIComponent(cleanTag);
  const downloadBase = `https://github.com/${repo}/releases/download/${encodedTag}`;
  const releaseTagUrl = `https://github.com/${repo}/releases/tag/${encodedTag}`;

  const rows = activePlatforms
    .map((entry) => {
      const links = entry.assets
        .map((asset) => {
          const filename = asset.file(version);
          const href = `${downloadBase}/${encodeURIComponent(filename)}`;
          return `                <a href="${href}"><img src="${asset.badge}" alt="${asset.alt}"></a>`;
        })
        .join('<br>\n');
      return [
        '        <tr>',
        `            <td>${entry.label}</td>`,
        '            <td>',
        links,
        '            </td>',
        '        </tr>'
      ].join('\n');
    })
    .join('\n');

  return [
    '<div align="center">',
    '',
    `[![Release Downloads](https://img.shields.io/github/downloads/${repo}/${encodedTag}/total?style=flat-square&logo=github)](${releaseTagUrl})`,
    '',
    '</div>',
    '',
    '**按系统选择下载 / Download based on your OS:**',
    '',
    '<div align="left">',
    '<table>',
    '    <thead align="left">',
    '        <tr>',
    '            <th>OS</th>',
    '            <th>Download</th>',
    '        </tr>',
    '    </thead>',
    '    <tbody align="left">',
    rows,
    '    </tbody>',
    '</table>',
    '</div>'
  ].join('\n');
}

function extractHeadingSection(lines, label) {
  const escaped = label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const startPattern = new RegExp(`^##\\s+\\[${escaped}\\](?:\\s|$)`, 'i');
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

export function extractChangelogSection(markdown, version, options = {}) {
  if (!markdown || !version) return '';
  const lines = markdown.replace(/\r\n/g, '\n').split('\n');
  const cleanTag = String(options.tag ?? '').trim();
  const candidates = [];

  if (cleanTag && parsePlatformFromTag(cleanTag)) {
    candidates.push(cleanTag);
  }
  candidates.push(version);
  if (cleanTag && !parsePlatformFromTag(cleanTag) && cleanTag !== version) {
    candidates.push(cleanTag);
  }

  for (const candidate of candidates) {
    const section = extractHeadingSection(lines, candidate);
    if (section) return section;
  }
  return '';
}

export function isMeaningfulTagAnnotation(tagAnnotation, tag = '') {
  const cleanNotes = String(tagAnnotation ?? '').trim();
  if (!cleanNotes) return false;
  const cleanTag = String(tag ?? '').trim();
  const version = normalizeVersionFromTag(cleanTag);
  const boilerplate = new Set(
    [
      cleanTag,
      version,
      version ? `v${version}` : '',
      cleanTag ? `release ${cleanTag}` : '',
      cleanTag ? `release: ${cleanTag}` : '',
      version ? `release v${version}` : '',
      version ? `release: v${version}` : ''
    ]
      .filter(Boolean)
      .map((item) => item.toLowerCase())
  );
  return !boilerplate.has(cleanNotes.toLowerCase());
}

export function resolveReleaseNotesSources({
  tag,
  zhChangelog = '',
  enChangelog = '',
  tagAnnotation = ''
}) {
  const cleanTag = String(tag ?? '').trim();
  const version = normalizeVersionFromTag(cleanTag);
  const platform = parsePlatformFromTag(cleanTag);
  const zhSection = extractChangelogSection(zhChangelog, version, { tag: cleanTag });
  const enSection = extractChangelogSection(enChangelog, version, { tag: cleanTag });
  const cleanTagNotes = String(tagAnnotation ?? '').trim();
  const hasMeaningfulTagAnnotation = isMeaningfulTagAnnotation(cleanTagNotes, cleanTag);
  const missingChangelogs = [];
  if (!zhSection) missingChangelogs.push('CHANGELOG.md');
  if (!enSection) missingChangelogs.push('CHANGELOG_en.md');

  return {
    tag: cleanTag,
    version,
    platform,
    zhSection,
    enSection,
    tagAnnotation: cleanTagNotes,
    hasMeaningfulTagAnnotation,
    hasChangelog: Boolean(zhSection || enSection),
    hasNotes: Boolean(zhSection || enSection || hasMeaningfulTagAnnotation),
    missingChangelogs
  };
}

export function composeReleaseNotes({
  tag,
  repo = 'NaiHeeeee/repkg-gui',
  zhChangelog = '',
  enChangelog = '',
  tagAnnotation = '',
  platformIds = null
}) {
  const sources = resolveReleaseNotesSources({ tag, zhChangelog, enChangelog, tagAnnotation });

  const parts = [];
  const downloadSection = buildDownloadSection({ tag, repo, platformIds });
  if (downloadSection) {
    parts.push(downloadSection);
  }

  if (sources.zhSection) {
    parts.push(sources.zhSection);
    if (sources.enSection) {
      parts.push(`<details>\n<summary>English Changelog</summary>\n\n${sources.enSection}\n\n</details>`);
    }
  } else if (sources.enSection) {
    parts.push(sources.enSection);
  } else if (sources.tagAnnotation) {
    parts.push(sources.tagAnnotation);
  }

  const ref = String(tag ?? '').trim() || 'main';
  const base = `https://github.com/${repo}/blob/${encodeURIComponent(ref)}`;
  parts.push(
    `---\n\n<div dir="ltr">\n\n**完整更新日志 / Full Changelog**: [CHANGELOG.md](${base}/CHANGELOG.md) · [CHANGELOG_en.md](${base}/CHANGELOG_en.md)\n\n</div>`
  );

  return parts.join('\n\n').trim() + '\n';
}

export function readGitTagAnnotation(tag, cwd = process.cwd()) {
  if (!tag) return '';
  try {
    return execFileSync('git', ['tag', '--list', '--format=%(contents)', tag], {
      cwd,
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'ignore']
    }).trim();
  } catch {
    return '';
  }
}

function parseArgs(argv) {
  const args = {};
  const booleanFlags = new Set(['require-notes']);
  for (let i = 0; i < argv.length; i++) {
    const key = argv[i];
    if (!key.startsWith('--')) continue;
    const name = key.slice(2);
    if (booleanFlags.has(name)) {
      args[name] = true;
    } else if (i + 1 < argv.length) {
      args[name] = argv[++i];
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

  const sources = resolveReleaseNotesSources({ tag, zhChangelog, enChangelog, tagAnnotation });
  if (args['require-notes']) {
    const prefix = process.env.GITHUB_ACTIONS === 'true' ? '::warning::' : 'Warning: ';
    if (!sources.hasNotes) {
      const errPrefix = process.env.GITHUB_ACTIONS === 'true' ? '::error::' : 'Error: ';
      process.stderr.write(
        `${errPrefix}Missing release notes for ${tag || sources.version}: add a ## [${sources.platform ? tag : sources.version}] section to CHANGELOG.md / CHANGELOG_en.md or provide a meaningful git tag annotation.\n`
      );
      process.exit(1);
    }
    if (sources.hasChangelog && sources.missingChangelogs.length > 0) {
      process.stderr.write(
        `${prefix}Release notes for ${tag || sources.version} are missing in ${sources.missingChangelogs.join(', ')}.\n`
      );
    }
  }

  const platformIds = args.platforms
    ? args.platforms.split(',').map((item) => item.trim()).filter(Boolean)
    : null;

  const notes = composeReleaseNotes({ tag, repo, zhChangelog, enChangelog, tagAnnotation, platformIds });
  if (args.out) {
    writeFileSync(args.out, notes, 'utf8');
  } else {
    process.stdout.write(notes);
  }
}

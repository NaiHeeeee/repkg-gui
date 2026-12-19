import { computed, ref, shallowRef } from 'vue';
import { getVersion } from '@tauri-apps/api/app';
import { listen } from '@tauri-apps/api/event';
import { version as packageVersion } from '../../package.json';
import type { TranslationKey, TranslationParams } from '../i18n';
import { call, isDesktop, type LatestReleaseInfo, type UpdateDownloadProgress } from './desktop';
import { createUpdateFlow } from './update-flow';

const releasePage = 'https://github.com/naiheeeee/repkg-gui/releases';
const releasesApiUrl = 'https://api.github.com/repos/naiheeeee/repkg-gui/releases?per_page=20';

const knownPlatforms = new Set(['windows', 'android', 'macos', 'linux', 'ios', 'harmonyos']);
const ignoredAssetSuffixes = [
  '.sha256',
  '.sha512',
  '.md5',
  '.sig',
  '.asc',
  '.txt',
  '.json',
  '.yml',
  '.yaml',
  '.blockmap',
  '.pdb',
  '.symbols',
];

export interface UpdateTarget {
  platform: string;
  arches: string[];
}

export interface SemVer {
  major: number;
  minor: number;
  patch: number;
}

export interface ParsedReleaseTag {
  rawTag: string;
  platform: string | null;
  version: SemVer;
  prerelease: boolean;
}

export interface GithubReleaseAsset {
  name: string;
  browser_download_url?: string;
}

export interface GithubReleasePayload {
  tag_name: string;
  draft?: boolean;
  prerelease?: boolean;
  assets?: GithubReleaseAsset[];
  body?: string | null;
}

type BrowserReleaseInfo = Pick<LatestReleaseInfo, 'tag' | 'version' | 'releaseUrl' | 'platform' | 'assetName'>;

export const version = ref('v' + packageVersion);
export const checking = ref(false);
export const availableVersion = ref('');
export const updateDismissed = ref(false);
export const releaseUrl = ref('');
export const updateStatus = shallowRef<{ key: TranslationKey; params?: TranslationParams }>();
export const updateDialogOpen = ref(false);
const flow = createUpdateFlow({
  listen: callback => listen<UpdateDownloadProgress>('update-download-progress', event => callback(event.payload)),
  download: ({ tag, assetName, sha256 }, downloadId) =>
    call('download_update_package', { release: { tag, assetName, sha256, downloadId } }),
  cancel: downloadId => call('cancel_update_download', { downloadId }),
  isChecking: () => checking.value,
  async install(release, stagedPath) {
    if (await call('has_active_tasks')) throw new Error('update_active_tasks');
    await call('install_downloaded_update', {
      stagedPath, tag: release.tag, assetName: release.assetName,
      expectedSha256: release.sha256, distributionKind: release.distributionKind,
    });
  },
});
export const updateState = flow.state;
export const updateRelease = flow.release;
export const runUpdateAction = flow.primaryAction;
export const cancelUpdateDownload = flow.cancel;

export const canDownloadInstaller = computed(() => {
  const release = updateRelease.value;
  return !checking.value && updateState.value.kind === 'available' &&
    release?.distributionKind === 'installer' && release.inAppSupported &&
    !!release.assetName && !!release.downloadUrl && !!release.sha256;
});

export function downloadInstaller() {
  if (!canDownloadInstaller.value) return;
  openUpdateDialog();
  return flow.primaryAction();
}

export function openUpdateDialog() {
  if (updateRelease.value) updateDialogOpen.value = true;
}

const installedVersion = isDesktop()
  ? getVersion().then(value => {
      if (value) version.value = 'v' + value;
    }).catch(() => undefined)
  : Promise.resolve();

let cachedEtag = '';
let cachedReleases: GithubReleasePayload[] = [];

export function canonicalPlatform(raw: string): string | null {
  const lower = raw.trim().toLowerCase();
  if (!lower) return null;
  switch (lower) {
    case 'windows':
    case 'win':
    case 'win32':
    case 'win64':
      return 'windows';
    case 'android':
      return 'android';
    case 'macos':
    case 'darwin':
    case 'osx':
    case 'mac':
      return 'macos';
    case 'linux':
      return 'linux';
    case 'ios':
      return 'ios';
    case 'harmonyos':
    case 'ohos':
      return 'harmonyos';
    default:
      return /^[a-z][a-z0-9]*$/.test(lower) ? lower : null;
  }
}

export function canonicalArch(platform: string, raw: string): string | null {
  const lower = raw.trim().toLowerCase();
  if (platform === 'android') {
    switch (lower) {
      case 'arm64-v8a':
      case 'arm64':
      case 'aarch64':
        return 'arm64-v8a';
      case 'armeabi-v7a':
      case 'armv7':
      case 'armeabi':
      case 'arm32':
        return 'armeabi-v7a';
      case 'x86_64':
      case 'x64':
      case 'amd64':
        return 'x86_64';
      case 'x86':
      case 'i386':
      case 'i686':
        return 'x86';
      case 'universal':
      case 'all':
        return 'universal';
      default:
        return null;
    }
  }
  switch (lower) {
    case 'x86_64':
    case 'x64':
    case 'amd64':
    case 'win64':
      return 'x64';
    case 'aarch64':
    case 'arm64':
      return 'arm64';
    case 'x86':
    case 'i386':
    case 'i686':
    case 'win32':
      return 'x86';
    case 'universal':
    case 'fat':
      return 'universal';
    default:
      return null;
  }
}

export function parseSemver(raw: string): { version: SemVer; prerelease: boolean } | null {
  const match = /^v?(\d+)\.(\d+)\.(\d+)(?:-([^+]+))?(?:\+.*)?$/i.exec(raw.trim());
  if (!match) return null;
  return {
    version: {
      major: Number(match[1]),
      minor: Number(match[2]),
      patch: Number(match[3]),
    },
    prerelease: Boolean(match[4]),
  };
}

export function compareSemver(a: SemVer, b: SemVer): number {
  if (a.major !== b.major) return a.major - b.major;
  if (a.minor !== b.minor) return a.minor - b.minor;
  return a.patch - b.patch;
}

export function formatSemver(v: SemVer): string {
  return `v${v.major}.${v.minor}.${v.patch}`;
}

export function parseReleaseTag(rawTag: string): ParsedReleaseTag | null {
  const tag = rawTag.trim();
  if (!tag) return null;
  const direct = parseSemver(tag);
  if (direct) {
    return {
      rawTag: tag,
      platform: null,
      version: direct.version,
      prerelease: direct.prerelease,
    };
  }
  const dash = tag.indexOf('-');
  if (dash <= 0) return null;
  const platform = canonicalPlatform(tag.slice(0, dash));
  const rest = tag.slice(dash + 1);
  if (!platform || !/^v/i.test(rest)) return null;
  const parsed = parseSemver(rest);
  if (!parsed) return null;
  return {
    rawTag: tag,
    platform,
    version: parsed.version,
    prerelease: parsed.prerelease,
  };
}

export function isSafeReleaseTag(tag: string): boolean {
  return Boolean(tag) && tag !== '.' && tag !== '..' && /^[A-Za-z0-9._~-]+$/.test(tag);
}

export function buildReleaseTagUrl(tag: string): string | null {
  if (!isSafeReleaseTag(tag)) return null;
  return `${releasePage}/tag/${tag}`;
}

function containsToken(haystack: string, needle: string): boolean {
  return haystack.split(/[^a-z0-9]+/).includes(needle);
}

function detectExplicitPlatforms(lowerName: string): string[] {
  const checks: [string, string[]][] = [
    ['windows', ['windows', 'win', 'win32', 'win64']],
    ['android', ['android']],
    ['macos', ['macos', 'darwin', 'osx', 'mac']],
    ['linux', ['linux']],
    ['ios', ['ios']],
    ['harmonyos', ['harmonyos', 'ohos']],
  ];
  const found: string[] = [];
  for (const [platform, aliases] of checks) {
    if (aliases.some(alias => containsToken(lowerName, alias))) found.push(platform);
  }
  return found;
}

function detectExplicitArches(platform: string, lowerName: string): string[] {
  const found: string[] = [];
  const pushUnique = (arch: string) => {
    if (!found.includes(arch)) found.push(arch);
  };
  if (platform === 'android') {
    if (lowerName.includes('arm64-v8a') || lowerName.includes('arm64_v8a')) pushUnique('arm64-v8a');
    if (lowerName.includes('armeabi-v7a') || lowerName.includes('armeabi_v7a')) pushUnique('armeabi-v7a');
    if (lowerName.includes('x86_64') || lowerName.includes('x86-64')) pushUnique('x86_64');
  } else if (lowerName.includes('x86_64') || lowerName.includes('x86-64')) {
    pushUnique('x64');
  }
  for (const token of lowerName.split(/[^a-z0-9]+/)) {
    if (!token) continue;
    const arch = canonicalArch(platform, token);
    if (arch) pushUnique(arch);
  }
  return found;
}

function assetMatchesPlatform(lowerName: string, platform: string): boolean {
  if (ignoredAssetSuffixes.some(suffix => lowerName.endsWith(suffix))) return false;
  const explicit = detectExplicitPlatforms(lowerName);
  if (explicit.length > 0 && !explicit.includes(platform)) return false;

  switch (platform) {
    case 'windows':
      return lowerName.endsWith('.exe') || lowerName.endsWith('.msi') || lowerName.endsWith('.zip');
    case 'android':
      return lowerName.endsWith('.apk');
    case 'macos':
      return lowerName.endsWith('.dmg')
        || lowerName.endsWith('.pkg')
        || lowerName.endsWith('.app.tar.gz')
        || (lowerName.endsWith('.zip') && explicit.includes('macos'));
    case 'linux':
      return lowerName.endsWith('.appimage')
        || lowerName.endsWith('.deb')
        || lowerName.endsWith('.rpm')
        || ((lowerName.endsWith('.tar.gz') || lowerName.endsWith('.tar.xz'))
          && !lowerName.endsWith('.app.tar.gz')
          && explicit.includes('linux'));
    case 'ios':
      return lowerName.endsWith('.ipa');
    case 'harmonyos':
      return lowerName.endsWith('.hap');
    default:
      return !knownPlatforms.has(platform) && containsToken(lowerName, platform);
  }
}

function assetKindRank(lowerName: string, platform: string): number {
  if (platform === 'windows') return lowerName.endsWith('.exe') || lowerName.endsWith('.msi') ? 2 : 1;
  if (platform === 'macos') return lowerName.endsWith('.dmg') || lowerName.endsWith('.pkg') ? 2 : 1;
  if (platform === 'linux') return lowerName.endsWith('.appimage') ? 2 : 1;
  return 1;
}

export function matchBestAsset(
  assets: readonly GithubReleaseAsset[],
  target: UpdateTarget,
): GithubReleaseAsset | null {
  let best: { archRank: number; kindRank: number; asset: GithubReleaseAsset } | null = null;
  for (const asset of assets) {
    const lower = asset.name.trim().toLowerCase();
    if (!lower || !assetMatchesPlatform(lower, target.platform)) continue;
    const detected = detectExplicitArches(target.platform, lower);
    let archRank: number;
    if (detected.length === 0) {
      archRank = 10;
    } else {
      const idx = target.arches.findIndex(want => detected.includes(want));
      if (idx >= 0) {
        archRank = 100 - idx;
      } else if (detected.includes('universal')) {
        archRank = 20;
      } else {
        continue;
      }
    }
    const kindRank = assetKindRank(lower, target.platform);
    if (!best || archRank > best.archRank || (archRank === best.archRank && kindRank > best.kindRank)) {
      best = { archRank, kindRank, asset };
    }
  }
  return best?.asset ?? null;
}

export function selectLatestRelease(
  releases: readonly GithubReleasePayload[],
  currentVersion: string,
  target: UpdateTarget,
): BrowserReleaseInfo | null {
  const current = parseSemver(currentVersion);
  if (!current) throw new Error('Invalid installed version');

  let best: { version: SemVer; scoped: boolean; info: BrowserReleaseInfo } | null = null;
  for (const release of releases) {
    if (release.draft || release.prerelease) continue;
    const parsed = parseReleaseTag(release.tag_name);
    if (!parsed || parsed.prerelease) continue;
    if (parsed.platform && parsed.platform !== target.platform) continue;
    const asset = matchBestAsset(release.assets ?? [], target);
    if (!asset) continue;
    const url = buildReleaseTagUrl(parsed.rawTag);
    if (!url) continue;
    if (compareSemver(parsed.version, current.version) <= 0) continue;

    const scoped = parsed.platform !== null;
    const cmp = best ? compareSemver(parsed.version, best.version) : 1;
    if (!best || cmp > 0 || (cmp === 0 && scoped && !best.scoped)) {
      best = {
        version: parsed.version,
        scoped,
        info: {
          tag: parsed.rawTag,
          version: formatSemver(parsed.version),
          releaseUrl: url,
          platform: target.platform,
          assetName: asset.name,
        },
      };
    }
  }
  return best?.info ?? null;
}

export function isNewer(tag: string, installed: string): boolean {
  const latest = parseReleaseTag(tag);
  const current = parseSemver(installed);
  if (!latest || !current) throw new Error('Invalid release or installed version');
  if (latest.prerelease) return false;
  return compareSemver(latest.version, current.version) > 0;
}

function detectBrowserTarget(): UpdateTarget {
  const ua = typeof navigator !== 'undefined' ? navigator.userAgent.toLowerCase() : '';
  if (ua.includes('android')) return { platform: 'android', arches: ['arm64-v8a'] };
  if (ua.includes('mac os') || ua.includes('macintosh')) {
    return { platform: 'macos', arches: ua.includes('arm') ? ['arm64'] : ['x64', 'arm64'] };
  }
  if (ua.includes('linux')) {
    return { platform: 'linux', arches: ua.includes('aarch64') || ua.includes('arm64') ? ['arm64'] : ['x64'] };
  }
  return { platform: 'windows', arches: ua.includes('arm64') ? ['arm64'] : ['x64'] };
}

async function fetchBrowserLatestRelease(currentVersion: string): Promise<LatestReleaseInfo | null> {
  const headers: Record<string, string> = { Accept: 'application/vnd.github+json' };
  if (cachedEtag) headers['If-None-Match'] = cachedEtag;

  const response = await fetch(releasesApiUrl, {
    headers,
    credentials: 'omit',
    cache: 'no-store',
    signal: AbortSignal.timeout(10000),
  });

  if (response.status === 304) {
    return selectBrowserRelease(currentVersion);
  }
  if (response.ok) {
    const etag = response.headers.get('etag');
    const payload = await response.json();
    if (!Array.isArray(payload)) throw new Error('Invalid releases payload');
    cachedEtag = etag ?? '';
    cachedReleases = payload as GithubReleasePayload[];
    return selectBrowserRelease(currentVersion);
  }
  if ((response.status === 403 || response.status === 429) && cachedReleases.length > 0) {
    return selectBrowserRelease(currentVersion);
  }
  throw new Error('GitHub Releases returned ' + response.status);
}

function selectBrowserRelease(currentVersion: string): LatestReleaseInfo | null {
  const release = selectLatestRelease(cachedReleases, currentVersion, detectBrowserTarget());
  if (!release) return null;
  const body = cachedReleases.find(candidate => candidate.tag_name === release.tag)?.body;
  return {
    ...release, assetSize: null, downloadUrl: null, sha256: null, checksumFetchFailed: false,
    releaseNotes: cleanReleaseNotes(typeof body === 'string' ? body : ''),
    distributionKind: 'other', inAppSupported: false,
  };
}

export function cleanReleaseNotes(body: string): string {
  const lines = body
    .replace(/<div align="center"(?=[\s>])[^>]*>[\s\S]*?(?:<\/div>|$)/gi, '')
    .replace(/<table\b[^>]*>[\s\S]*?(?:<\/table>|$)/gi, '')
    .split(/\r\n|\r|\n/)
    .filter(line => !/full changelog|按系统选择下载|download based on your os/i.test(line)
      && !(/shields\.io/i.test(line) && /download/i.test(line)))
    .join('\n')
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<\/?(?:div|details|summary|p|span|a|img|hr|picture|source)\b[^>]*>/gi, '')
    .replaceAll('&lt;', '<')
    .replaceAll('&gt;', '>')
    .replaceAll('&quot;', '"')
    .replaceAll('&#39;', "'")
    .replaceAll('&apos;', "'")
    .replaceAll('&nbsp;', ' ')
    .replaceAll('&amp;', '&')
    .split('\n')
    .map(line => line.trimEnd());
  for (let last = lines.at(-1)?.trim(); last === '' || last === '---'; last = lines.at(-1)?.trim()) {
    lines.pop();
  }
  const cleaned = lines.join('\n').replace(/\n{3,}/g, '\n\n').trim();
  return Array.from(cleaned).slice(0, 8_000).join('');
}

export async function checkForUpdates(silent = false) {
  if (checking.value || ['downloading', 'installing'].includes(updateState.value.kind)) return;
  checking.value = true;
  if (!silent) {
    releaseUrl.value = '';
    updateStatus.value = { key: 'about.checking_updates' };
  }
  try {
    await installedVersion;
    const latest = isDesktop()
      ? await call('check_latest_release', { currentVersion: version.value })
      : await fetchBrowserLatestRelease(version.value);

    flow.setRelease(latest);
    if (latest) {
      availableVersion.value = latest.version;
      releaseUrl.value = latest.releaseUrl;
      updateStatus.value = { key: 'about.update_available', params: { latest: latest.version } };
      if (!silent) {
        updateDismissed.value = false;
        if (latest.distributionKind === 'installer') openUpdateDialog();
      }
    } else {
      availableVersion.value = '';
      updateDialogOpen.value = false;
      if (!silent) updateStatus.value = { key: 'about.no_update' };
    }
  } catch {
    if (!silent) {
      releaseUrl.value = releasePage + '/latest';
      updateStatus.value = { key: 'about.update_failed' };
    }
  } finally {
    checking.value = false;
  }
}

export function dismissUpdate() {
  updateDismissed.value = true;
}

export async function openRelease(event: MouseEvent) {
  if (!isDesktop()) return;
  event.preventDefault();
  const path = event.currentTarget instanceof HTMLAnchorElement ? event.currentTarget.href : releaseUrl.value;
  if (!path) return;
  try {
    await call('open_shell', { path });
  } catch {
    if (releaseUrl.value === path) updateStatus.value = { key: 'about.release_open_failed' };
  }
}

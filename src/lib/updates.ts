import { ref, shallowRef } from 'vue';
import { getVersion } from '@tauri-apps/api/app';
import { version as packageVersion } from '../../package.json';
import type { TranslationKey, TranslationParams } from '../i18n';
import { call, isDesktop } from './desktop';

const releasePage = 'https://github.com/naiheeeee/repkg-gui/releases';

export const version = ref('v' + packageVersion);
export const checking = ref(false);
export const availableVersion = ref('');
export const updateDismissed = ref(false);
export const releaseUrl = ref('');
export const updateStatus = shallowRef<{ key: TranslationKey; params?: TranslationParams }>();

const installedVersion = isDesktop()
  ? getVersion().then(value => {
      if (value) version.value = 'v' + value;
    }).catch(() => undefined)
  : Promise.resolve();

async function fetchReleaseTag() {
  if (isDesktop()) {
    const tag = await call('get_latest_release_tag').catch(() => '');
    if (tag) return tag;
  }
  const response = await fetch('https://api.github.com/repos/naiheeeee/repkg-gui/releases/latest', {
    headers: { Accept: 'application/vnd.github+json' },
    credentials: 'omit',
    cache: 'no-store',
    signal: AbortSignal.timeout(10000),
  });
  if (!response.ok) throw new Error('GitHub Releases returned ' + response.status);
  const payload: { tag_name?: unknown } = await response.json();
  if (typeof payload.tag_name !== 'string') throw new Error('Invalid release tag');
  return payload.tag_name;
}

export function isNewer(tag: string, installed: string) {
  const pattern = /^v?(\d+)\.(\d+)\.(\d+)$/i;
  const latest = pattern.exec(tag);
  const current = pattern.exec(installed);
  if (!latest || !current) throw new Error('Invalid release or installed version');
  for (let part = 1; part <= 3; part++) {
    const difference = Number(latest[part]) - Number(current[part]);
    if (difference) return difference > 0;
  }
  return false;
}

export async function checkForUpdates(silent = false) {
  if (checking.value) return;
  checking.value = true;
  if (!silent) {
    releaseUrl.value = '';
    updateStatus.value = { key: 'about.checking_updates' };
  }
  try {
    const [tag] = await Promise.all([fetchReleaseTag(), installedVersion]);
    if (isNewer(tag, version.value)) {
      const latest = 'v' + tag.replace(/^v/i, '');
      availableVersion.value = latest;
      releaseUrl.value = releasePage + '/tag/' + encodeURIComponent(tag);
      updateStatus.value = { key: 'about.update_available', params: { latest } };
      if (!silent) updateDismissed.value = false;
    } else {
      availableVersion.value = '';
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
  const path = releaseUrl.value;
  if (!path) return;
  try {
    await call('open_shell', { path });
  } catch {
    if (releaseUrl.value === path) updateStatus.value = { key: 'about.release_open_failed' };
  }
}

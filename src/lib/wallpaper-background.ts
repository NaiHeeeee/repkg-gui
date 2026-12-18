import { ref, shallowRef, watch } from 'vue';
import { t } from '../i18n';
import { call, convertFileSrc } from './desktop';
import type { BackgroundCandidate, BackgroundFile } from './desktop';
import { backgroundImported, initializeSettings, saveSetting, settings } from './settings';
import type { BackgroundSettings } from './settings';
import type { Wallpaper } from './workshop';

export const pickerOpen = ref(false);
export const fromSettings = ref(false);
export const wallpaper = shallowRef<Wallpaper>();
export const candidates = shallowRef<BackgroundCandidate[]>([]);
export const busy = ref(false);
export const saving = ref(false);
export const problem = ref('');
export const success = ref(false);
const token = ref('');
let version = 0;
let timer: ReturnType<typeof setTimeout>;

export function useCandidatePreviews() {
  const previews = shallowRef<string[]>([]);
  watch(candidates, (items, _, onCleanup) => {
    const blobs: string[] = [];
    previews.value = items.map((item, index) => {
      if (!item.thumbnail.length) return convertFileSrc('background-' + token.value + '-' + index, 'workshop-preview');
      const url = URL.createObjectURL(new Blob([new Uint8Array(item.thumbnail)], { type: 'image/jpeg' }));
      blobs.push(url);
      return url;
    });
    onCleanup(() => blobs.forEach(url => URL.revokeObjectURL(url)));
  }, { immediate: true });
  return previews;
}

export function wallpaperState(file: BackgroundFile, name: string, previous: BackgroundSettings | null): BackgroundSettings {
  const ext = file.fileName.split('.').pop()!.toLowerCase();
  const type = ['mp4', 'avi', 'mov', 'webm'].includes(ext) ? 'video' : 'image';
  const mime: Record<string, string> = { jpg: 'jpeg', avi: 'x-msvideo', mov: 'quicktime' };
  return {
    ...file, enabled: true, opacity: previous?.opacity || 0.3,
    type, fileType: type + '/' + (mime[ext] ?? ext), isLocalFile: true, url: null, wallpaperName: name
  };
}

export function back() {
  if (saving.value) return;
  version++;
  busy.value = false;
  problem.value = '';
  candidates.value = [];
  wallpaper.value = undefined;
}

export function closePicker() {
  if (saving.value) return;
  back();
  pickerOpen.value = false;
}

export async function openPicker(item?: Wallpaper) {
  if (saving.value) return;
  back();
  fromSettings.value = !item;
  pickerOpen.value = true;
  if (item) await inspect(item);
}

function failed(error: unknown) {
  problem.value = t(/budget|64 MiB/.test(String(error)) ? 'background.too_large' : 'background.failed');
}

export async function inspect(item: Wallpaper) {
  if (saving.value) return;
  back();
  const request = version;
  wallpaper.value = item;
  busy.value = true;
  token.value = crypto.randomUUID();
  try {
    const items = await call('inspect_background', { key: item.previewKey, token: token.value });
    if (version !== request) return;
    if (!items.length) problem.value = t('background.no_assets');
    else if (items.length === 1) await applyCandidate(0);
    else candidates.value = items;
  } catch (error) {
    if (version === request) failed(error);
  } finally {
    if (version === request) busy.value = false;
  }
}

export async function applyCandidate(index: number) {
  const item = wallpaper.value;
  if (!item || saving.value) return;
  const request = ++version;
  busy.value = true;
  problem.value = '';
  try {
    await initializeSettings();
    if (request !== version) return;
    const file = await call('cache_wallpaper_background', { key: item.previewKey, token: token.value, index });
    if (request !== version) return;
    saving.value = true;
    const state = wallpaperState(file, item.name, settings['custom-background']);
    const saved = saveSetting('custom-background', state);
    backgroundImported.value++;
    if (!await saved) {
      problem.value = t('background.failed');
      return;
    }
    saving.value = false;
    closePicker();
    clearTimeout(timer);
    success.value = true;
    timer = setTimeout(() => { success.value = false; }, 2700);
  } catch (error) {
    if (request === version) failed(error);
  } finally {
    if (request === version) saving.value = busy.value = false;
  }
}

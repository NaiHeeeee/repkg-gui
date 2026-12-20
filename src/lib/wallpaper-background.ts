import { ref, shallowRef, watch } from 'vue';
import { t } from '../i18n';
import { call, convertFileSrc, isDesktop } from './desktop';
import type { BackgroundCandidate, BackgroundFile } from './desktop';
import { backgroundImported, initializeSettings, saveSetting, settings } from './settings';
import type { BackgroundSettings } from './settings';
import type { Wallpaper } from './workshop';

export const pickerOpen = ref(false);
export const fromSettings = ref(false);
export const wallpaper = shallowRef<Pick<Wallpaper, 'name' | 'previewKey' | 'path'>>();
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
      if (item.kind === 'scene' || item.kind === 'web') return '';
      if (!item.thumbnail.length) return convertFileSrc('background-' + token.value + '-' + index, 'workshop-preview');
      const url = URL.createObjectURL(new Blob([new Uint8Array(item.thumbnail)], { type: 'image/jpeg' }));
      blobs.push(url);
      return url;
    });
    const composite = items.findIndex(item => item.name === 'scene.png' && item.thumbnail.length);
    const fallback = composite >= 0 ? composite : items.findIndex(item => item.thumbnail.length);
    if (fallback >= 0) {
      const scene = items.findIndex(item => item.kind === 'scene');
      if (scene >= 0) previews.value[scene] = previews.value[fallback];
    }
    onCleanup(() => blobs.forEach(url => URL.revokeObjectURL(url)));
  }, { immediate: true });
  return previews;
}

export function wallpaperState(file: BackgroundFile, name: string, previous: BackgroundSettings | null): BackgroundSettings {
  const ext = file.fileName.split('.').pop()!.toLowerCase();
  const type = ['mp4', 'avi', 'mov', 'webm'].includes(ext) ? 'video' : 'image';
  const mime: Record<string, string> = { jpg: 'jpeg', avi: 'x-msvideo', mov: 'quicktime' };
  return {
    ...file, enabled: true, ...(previous?.soundEnabled ? { soundEnabled: true } : {}), ...(previous?.volume !== undefined ? { volume: previous.volume } : {}), opacity: previous?.opacity || 0.3,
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

export function openPackage(path: string, name: string) {
  if (saving.value) return;
  fromSettings.value = false;
  pickerOpen.value = true;
  return inspect({ path, name });
}

export async function inspect(item: Pick<Wallpaper, 'name' | 'previewKey' | 'path'>) {
  if (saving.value) return;
  back();
  const request = version;
  wallpaper.value = item;
  busy.value = true;
  token.value = crypto.randomUUID();
  try {
    const items = await call('inspect_background', { key: item.previewKey, path: item.previewKey ? undefined : item.path, token: token.value });
    if (version !== request) return;
    if (!items.length) problem.value = t('background.no_assets');
    else {
      candidates.value = items;
      if (items.length === 1) await applyCandidate(0);
    }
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
    const choice = candidates.value[index];
    const file = choice?.source ?? await call('cache_wallpaper_background', { key: item.previewKey ?? '', token: token.value, index });
    if (request !== version) return;
    saving.value = true;
    const previous = settings['custom-background'];
    const state = wallpaperState(file, item.name, previous);
    if (choice?.kind === 'web') {
      state.type = 'web';
      state.fileType = 'text/html';
    }
    if (choice?.kind === 'scene') {
      state.type = 'scene';
      state.fileType = 'application/x-repkg-scene';
      state.sceneVersion = choice.version;
      state.sceneFps = previous?.sceneFps ?? 30;
      state.sceneQuality = previous?.sceneQuality ?? 'balanced';
      state.scenePauseOnBlur = previous?.scenePauseOnBlur ?? true;
    }
    const saved = saveSetting('custom-background', state);
    backgroundImported.value++;
    if (!await saved) {
      problem.value = t('background.failed');
      return;
    }
    saving.value = false;
    closePicker();
    showSuccess();
  } catch (error) {
    if (request === version) failed(error);
  } finally {
    if (request === version) saving.value = busy.value = false;
  }
}

function showSuccess() {
  clearTimeout(timer);
  success.value = true;
  timer = setTimeout(() => { success.value = false; }, 2700);
}

export async function applyResourceBackground(path: string, version: string, index: number, name: string) {
  if (!isDesktop() || saving.value || busy.value) return false;
  saving.value = true;
  problem.value = '';
  try {
    await initializeSettings();
    const file = await call('cache_resource_background', { path, version, index });
    const state = wallpaperState(file, name, settings['custom-background']);
    const saved = saveSetting('custom-background', state);
    backgroundImported.value++;
    if (!await saved) {
      problem.value = t('background.failed');
      return false;
    }
    showSuccess();
    return true;
  } catch (error) {
    failed(error);
    return false;
  } finally {
    saving.value = false;
  }
}

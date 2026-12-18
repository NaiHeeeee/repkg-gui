<template>
  <div class="flex min-h-[3.5rem] flex-col justify-center px-4 py-3.5 settings-glass rounded-lg" :inert="!hydrated">
    <div class="flex items-center justify-between gap-4">
      <span class="text-sm font-medium leading-5">{{ t('background.title') }}</span>
      <label class="toggle-switch">
        <input id="custom-bg-toggle" type="checkbox" v-model="enabled" :disabled="!hydrated" :aria-label="t('background.title')" @change="persistPreference({ enabled })">
        <span class="toggle-slider"></span>
      </label>
    </div>
    <div v-show="enabled" id="custom-bg-controls" class="mt-3 space-y-3 border-t border-[var(--border-subtle)] pt-3">
      <div>
        <label for="bg-url-input" class="mb-2 block text-sm font-medium leading-5">{{ t('background.network_url') }}</label>
        <div class="flex flex-wrap items-center gap-2">
          <input id="bg-url-input" v-model="urlInput" type="text"
            class="min-w-0 flex-[1_1_9rem] rounded-md glass-effect border border-[var(--border-color)]"
            :placeholder="t('background.enter_url')" @input="schedulePreview" @focus="previewInput"
            @blur="endPreview" @keydown.enter.prevent="applyUrl">
          <button id="apply-bg-url" type="button" class="glass-effect text-[var(--accent-fg)] hover:bg-[var(--bg-tertiary)] rounded-md"
            @click="applyUrl">{{ t('background.apply') }}</button>
          <button id="clear-bg-btn" type="button" class="glass-effect text-[var(--danger-text)] hover:bg-[var(--bg-tertiary)] rounded-md"
            @click="clear">{{ t('background.clear') }}</button>
        </div>
      </div>

      <div>
        <label class="mb-2 block text-sm font-medium leading-5">{{ t('background.local_file') }}</label>
        <div class="flex flex-wrap items-center gap-2">
          <input id="bg-file-input" ref="fileInput" type="file" class="hidden" :accept="acceptedExtensions" @change="selectBrowserFile">
          <button id="select-bg-file" type="button"
            class="glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
            @click="chooseLocalFile">{{ t('background.browse') }}</button>
          <div id="selected-file-info" class="min-w-0 flex-1 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-[var(--text-secondary)] leading-relaxed">
            <template v-if="pending">
              <span class="truncate" :title="pending.name">{{ pending.name }}</span>
              <span v-if="pending.size !== null" class="shrink-0">({{ (pending.size / (1024 * 1024)).toFixed(1) }} MB)</span>
              <span v-if="(pending.size ?? 0) > 200 * 1024 * 1024" class="text-[var(--warning-text)]" :title="t('background.large_file_warning')">⚠</span>
              <button id="apply-local-bg" type="button" class="background-apply-button shrink-0 glass-effect text-[var(--accent-fg)] hover:bg-[var(--bg-tertiary)] rounded-md"
                :disabled="applying" :aria-busy="applying" @click="applyLocal">
                <span class="background-apply-idle">{{ t('background.apply') }}</span>
                <span class="background-apply-progress">
                  <span class="background-apply-spinner" aria-hidden="true"></span>
                  {{ t('background.applying') }}
                </span>
              </button>
            </template>
            <span v-else-if="restored" class="flex flex-col">
              <span class="wrap-anywhere">{{ t('background.previous_file', { name: restored.name }) }}</span>
              <span v-if="restored.key" class="text-xs">{{ t(restored.key) }}</span>
            </span>
            <span v-else>{{ t('background.no_file_selected') }}</span>
          </div>
        </div>
        <p class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('background.supported_formats') }}</p>
      </div>

      <div v-if="isDesktop()">
        <label for="select-bg-wallpaper" class="mb-2 block text-sm font-medium leading-5">{{ t('extract.local_wallpapers') }}</label>
        <div class="flex flex-wrap items-center gap-2">
          <button id="select-bg-wallpaper" type="button"
            class="glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
            @click="openPicker()">{{ t('background.pick') }}</button>
          <span v-if="appliedLocal?.wallpaperName" class="min-w-0 flex-1 break-all text-xs text-[var(--text-secondary)] leading-relaxed">
            {{ t('background.source', { name: appliedLocal.wallpaperName }) }}
          </span>
        </div>
      </div>

      <Transition name="background-preview">
        <div v-if="preview" id="bg-preview-container">
          <label class="mb-2 block text-sm font-medium leading-5">{{ t('background.preview') }}</label>
          <div class="relative aspect-video glass-effect rounded-md overflow-hidden">
            <img v-if="preview.type === 'image'" id="bg-image-preview" :src="preview.url" alt="" class="w-full h-full object-cover">
            <video v-else id="bg-video-preview" :src="preview.url" class="w-full h-full object-cover" muted loop autoplay playsinline />
          </div>
        </div>
      </Transition>

      <div>
        <label for="bg-opacity" class="mb-2 block text-sm font-medium leading-5">{{ t('background.opacity') }}</label>
        <input id="bg-opacity" v-model.number="opacity" type="range" min="0" max="1" step="0.01" class="w-full" :disabled="!hydrated" @input="persistPreference({ opacity })">
        <span id="opacity-value" class="mt-0.5 block text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('background.opacity_value', { value: Math.round(opacity * 100) }) }}</span>
      </div>
    </div>
  </div>
  <Teleport to="body">
    <div v-if="enabled && current" id="custom-background" aria-hidden="true"
      class="fixed inset-0 -z-10 pointer-events-none overflow-hidden" :style="{ opacity: mediaState === 'visible' ? opacity : 0 }">
      <img v-if="current.type === 'image'" :key="current.url" :src="current.url" @load="mediaState = 'visible'" @error="mediaState = 'inactive'" class="w-full h-full object-cover" alt="" draggable="false">
      <video v-else :key="current.url" ref="backgroundVideo" :src="current.url" @loadeddata="mediaState = 'visible'" @error="mediaState = 'inactive'"
        class="w-full h-full object-cover" muted loop autoplay playsinline />
    </div>
  </Teleport>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref, shallowRef, watch } from 'vue';
import type { WallpaperState } from '../lib/window-backdrop';
import { openPicker } from '../lib/wallpaper-background';
import { t } from '../i18n';
import type { TranslationKey } from '../i18n';
import { keepBackgroundVideoPlaying } from '../lib/background-playback';
import { call, convertFileSrc, isDesktop } from '../lib/desktop';
import { notify } from '../lib/notifications';
import { backgroundImported, initializeSettings, parseBackgroundUrl, saveBackgroundPreference, saveSetting, settings, settingsRecovered } from '../lib/settings';
import type { BackgroundSettings, MediaType } from '../lib/settings';

interface Media { url: string; type: MediaType }
interface LocalMedia extends Media {
  name: string;
  size: number | null;
  mimeType: string;
  path?: string;
  browserFile?: boolean;
  wallpaperName?: string | null;
}

const mimeTypes: Record<string, string> = {
  jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', gif: 'image/gif', webp: 'image/webp',
  mp4: 'video/mp4', webm: 'video/webm', mov: 'video/quicktime', avi: 'video/x-msvideo'
};
const extensions = Object.keys(mimeTypes);
const acceptedExtensions = extensions.map(ext => '.' + ext).join(',');
function mimeFor(name: string) {
  const extension = /\.([a-z0-9]+)$/i.exec(name)?.[1].toLowerCase();
  return extension && Object.hasOwn(mimeTypes, extension) ? mimeTypes[extension] : undefined;
}
const enabled = ref(false);
const hydrated = ref(false);
const opacity = ref(0.3);
const urlInput = ref('');
const current = shallowRef<Media>();
const emit = defineEmits<{ state: [value: WallpaperState] }>();
const mediaState = ref<WallpaperState>('loading');
const resolving = ref(false);
watch([enabled, () => current.value?.url], () => { mediaState.value = 'loading'; });
watch((): WallpaperState => {
  if (!hydrated.value) return 'loading';
  if (!enabled.value || opacity.value === 0) return 'inactive';
  if (resolving.value) return 'loading';
  return current.value ? mediaState.value : 'inactive';
}, state => emit('state', state));

const preview = shallowRef<Media>();
const pending = shallowRef<LocalMedia>();
const appliedLocal = shallowRef<LocalMedia>();
const restored = shallowRef<{ name: string; key?: TranslationKey }>();
const applying = ref(false);
const fileInput = ref<HTMLInputElement>();
const backgroundVideo = ref<HTMLVideoElement>();
let selectionVersion = 0;
let previewTimer: number | undefined;
let unresolvedLocal: BackgroundSettings | undefined;

function buildState(): BackgroundSettings {
  const local = appliedLocal.value;
  if (unresolvedLocal) {
    return { ...unresolvedLocal, enabled: enabled.value, opacity: opacity.value };
  }
  return {
    enabled: enabled.value, opacity: opacity.value, type: local?.browserFile ? null : current.value?.type ?? null,
    url: local ? null : current.value?.url ?? null,
    wallpaperName: local?.wallpaperName,
    isLocalFile: !!local?.path, filePath: local?.path ?? null,
    fileName: local?.name ?? null, fileSize: local?.size ?? null, fileType: local?.mimeType ?? null
  };
}

function persist(kind?: 'automatic') {
  if (!hydrated.value) return;
  return saveSetting('custom-background', buildState(), kind);
}

function persistPreference(patch: Partial<Pick<BackgroundSettings, 'enabled' | 'opacity'>>) {
  if (!hydrated.value) return;
  return saveBackgroundPreference(patch);
}

function discardSelection() {
  selectionVersion++;
  applying.value = false;
  window.clearTimeout(previewTimer);
  if (pending.value?.browserFile && pending.value.url !== current.value?.url) URL.revokeObjectURL(pending.value.url);
  pending.value = undefined;
  preview.value = undefined;
}

function changeMedia(media?: Media, local?: LocalMedia) {
  if (appliedLocal.value?.browserFile && current.value?.url !== media?.url) {
    URL.revokeObjectURL(appliedLocal.value.url);
  }
  resolving.value = false;
  current.value = media;
  appliedLocal.value = local;
  unresolvedLocal = undefined;
  restored.value = undefined;
}

function inputMedia(): Media | undefined {
  const url = parseBackgroundUrl(urlInput.value.trim());
  if (!url) return;
  const mime = mimeFor(url.pathname.split('/').pop() ?? '');
  if (!mime) return;
  return { url: url.href, type: mime.startsWith('video/') ? 'video' : 'image' };
}

function previewInput() {
  if (!pending.value) preview.value = inputMedia();
}

function schedulePreview() {
  if (!hydrated.value) return;
  discardSelection();
  restored.value = undefined;
  if (fileInput.value) fileInput.value.value = '';
  previewTimer = window.setTimeout(previewInput, 500);
}

function endPreview() {
  window.clearTimeout(previewTimer);
  if (!pending.value) preview.value = undefined;
}

function preload(media: Media) {
  return new Promise<void>((resolve, reject) => {
    if (media.type === 'image') {
      const image = new Image();
      image.onload = () => resolve();
      image.onerror = reject;
      image.src = media.url;
    } else {
      const video = document.createElement('video');
      function finish(error?: Event | string) {
        video.onloadeddata = video.onerror = null;
        video.removeAttribute('src');
        video.load();
        if (error) reject(error);
        else resolve();
      }
      video.onloadeddata = () => finish();
      video.onerror = error => finish(error);
      video.preload = 'auto';
      video.src = media.url;
    }
  });
}

async function applyUrl() {
  if (!hydrated.value || !urlInput.value.trim()) return;
  const media = inputMedia();
  if (!media) return notify(t('background.invalid_url'));
  discardSelection();
  const version = selectionVersion;
  try {
    await preload(media);
    if (version !== selectionVersion) return;
    changeMedia(media);
    await persist();
  } catch {
    if (version === selectionVersion) await notify(t('background.load_failed'));
  }
}

async function chooseLocalFile() {
  if (!hydrated.value) return;
  const request = ++selectionVersion;
  if (!isDesktop()) {
    fileInput.value?.click();
    return;
  }
  try {
    const file = await call('select_background_file');
    if (!file || request !== selectionVersion) return;
    const mimeType = mimeFor(file.fileName);
    if (!mimeType) return notify(t('background.invalid_file_type'));
    discardSelection();
    const type = mimeType.startsWith('video/') ? 'video' : 'image';
    pending.value = {
      url: convertFileSrc(file.filePath), type, mimeType,
      path: file.filePath, size: file.fileSize, name: file.fileName
    };
    preview.value = pending.value;
  } catch (error) {
    if (request === selectionVersion) {
      void notify(t('messages.select_file_error', { error: String(error) }));
    }
  }
}

function selectBrowserFile() {
  if (!hydrated.value) return;
  const file = fileInput.value?.files?.[0];
  if (!file) return;
  fileInput.value!.value = '';
  const mimeType = mimeFor(file.name);
  if (!mimeType) {
    void notify(t('background.invalid_file_type'));
    return;
  }
  discardSelection();
  pending.value = {
    url: URL.createObjectURL(file), type: mimeType.startsWith('video/') ? 'video' : 'image',
    mimeType, name: file.name, size: file.size, browserFile: true
  };
  preview.value = pending.value;
}

async function applyLocal() {
  const item = pending.value;
  if (!item || applying.value) return;
  applying.value = true;
  try {
    changeMedia(item, item);
    preview.value = undefined;
    urlInput.value = '';
    enabled.value = true;
    await persist();
  } catch (error) {
    if (pending.value === item) void notify(String(error));
  } finally {
    if (pending.value === item || pending.value === appliedLocal.value) applying.value = false;
  }
}

async function clear() {
  if (!hydrated.value) return;
  discardSelection();
  changeMedia();
  urlInput.value = '';
  if (fileInput.value) fileInput.value.value = '';
  await persist();
}

watch(backgroundVideo, (video, _, onCleanup) => {
  if (video) onCleanup(keepBackgroundVideoPlaying(video, () => opacity.value));
}, { flush: 'post' });

async function hydrateBackground(imported = false) {
  if (imported) discardSelection();
  const version = selectionVersion;
  const saved = settings['custom-background'];
  enabled.value = saved?.enabled ?? false;
  opacity.value = saved?.opacity ?? 0.3;
  if (!imported && hydrated.value && version !== 0) return;
  changeMedia();
  urlInput.value = '';
  if (fileInput.value) fileInput.value.value = '';
  unresolvedLocal = saved?.isLocalFile ? saved : undefined;
  hydrated.value = true;
  if (!saved) return;
  if (saved.url && saved.type && !saved.isLocalFile) {
    urlInput.value = saved.url;
    current.value = { url: saved.url, type: saved.type };
  }
  if (!saved.isLocalFile) return;
  if (!saved.fileName) return;
  const { fileName: name, fileSize: size, fileType, type } = saved;
  resolving.value = true;
  const path = isDesktop() && type && saved.filePath ? await call('resolve_background_file', {
    filePath: saved.filePath, fileName: name, fileSize: size ?? null
  }).catch(() => null) : null;
  if (unresolvedLocal !== saved) return;
  resolving.value = false;
  if (version !== selectionVersion) return;
  if (path && type) {
    const media = { url: convertFileSrc(path), type, name, size, path, wallpaperName: saved.wallpaperName, mimeType: fileType ?? mimeFor(name) ?? '' };
    changeMedia(media, media);
    if (path !== saved.filePath) void persist('automatic');
  }
  restored.value = { name, key: path ? undefined : 'background.file_missing' };
}

watch(settingsRecovered, () => { void hydrateBackground(); });
watch(backgroundImported, () => { void hydrateBackground(true); }, { flush: 'sync' });
onMounted(async () => {
  const version = selectionVersion;
  await initializeSettings();
  if (version === selectionVersion) await hydrateBackground();
});

onUnmounted(() => {
  discardSelection();
  changeMedia();
});
</script>

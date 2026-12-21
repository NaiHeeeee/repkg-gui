<template>
  <div class="background-settings flex min-h-[3.5rem] flex-col justify-center px-4 py-3.5 settings-glass rounded-lg" :inert="!hydrated">
    <div class="flex items-center justify-between gap-4">
      <span class="text-sm font-medium leading-5">{{ t('background.title') }}</span>
      <label class="toggle-switch">
        <input id="custom-bg-toggle" type="checkbox" v-model="enabled" :disabled="!hydrated" :aria-label="t('background.title')" @change="persistPreference({ enabled })">
        <span class="toggle-slider"></span>
      </label>
    </div>
    <div v-show="enabled" id="custom-bg-controls" class="mt-3 space-y-3 border-t border-[var(--border-subtle)] pt-3">
      <div class="background-source-layout" :class="{ 'has-preview': activePreview }">
        <div class="background-sources min-w-0 space-y-3">
          <div>
            <div class="mb-2 flex flex-wrap items-center justify-between gap-2">
              <label for="bg-url-input" class="text-sm font-medium leading-5">{{ t('background.network_url') }}</label>
              <div class="flex flex-wrap items-center gap-2">
                <button id="apply-bg-url" type="button" class="glass-effect text-[var(--accent-fg)] hover:bg-[var(--bg-tertiary)] rounded-md"
                  @click="applyUrl">{{ t('background.apply') }}</button>
                <button id="clear-bg-btn" type="button" class="glass-effect text-[var(--danger-text)] hover:bg-[var(--bg-tertiary)] rounded-md"
                  @click="clear">{{ t('background.clear') }}</button>
              </div>
            </div>
            <input id="bg-url-input" v-model="urlInput" type="url" spellcheck="false" autocomplete="url"
              class="block w-full min-w-0 rounded-md glass-effect border border-[var(--border-color)]"
              :placeholder="t('background.enter_url')" :title="urlInput || undefined" @input="schedulePreview" @focus="previewInput"
              @blur="endPreview" @keydown.enter.prevent="applyUrl">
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
              <span v-if="wallpaperSource" class="min-w-0 flex-1 break-all text-xs text-[var(--text-secondary)] leading-relaxed">
                {{ t('background.source', { name: wallpaperSource }) }}
              </span>
            </div>
          </div>
        </div>
      <Transition name="background-preview">
        <div v-if="activePreview" id="bg-preview-container" class="background-preview-panel min-w-0">
          <div class="mb-2 flex items-center justify-between gap-2 flex-wrap">
            <label class="text-sm font-medium leading-5">{{ t('background.preview') }}</label>
            <span class="flex items-center gap-1.5 text-xs text-[var(--text-secondary)]">
              <span class="glass-effect rounded px-1.5 py-0.5">{{ previewBadge }}</span>
              <span v-if="activePreview.pending" class="glass-effect rounded px-1.5 py-0.5 text-[var(--accent-fg)]">
                {{ t('background.preview_pending') }}
              </span>
            </span>
          </div>
          <div class="relative aspect-video w-full overflow-hidden rounded-lg border border-[var(--border-subtle)] bg-[var(--bg-tertiary)]"
            @mouseenter="previewHover = true" @mouseleave="previewHover = false">
            <template v-if="activePreview.type === 'image'">
              <img v-if="previewImageState !== 'failed'" id="bg-image-preview" :key="activePreview.url" :src="activePreview.url" alt=""
                class="h-full w-full object-cover transition-opacity duration-200"
                :class="previewImageState === 'ready' ? 'opacity-100' : 'opacity-0'"
                @load="previewImageState = 'ready'" @error="previewImageState = 'failed'">
              <span v-if="previewImageState === 'loading'" class="bg-preview-shimmer pointer-events-none absolute inset-0" aria-hidden="true" />
              <span v-else-if="previewImageState === 'failed'"
                class="absolute inset-0 grid place-items-center px-3 text-center text-xs text-[var(--text-secondary)]">
                {{ t('resources.unavailable') }}
              </span>
            </template>
            <template v-else-if="activePreview.type === 'web'">
              <VideoPoster v-if="webCover?.video" :src="webCover.url" class="h-full w-full" />
              <img v-else-if="webCover" :src="webCover.url" class="h-full w-full object-cover" alt="" />
              <div v-else class="h-full grid place-items-center text-sm text-[var(--text-secondary)]">{{ t('background.web_preview') }}</div>
            </template>
            <template v-else-if="activePreview.type === 'video'">
              <VideoPoster id="bg-video-preview" :src="activePreview.url" :playing-video="activePreview.pending ? undefined : backgroundVideo"
                :animate="previewHover" class="h-full w-full" />
              <video v-if="previewHover && activePreview.pending" :src="activePreview.url"
                class="absolute inset-0 h-full w-full object-cover" muted loop autoplay playsinline />
            </template>
            <template v-else>
              <img v-if="activePreview.url && previewImageState !== 'failed'" id="bg-image-preview" :key="activePreview.url" :src="activePreview.url" alt=""
                class="h-full w-full object-cover transition-opacity duration-200"
                :class="previewImageState === 'ready' ? 'opacity-100' : 'opacity-0'"
                @load="previewImageState = 'ready'" @error="previewImageState = 'failed'">
              <span v-if="scenePreviewLoading || (activePreview.url && previewImageState === 'loading')"
                class="bg-preview-shimmer pointer-events-none absolute inset-0" aria-hidden="true" />
              <span v-else-if="!activePreview.url || previewImageState === 'failed'"
                class="absolute inset-0 flex items-center justify-center bg-[var(--accent-wash)] text-[var(--accent-color)]" aria-hidden="true">
                <svg width="36" height="36" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5">
                  <rect x="2" y="4" width="20" height="16" rx="3" />
                  <path d="m10 9 5 3-5 3z" />
                </svg>
              </span>
            </template>
            <div v-if="activePreview.label"
              class="pointer-events-none absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/65 via-black/25 to-transparent px-3 pb-2 pt-6">
              <p class="truncate text-xs font-medium text-white drop-shadow-sm">{{ activePreview.label }}</p>
            </div>
          </div>
        </div>
      </Transition>
      </div>

      <div v-if="current && current.type !== 'image'" class="background-audio border-t border-[var(--border-subtle)] pt-3">
        <div class="flex items-center justify-between gap-3">
          <label for="bg-sound-enabled" class="text-sm font-medium cursor-pointer">{{ t('background.sound') }}</label>
          <label class="toggle-switch"><input id="bg-sound-enabled" type="checkbox" v-model="soundEnabled" @change="persistPreference({ soundEnabled })"><span class="toggle-slider"></span></label>
        </div>
        <div class="flex flex-wrap items-center gap-x-3 gap-y-2">
          <label for="bg-volume" class="text-sm text-[var(--text-secondary)]">{{ t('background.volume') }}</label>
          <input id="bg-volume" v-model.number="volume" type="range" min="0" max="1" step="0.01" class="min-w-0 flex-[1_1_8rem]"
            :aria-valuetext="Math.round(volume * 100) + '%'" @change="persistPreference({ volume })">
          <output for="bg-volume" class="min-w-10 text-right text-sm tabular-nums text-[var(--text-secondary)]">{{ Math.round(volume * 100) }}%</output>
        </div>
      </div>
      <div v-if="current?.type === 'scene'" class="space-y-2.5 border-t border-[var(--border-subtle)] pt-3">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <span id="scene-quality-label" class="text-sm font-medium leading-5">{{ t('background.scene_quality') }}</span>
          <div class="glass-effect grid grid-cols-3 gap-1 rounded-lg p-1" role="group" aria-labelledby="scene-quality-label">
            <button v-for="tier in sceneQualityPresets" :key="tier" type="button" class="theme-btn rounded-md px-2.5 text-xs"
              :aria-pressed="sceneQuality === tier" @click="sceneQuality = tier; saveScene()">{{ t(`background.scene_quality_${tier}` as TranslationKey) }}</button>
          </div>
        </div>
        <div class="flex flex-wrap items-center justify-between gap-2">
          <span id="scene-fps-label" class="text-sm font-medium leading-5">{{ t('background.scene_fps') }}</span>
          <div class="glass-effect grid grid-cols-2 gap-1 rounded-lg p-1" role="group" aria-labelledby="scene-fps-label">
            <button v-for="n in ([30, 60] as const)" :key="n" type="button" class="theme-btn rounded-md px-3"
              :aria-pressed="fps === n" @click="fps = n; saveScene()">{{ n }} FPS</button>
          </div>
        </div>
        <div class="flex items-center justify-between gap-4">
          <span class="text-sm font-medium leading-5">{{ t('background.scene_pause_on_blur') }}</span>
          <label class="toggle-switch">
            <input id="scene-pause-on-blur" type="checkbox" v-model="pauseOnBlur" :disabled="!hydrated"
              :aria-label="t('background.scene_pause_on_blur')" @change="saveScene">
            <span class="toggle-slider"></span>
          </label>
        </div>
        <div v-if="sceneTelemetry" id="scene-telemetry"
          class="glass-effect rounded-md px-3 py-2 text-xs space-y-1">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span class="font-medium">{{ t('background.scene_monitor') }}</span>
            <span class="tabular-nums text-[var(--text-secondary)]">
              {{ sceneTelemetry.running ? `${sceneTelemetry.fps} / ${sceneTelemetry.targetFps} FPS` : t('background.scene_paused') }}
            </span>
          </div>
          <div class="flex flex-wrap items-center gap-x-3 gap-y-1 text-[var(--text-secondary)] tabular-nums">
            <span v-if="sceneTelemetry.width && sceneTelemetry.height">{{ sceneTelemetry.width }}×{{ sceneTelemetry.height }}</span>
            <span>{{ t('background.scene_layers', { count: sceneTelemetry.layerCount }) }}</span>
            <span v-if="sceneTelemetry.heapMb !== null">{{ t('background.scene_memory', { mb: sceneTelemetry.heapMb }) }}</span>
            <span v-if="sceneTelemetry.degraded" class="text-[var(--warning-text)]">{{ t('background.scene_degraded') }}</span>
            <span v-if="sceneTelemetry.warnings > 0" class="text-[var(--warning-text)]" :title="sceneTelemetry.lastWarning">
              {{ t('background.scene_warnings', { count: sceneTelemetry.warnings }) }}
            </span>
          </div>
        </div>
        <div v-if="mediaState === 'inactive'" role="alert"
          class="flex flex-wrap items-center justify-between gap-2 rounded-md border border-[var(--border-subtle)] bg-[var(--bg-tertiary)]/50 px-3 py-2 text-xs">
          <div class="min-w-0 flex-1">
            <p class="font-medium text-[var(--danger-text)]">{{ t('background.scene_failed') }}</p>
            <p v-if="sceneErrorKey" class="mt-0.5 text-[var(--text-secondary)] leading-relaxed">{{ t(sceneErrorKey) }}</p>
          </div>
          <button type="button" class="glass-effect shrink-0 rounded-md text-[var(--accent-fg)]"
            @click="openPackage(current.url, wallpaperSource ?? restored?.name ?? '')">{{ t('background.pick_fallback') }}</button>
        </div>
      </div>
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
      <SceneBackgroundCanvas v-if="current.type === 'scene'" :key="JSON.stringify([current.url, sceneVersion, mountNonce])" :path="current.url"
        :version="sceneVersion" :fps="fps" :quality="sceneQuality" :paused="opacity === 0" :pause-on-blur="pauseOnBlur" :sound-enabled="soundEnabled" :volume="volume"
        @ready="sceneErrorKey = null; mediaState = 'visible'" @error="sceneError" />
      <WebBackgroundFrame v-else-if="current.type === 'web'" :key="JSON.stringify([current.url, mountNonce])" :path="current.url" :sound-enabled="soundEnabled" :volume="volume" @ready="mediaState = 'visible'" @error="sceneError" />
      <img v-else-if="current.type === 'image'" :key="current.url" :src="current.url" decoding="async" @load="mediaState = 'visible'" @error="mediaState = 'inactive'" class="w-full h-full object-cover" alt="" draggable="false">
      <video v-else :key="current.url" ref="backgroundVideo" :src="current.url" @loadeddata="mediaState = 'visible'" @error="mediaState = 'inactive'"
        class="w-full h-full object-cover" :muted="!soundEnabled" :volume="volume" loop autoplay playsinline />
    </div>
  </Teleport>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue';
import type { WallpaperState } from '../lib/window-backdrop';
import VideoPoster from './VideoPoster.vue';
import WebBackgroundFrame from './WebBackgroundFrame.vue';
import { wallpapers, loadWallpaperPreview, normalizePath, joinPath } from '../lib/workshop';
import SceneBackgroundCanvas from './SceneBackgroundCanvas.vue';
import { openPicker, openPackage } from '../lib/wallpaper-background';
import { loadExtractPreview } from '../lib/extract-preview';
import { t } from '../i18n';
import type { TranslationKey } from '../i18n';
import { keepBackgroundVideoPlaying } from '../lib/background-playback';
import { classifySceneError, type SceneErrorReasonKey } from '../lib/scene-source';
import { sceneQualityPresets, sceneTelemetry, type SceneQualityPreset } from '../lib/scene-performance';
import { call, convertFileSrc, isDesktop } from '../lib/desktop';
import { notify } from '../lib/notifications';
import { backgroundImported, initializeSettings, parseBackgroundUrl, saveBackgroundPreference, saveSetting, settings, settingsRecovered } from '../lib/settings';
import type { BackgroundSettings, MediaType } from '../lib/settings';

interface Media { url: string; type: MediaType | 'scene' | 'web' }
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
const fps = ref<30 | 60>(30);
const sceneQuality = ref<SceneQualityPreset>('balanced');
const pauseOnBlur = ref(true);
const sceneVersion = ref<string>();
const mountNonce = ref(0);
const sceneErrorKey = ref<SceneErrorReasonKey | null>(null);
function saveScene() {
  if (!unresolvedLocal || unresolvedLocal.type !== 'scene') return;
  unresolvedLocal = { ...unresolvedLocal, sceneFps: fps.value, sceneQuality: sceneQuality.value, scenePauseOnBlur: pauseOnBlur.value };
  void persist();
}
function sceneError(error: unknown) {
  console.warn('Scene playback failed', error);
  const reason = classifySceneError(error);
  sceneErrorKey.value = reason;
  mediaState.value = 'inactive';
  void notify(`${t('background.scene_failed')}\n${t(reason)}`);
}
const enabled = ref(false);
const soundEnabled = ref(false);
const volume = ref(1);
const hydrated = ref(false);
const opacity = ref(0.3);
const urlInput = ref('');
const current = shallowRef<Media>();
const emit = defineEmits<{ state: [value: WallpaperState] }>();
const mediaState = ref<WallpaperState>('loading');
const resolving = ref(false);
watch([enabled, () => current.value?.url, sceneVersion, mountNonce], () => {
  mediaState.value = 'loading';
  sceneErrorKey.value = null;
});
watch((): WallpaperState => {
  if (!hydrated.value) return 'loading';
  if (!enabled.value || opacity.value === 0) return 'inactive';
  if (resolving.value) return 'loading';
  return current.value ? mediaState.value : 'inactive';
}, state => emit('state', state));

const preview = shallowRef<Media>();
const previewHover = ref(false);
const previewImageState = ref<'loading' | 'ready' | 'failed'>('loading');
const scenePreviewUrl = ref<string>();
const scenePreviewLoading = ref(false);
const pending = shallowRef<LocalMedia>();
const appliedLocal = shallowRef<LocalMedia>();
const restored = shallowRef<{ name: string; key?: TranslationKey; wallpaperName?: string }>();
const applying = ref(false);
const fileInput = ref<HTMLInputElement>();
const backgroundVideo = ref<HTMLVideoElement>();
let selectionVersion = 0;
let previewTimer: number | undefined;
let unresolvedLocal: BackgroundSettings | undefined;

const wallpaperSource = computed(() => appliedLocal.value?.wallpaperName ?? restored.value?.wallpaperName ?? null);
const activePreview = computed(() => {
  if (preview.value) {
    return {
      type: preview.value.type,
      url: preview.value.url,
      pending: true,
      label: pending.value?.name ?? urlInput.value.trim()
    };
  }
  if (!current.value) return undefined;
  return {
    type: current.value.type,
    url: current.value.type === 'scene' ? scenePreviewUrl.value ?? '' : current.value.url,
    pending: false,
    label: wallpaperSource.value ?? appliedLocal.value?.name ?? restored.value?.name ?? current.value.url
  };
});
const webCover = shallowRef<Awaited<ReturnType<typeof loadWallpaperPreview>>>();
watch(() => {
  if (current.value?.type !== 'web') return undefined;
  const path = normalizePath(current.value.url).toLowerCase();
  return wallpapers.value.find(item => item.type === 'web' && item.path && item.file &&
    joinPath(item.path, item.file).toLowerCase() === path);
}, async (item, _, cleanup) => {
  webCover.value = undefined;
  let cancelled = false;
  cleanup(() => { cancelled = true; });
  if (!item) return;
  const cover = await loadWallpaperPreview(item);
  if (!cancelled && !cover.url.startsWith('https://placehold.co/')) webCover.value = cover;
}, { immediate: true });
const previewBadge = computed(() => {
  const item = activePreview.value;
  if (!item) return '';
  if (item.type === 'scene') return `${t('background.scene')} · ${fps.value} FPS`;
  if (item.type === 'web') return t('library.type_web');
  if (item.type === 'video') return t('background.video');
  return /\.gif(?:$|\?)/i.test(item.label || item.url) ? t('background.gif') : t('background.image');
});

watch(() => activePreview.value ? `${activePreview.value.type}\0${activePreview.value.url}` : '', () => {
  previewImageState.value = 'loading';
  previewHover.value = false;
});
watch([() => current.value?.type, () => current.value?.url, sceneVersion, mountNonce], ([type, url], _, onCleanup) => {
  scenePreviewUrl.value = undefined;
  scenePreviewLoading.value = false;
  if (type !== 'scene' || !url || !isDesktop()) return;
  const controller = new AbortController();
  let objectUrl: string | undefined;
  scenePreviewLoading.value = true;
  void loadExtractPreview(url, controller.signal).then(blob => {
    if (controller.signal.aborted) return;
    if (blob) {
      objectUrl = URL.createObjectURL(blob);
      scenePreviewUrl.value = objectUrl;
    }
  }).finally(() => {
    if (!controller.signal.aborted) scenePreviewLoading.value = false;
  });
  onCleanup(() => {
    controller.abort();
    if (objectUrl) URL.revokeObjectURL(objectUrl);
  });
});

function buildState(): BackgroundSettings {
  const local = appliedLocal.value;
  if (unresolvedLocal) {
    return { ...unresolvedLocal, enabled: enabled.value, opacity: opacity.value, soundEnabled: soundEnabled.value, volume: volume.value };
  }
  return {
    enabled: enabled.value, opacity: opacity.value, soundEnabled: soundEnabled.value, volume: volume.value, type: local?.browserFile ? null : current.value?.type ?? null,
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

function persistPreference(patch: Partial<Pick<BackgroundSettings, 'enabled' | 'opacity' | 'soundEnabled' | 'volume'>>) {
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
  sceneVersion.value = undefined;
  current.value = media;
  mountNonce.value++;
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
    if (/\.m?pkg$/i.test(file.fileName)) return openPackage(file.filePath, file.fileName);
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
  soundEnabled.value = saved?.soundEnabled === true;
  volume.value = saved?.volume ?? 1;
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
  if ((type === 'scene' || type === 'web') && saved.filePath) {
    sceneVersion.value = saved.sceneVersion;
    fps.value = saved.sceneFps ?? 30;
    sceneQuality.value = saved.sceneQuality ?? 'balanced';
    pauseOnBlur.value = saved.scenePauseOnBlur ?? true;
    restored.value = { name, wallpaperName: saved.wallpaperName ?? undefined };
    current.value = { url: saved.filePath, type };
    return;
  }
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

<style scoped>
.background-settings {
  container-type: inline-size;
}

.background-source-layout {
  display: grid;
  gap: 1rem;
  align-items: start;
}

.background-preview-panel {
  width: min(100%, 36rem);
  justify-self: center;
}

.background-audio {
  display: grid;
  gap: 0.75rem;
}

#bg-volume {
  accent-color: var(--accent-color);
}

@container (min-width: 40rem) {
  .background-source-layout.has-preview {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  }

  .background-preview-panel {
    width: 100%;
  }
}
</style>

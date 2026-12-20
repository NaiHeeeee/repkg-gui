<template>
  <div class="scroll preview">
    <p class="break-all font-medium" :title="entry.path">{{ entry.name }}</p>
    <p class="text-[var(--text-secondary)] break-all text-xs mt-1 mb-3">{{ entry.parent || '/' }}</p>
    <div v-if="imageTools || canSetBackground" class="flex flex-wrap items-center gap-1.5 mb-2 text-xs">
      <template v-if="imageTools">
        <span class="tabular-nums text-[var(--text-secondary)] mr-auto">{{ dimensions.width }} × {{ dimensions.height }}</span>
        <button type="button" class="sort-btn glass-effect rounded-md px-2 py-1" :aria-pressed="checker"
          @click="checker = !checker">{{ t('resources.checkerboard') }}</button>
        <button type="button" class="sort-btn glass-effect rounded-md px-2 py-1" :aria-pressed="!actualSize"
          @click="actualSize = false">{{ t('resources.fit') }}</button>
        <button type="button" class="sort-btn glass-effect rounded-md px-2 py-1" :aria-pressed="actualSize"
          @click="actualSize = true">{{ t('resources.actual_size') }}</button>
        <button type="button" class="glass-effect rounded-md px-2 py-1" :disabled="copying || (player === 'video' && !frameReady)" @click="copyImage">
          {{ t('resources.copy_image') }}
        </button>
      </template>
      <button v-if="canSetBackground" type="button" class="glass-effect rounded-md px-2 py-1" :disabled="saving"
        @click="setBackground">{{ t('background.set') }}</button>
    </div>
    <p v-if="feedback" class="text-xs mb-2 text-[var(--text-secondary)]" role="status">{{ feedback }}</p>
    <div v-if="url && player !== 'audio'" class="resource-inspection-viewport rounded-lg"
      :class="{ 'resource-checker': imageTools && checker, 'resource-actual-size': imageTools && actualSize }">
      <video v-if="player === 'video'" ref="video" :key="url" :src="url" class="resource-inspection-media bg-black"
        controls playsinline crossorigin="anonymous" :preload="entry.kind === 'tex' && canUseResourceBackground(entry) ? 'auto' : 'metadata'"
        @loadedmetadata="mediaLoaded" @loadeddata="frameLoaded" @error="mediaFailed" />
      <img v-else ref="image" :key="url" :src="url" :alt="entry.path" class="resource-inspection-media"
        @load="mediaLoaded" @error="mediaFailed">
    </div>
    <audio v-else-if="url && player === 'audio'" :key="url" :src="url" class="w-full" controls preload="metadata" @error="mediaFailed" />
    <pre v-else class="whitespace-pre-wrap break-all text-xs">{{ message }}</pre>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { t } from '../i18n';
import { call, convertFileSrc } from '../lib/desktop';
import { previewMime } from '../lib/extract-preview';
import { canUseResourceBackground, copyResourceImage, queueResourcePreview, type ResourceEntry } from '../lib/resource-preview';
import { applyResourceBackground, problem, saving } from '../lib/wallpaper-background';

const props = defineProps<{ entry: ResourceEntry; path: string; version: string; sourceName: string }>();
const player = ref('');
const url = ref('');
const message = ref('');
const feedback = ref('');
const image = ref<HTMLImageElement>();
const video = ref<HTMLVideoElement>();
const dimensions = ref({ width: 0, height: 0 });
const actualSize = ref(false);
const checker = ref(false);
const copying = ref(false);
const frameReady = ref(false);
const ready = computed(() => dimensions.value.width > 0 && dimensions.value.height > 0);
const imageTools = computed(() => ready.value && (player.value !== 'video' || props.entry.kind === 'tex'));
const canSetBackground = computed(() => ready.value && canUseResourceBackground(props.entry));
let releaseMedia: (() => void) | undefined;

function clearMedia() {
  releaseMedia?.();
  releaseMedia = undefined;
  if (url.value.startsWith('blob:')) URL.revokeObjectURL(url.value);
  url.value = '';
  player.value = '';
  dimensions.value = { width: 0, height: 0 };
  frameReady.value = false;
}

function mediaLoaded(event: Event) {
  const media = event.currentTarget as HTMLImageElement | HTMLVideoElement;
  if (media.src !== url.value) return;
  dimensions.value = media instanceof HTMLVideoElement
    ? { width: media.videoWidth, height: media.videoHeight }
    : { width: media.naturalWidth, height: media.naturalHeight };
}

function frameLoaded(event: Event) {
  if ((event.currentTarget as HTMLVideoElement).src === url.value) frameReady.value = true;
}

function mediaFailed(event: Event) {
  if ((event.currentTarget as HTMLMediaElement).src !== url.value) return;
  clearMedia();
  message.value = t('resources.unsupported');
}

watch(() => props.entry, (entry, _, cleanup) => {
  actualSize.value = false;
  feedback.value = '';
  message.value = t('resources.loading');
  const token = crypto.randomUUID();
  const controller = new AbortController();
  const signal = controller.signal;
  const release = () => call('close_resource_media', { token }).catch(() => {});
  cleanup(() => {
    controller.abort();
    clearMedia();
  });
  const args = { path: props.path, version: props.version, index: entry.index };
  void queueResourcePreview(async () => {
    if (signal.aborted) return;
    if (['tex', 'video', 'audio'].includes(entry.kind)) {
      const opened = await call('open_resource_media', { ...args, token });
      if (opened) {
        if (signal.aborted) {
          await release();
          return;
        }
        releaseMedia = () => { void release(); };
        player.value = entry.kind === 'audio' ? 'audio' : 'video';
        url.value = convertFileSrc('resource-' + token, 'workshop-preview');
        return;
      }
    }
    const response = await call('preview_resource', args);
    if (signal.aborted) return;
    const bytes = new Uint8Array(response);
    if (entry.kind === 'text') {
      message.value = new TextDecoder().decode(bytes) + (entry.size > bytes.length ? '\n… ' + t('resources.truncated') : '');
      return;
    }
    const type = previewMime(bytes);
    if (!type) throw new Error('Unsupported preview');
    if (type === 'video/mp4') player.value = 'video';
    url.value = URL.createObjectURL(new Blob([bytes], { type }));
  }).catch(() => { if (!signal.aborted) message.value = t('resources.unavailable'); });
}, { immediate: true });

async function copyImage() {
  const entry = props.entry;
  const media = player.value === 'video' ? video.value : image.value;
  if (!media || copying.value || !imageTools.value) return;
  copying.value = true;
  try {
    await copyResourceImage(media, dimensions.value.width, dimensions.value.height);
    if (entry === props.entry) feedback.value = t('resources.copied_image');
  } catch {
    if (entry === props.entry) feedback.value = t('resources.copy_image_failed');
  } finally {
    copying.value = false;
  }
}

async function setBackground() {
  const entry = props.entry;
  if (!canSetBackground.value || saving.value) return;
  feedback.value = '';
  const applied = await applyResourceBackground(props.path, props.version, entry.index, props.sourceName);
  if (entry === props.entry) feedback.value = applied ? t('background.success') : problem.value || t('background.failed');
}
</script>

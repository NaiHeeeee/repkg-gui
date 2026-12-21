<template>
  <button ref="card" type="button" class="wallpaper-card cursor-pointer text-left" :aria-label="extractedPath(wallpaper) ? wallpaper.name + ' · ' + t('library.extracted') : wallpaper.name" :aria-pressed="multiSelect ? selected : undefined"
    @click="select" @contextmenu.prevent="openMenu" @mouseenter="hovering = true" @mouseleave="hovering = false"
    @keydown.shift.f10.prevent="openMenu">
    <div class="wallpaper-card-image aspect-square bg-[var(--bg-tertiary)] rounded-lg overflow-hidden relative">
      <div v-if="failed" class="w-full h-full flex items-center justify-center bg-[var(--bg-secondary)] text-[var(--text-secondary)]">
        <svg class="w-8 h-8" viewBox="0 0 24 24" fill="none" stroke="currentColor" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14m-6-6h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
        </svg>
      </div>
      <template v-else-if="preview?.video">
        <VideoPoster :src="preview.url" :max-edge="384" class="w-full h-full" />
        <video v-if="hovering" :src="preview.url" class="absolute inset-0 w-full h-full object-cover"
          muted loop autoplay playsinline />
      </template>
      <img v-else-if="preview" ref="imageEl" :src="preview.url" alt="" class="wallpaper-card-media w-full h-full object-cover"
        :class="{ 'is-loaded': imageLoaded }" decoding="async" draggable="false" @load="imageLoaded = true" @error="failed = true">
      <div v-else class="wallpaper-skeleton w-full h-full" aria-hidden="true" />
      <span v-if="extractedPath(wallpaper)" class="wallpaper-extracted-badge">{{ t('library.extracted') }}</span>
      <span v-if="showSize" class="wallpaper-size-badge">{{ formatSize(wallpaper.sizeBytes ?? wallpaper.pkgSize) }}</span>
      <span v-if="collections[wallpaper.key]?.favorite" class="absolute top-2 rounded bg-black/55 px-1.5 text-sm text-white" :class="multiSelect ? 'right-10' : 'right-2'" aria-hidden="true">★</span>
      <span v-if="multiSelect" class="wallpaper-selection-mark" :class="{ checked: selected }" aria-hidden="true">
        <svg v-if="selected" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3"><path d="m5 12 4 4L19 6" /></svg>
      </span>
    </div>
    <div class="wallpaper-card-caption absolute bottom-0 left-0 right-0 h-16 rounded-b-lg bg-gradient-to-t from-black/80 via-black/50 to-transparent flex items-center justify-center px-3 pb-1">
      <p class="text-white text-sm leading-5 font-medium text-center line-clamp-2 break-words w-full">{{ wallpaper.name }}</p>
    </div>
  </button>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref, shallowRef, watch } from 'vue';
import { loadWallpaperPreview } from '../lib/workshop';
import { formatSize } from '../lib/format-size';
import { extractedPath } from '../lib/extracted-index';
import { t } from '../i18n';
import { collections } from '../lib/library-collections';
import type { Wallpaper } from '../lib/workshop';
import type { CardSelection } from '../lib/details';
import VideoPoster from './VideoPoster.vue';

const { wallpaper } = defineProps<{ wallpaper: Wallpaper; multiSelect?: boolean; selected?: boolean; showSize?: boolean }>();
const emit = defineEmits<{
  select: [selection: CardSelection, event: MouseEvent];
  menu: [selection: CardSelection, event: MouseEvent | KeyboardEvent];
}>();
const card = ref<HTMLButtonElement>();
const imageEl = ref<HTMLImageElement>();
const hovering = ref(false);
const visible = ref(false);
const preview = shallowRef<Awaited<ReturnType<typeof loadWallpaperPreview>>>();
const imageLoaded = ref(false);
const failed = ref(false);
let observer: IntersectionObserver | undefined;

function select(event: MouseEvent) {
  if (card.value) emit('select', { wallpaper, anchor: card.value }, event);
}

function openMenu(event: MouseEvent | KeyboardEvent) {
  if (card.value) emit('menu', { wallpaper, anchor: card.value }, event);
}

watch(imageEl, el => {
  if (el?.complete && el.naturalWidth > 0) imageLoaded.value = true;
});

watch(() => visible.value ? wallpaper : undefined, async (item, _, onCleanup) => {
  preview.value = undefined;
  imageLoaded.value = false;
  failed.value = false;
  if (!item) return;
  let cancelled = false;
  onCleanup(() => { cancelled = true; });
  const media = await loadWallpaperPreview(item);
  if (!cancelled) preview.value = media;
});

onMounted(() => {
  if (!card.value) return;
  observer = new IntersectionObserver(([entry]) => {
    if (!entry.isIntersecting) return;
    visible.value = true;
    observer?.disconnect();
  }, { rootMargin: '100px 0px', threshold: 0.1 });
  observer.observe(card.value);
});
onUnmounted(() => observer?.disconnect());
</script>

<template>
  <button ref="card" type="button" class="wallpaper-card group cursor-pointer text-left" :aria-label="wallpaper.name"
    @click="select" @contextmenu.prevent="openMenu" @mouseenter="setHover(true)" @mouseleave="setHover(false)"
    @keydown.shift.f10.prevent="openMenu">
    <div class="aspect-square bg-[var(--bg-tertiary)] rounded-lg overflow-hidden transition-transform duration-300 group-hover:scale-105 relative">
      <div v-if="failed" class="w-full h-full flex items-center justify-center bg-[var(--bg-secondary)] text-[var(--text-secondary)]">
        <svg class="w-8 h-8" viewBox="0 0 24 24" fill="none" stroke="currentColor" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14m-6-6h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
        </svg>
      </div>
      <video v-else-if="preview?.video" ref="video" :src="preview.url"
        class="w-full h-full object-cover" preload="metadata" muted loop playsinline @error="failed = true" />
      <img v-else-if="preview" :src="preview.url" alt="" class="w-full h-full object-cover"
        draggable="false" @error="failed = true">
      <div v-else class="w-full h-full flex items-center justify-center text-[var(--text-secondary)]">
        <SpinnerIcon class="w-12 h-12" />
      </div>
      <div class="absolute bottom-0 left-0 right-0 h-16 bg-gradient-to-t from-black/80 via-black/50 to-transparent flex items-center justify-center px-3 pb-1">
        <p class="text-white text-sm leading-5 font-medium text-center line-clamp-2 break-words w-full">{{ wallpaper.name }}</p>
      </div>
    </div>
  </button>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref, shallowRef, watch } from 'vue';
import { loadWallpaperPreview } from '../lib/workshop';
import type { Wallpaper } from '../lib/workshop';
import type { CardSelection } from '../lib/details';
import SpinnerIcon from './SpinnerIcon.vue';

const { wallpaper } = defineProps<{ wallpaper: Wallpaper }>();
const emit = defineEmits<{
  select: [selection: CardSelection];
  menu: [selection: CardSelection, event: MouseEvent | KeyboardEvent];
}>();
const card = ref<HTMLButtonElement>();
const video = ref<HTMLVideoElement>();
const visible = ref(false);
const preview = shallowRef<Awaited<ReturnType<typeof loadWallpaperPreview>>>();
const failed = ref(false);
let hovering = false;
let observer: IntersectionObserver | undefined;

function select() {
  if (card.value) emit('select', { wallpaper, anchor: card.value });
}

function openMenu(event: MouseEvent | KeyboardEvent) {
  if (card.value) emit('menu', { wallpaper, anchor: card.value }, event);
}

function setHover(value: boolean) {
  hovering = value;
  if (value && video.value) void video.value.play().catch(() => undefined);
  else video.value?.pause();
}

watch(video, element => {
  if (element && hovering) setHover(true);
});

watch(() => visible.value ? wallpaper : undefined, async (item, _, onCleanup) => {
  preview.value = undefined;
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

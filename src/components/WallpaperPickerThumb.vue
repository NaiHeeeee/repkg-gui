<template>
  <div ref="root" class="relative overflow-hidden bg-[var(--bg-tertiary)]">
    <VideoPoster v-if="preview?.video && !failed" :src="preview.url" :max-edge="160" class="h-full w-full" />
    <img v-else-if="preview && !failed" :src="preview.url" alt="" class="h-full w-full object-cover"
      draggable="false" @error="failed = true">
    <span v-else-if="visible && !failed" class="bg-preview-shimmer block h-full w-full" aria-hidden="true" />
    <span v-else class="flex h-full w-full items-center justify-center text-[var(--text-secondary)]" aria-hidden="true">
      <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
        <rect x="3" y="4" width="18" height="16" rx="2" />
        <path stroke-linecap="round" stroke-linejoin="round" d="m4 17 5-5 4 4 3-3 4 4" />
      </svg>
    </span>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref, shallowRef, watch } from 'vue';
import VideoPoster from './VideoPoster.vue';
import { loadWallpaperPreview } from '../lib/workshop';
import type { Wallpaper } from '../lib/workshop';

const props = defineProps<{ wallpaper: Wallpaper }>();
const root = ref<HTMLElement>();
const visible = ref(false);
const failed = ref(false);
const preview = shallowRef<Awaited<ReturnType<typeof loadWallpaperPreview>>>();
let observer: IntersectionObserver | undefined;

watch(() => visible.value ? props.wallpaper : undefined, async (item, _, onCleanup) => {
  preview.value = undefined;
  failed.value = false;
  if (!item) return;
  let cancelled = false;
  onCleanup(() => { cancelled = true; });
  const media = await loadWallpaperPreview(item);
  if (!cancelled) preview.value = media;
});

onMounted(() => {
  if (!root.value) return;
  observer = new IntersectionObserver(([entry]) => {
    if (!entry.isIntersecting) return;
    visible.value = true;
    observer?.disconnect();
  }, { rootMargin: '80px 0px' });
  observer.observe(root.value);
});
onUnmounted(() => observer?.disconnect());
</script>

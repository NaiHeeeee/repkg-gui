<template>
  <div ref="tile" class="grid h-10 w-10 shrink-0 place-items-center overflow-hidden rounded-md bg-[var(--bg-tertiary)] text-[var(--text-secondary)]" aria-hidden="true">
    <img v-if="source" :src="source" alt="" class="h-full w-full object-cover" @error="releasePreview">
    <svg v-else class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
      <path stroke-linecap="round" stroke-linejoin="round" d="M3.5 8 12 3l8.5 5v8L12 21l-8.5-5V8Zm0 0L12 13l8.5-5M12 13v8" />
    </svg>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue';
import { loadExtractPreview } from '../lib/extract-preview';

const props = defineProps<{ path: string }>();
const tile = ref<HTMLDivElement>();
const source = ref('');
const abort = new AbortController();
let observer: IntersectionObserver | undefined;

async function load() {
  const preview = await loadExtractPreview(props.path, abort.signal);
  if (preview && !abort.signal.aborted) source.value = URL.createObjectURL(preview);
}

function releasePreview() {
  if (!source.value) return;
  URL.revokeObjectURL(source.value);
  source.value = '';
}

onMounted(() => {
  if (!tile.value) return;
  observer = new IntersectionObserver(entries => {
    if (!entries.some(entry => entry.isIntersecting)) return;
    observer?.disconnect();
    void load();
  });
  observer.observe(tile.value);
});

onUnmounted(() => {
  observer?.disconnect();
  abort.abort();
  releasePreview();
});
</script>

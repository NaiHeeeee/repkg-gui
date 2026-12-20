<template>
  <div class="relative overflow-hidden bg-[var(--bg-tertiary)]">
    <canvas v-if="status !== 'failed'" ref="canvas" aria-hidden="true"
      class="block h-full w-full transition-opacity duration-200"
      :class="[fit === 'contain' ? 'object-contain' : 'object-cover', status === 'ready' ? 'opacity-100' : 'opacity-0']" />
    <span v-if="status === 'loading'" class="bg-preview-shimmer pointer-events-none absolute inset-0" aria-hidden="true" />
    <span v-else-if="status === 'failed'"
      class="absolute inset-0 grid place-items-center px-2 text-center text-xs text-[var(--text-secondary)]">
      {{ t('resources.unavailable') }}
    </span>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue';
import { t } from '../i18n';
import { drawVideoFrame, paintVideoFrame } from '../lib/extract-preview';

const props = withDefaults(defineProps<{ src: string; maxEdge?: number; fit?: 'cover' | 'contain'; playingVideo?: HTMLVideoElement; animate?: boolean }>(), {
  fit: 'cover'
});
const canvas = ref<HTMLCanvasElement>();
const status = ref<'loading' | 'ready' | 'failed'>('loading');

watch([() => props.src, () => props.playingVideo], () => { status.value = 'loading'; });
watch([canvas, () => props.src, () => props.playingVideo, () => !!props.playingVideo && props.animate], ([target, url, playing, animate], _, cleanup) => {
  if (!target || !url) return;
  if (playing) {
    let frame = 0;
    const paint = () => {
      if (playing.readyState < HTMLMediaElement.HAVE_CURRENT_DATA) return;
      if (paintVideoFrame(playing, target, props.maxEdge)) status.value = 'ready';
      if (animate) frame = requestAnimationFrame(paint);
    };
    const ready = () => { cancelAnimationFrame(frame); paint(); };
    const fail = () => { status.value = 'failed'; cancelAnimationFrame(frame); };
    playing.addEventListener('loadeddata', ready);
    playing.addEventListener('error', fail);
    playing.error ? fail() : ready();
    cleanup(() => {
      cancelAnimationFrame(frame);
      playing.removeEventListener('loadeddata', ready);
      playing.removeEventListener('error', fail);
    });
    return;
  }
  status.value = 'loading';
  target.width = 16;
  target.height = 9;
  let request: AbortController | undefined;
  const observer = new IntersectionObserver(([entry]) => {
    if (!entry.isIntersecting) {
      request?.abort();
      request = undefined;
      return;
    }
    if (request) return;
    request = new AbortController();
    const { signal } = request;
    void drawVideoFrame(url, target, signal, props.maxEdge).catch(() => false).then(ok => {
      if (signal.aborted) return;
      observer.disconnect();
      status.value = ok ? 'ready' : 'failed';
    });
  }, { rootMargin: '100px' });
  observer.observe(target);
  cleanup(() => {
    observer.disconnect();
    request?.abort();
  });
}, { flush: 'post' });
</script>

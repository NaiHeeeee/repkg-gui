<template>
  <div ref="viewport" class="relative h-full w-full overflow-hidden">
    <iframe ref="frame" v-if="url" :src="url" title="Wallpaper" tabindex="-1" sandbox="allow-scripts" allow="autoplay"
      class="absolute top-1/2 left-1/2 border-0 pointer-events-none" :style="frameStyle" @load="loaded" @error="emit('error', $event)" />
  </div>
</template>
<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref, watch } from 'vue';
import { call, convertFileSrc } from '../lib/desktop';
const props = defineProps<{ path: string; soundEnabled?: boolean; volume?: number }>();
const emit = defineEmits<{ ready: []; error: [unknown] }>();
const token = crypto.randomUUID();
const url = ref('');
const frame = ref<HTMLIFrameElement>();
const viewport = ref<HTMLDivElement>();
const viewportSize = ref({ width: 0, height: 0 });
const frameSize = ref({ width: 0, height: 0 });
let sizeObserver: ResizeObserver | undefined;

const frameStyle = computed(() => {
  const { width, height } = frameSize.value;
  const scale = width && height ? Math.max(viewportSize.value.width / width, viewportSize.value.height / height) : 1;
  return {
    width: width ? `${width}px` : '100%',
    height: height ? `${height}px` : '100%',
    transform: `translate(-50%, -50%) scale(${scale})`,
  };
});

function syncSize() {
  if (!viewport.value) return;
  const width = viewport.value.clientWidth;
  const height = viewport.value.clientHeight;
  if (!width || !height) return;
  viewportSize.value = { width, height };
  // Keep the wallpaper's actual viewport during an edge drag. Scaling the
  // existing frame avoids running its resize handlers and reallocating canvases.
  if (!frameSize.value.width || !document.documentElement.classList.contains('window-resizing')) {
    frameSize.value = viewportSize.value;
  }
}
function updateSound() {
  frame.value?.contentWindow?.postMessage({ type: 'repkg-background-sound', enabled: props.soundEnabled === true, volume: props.volume ?? 1 }, '*');
}
function loaded() { updateSound(); emit('ready'); }
watch(() => [props.soundEnabled, props.volume], updateSound);
let stopped = false;
onMounted(async () => {
  syncSize();
  sizeObserver = new ResizeObserver(syncSize);
  if (viewport.value) sizeObserver.observe(viewport.value);
  window.addEventListener('window-resize-settled', syncSize);
  try {
    const entry = await call('open_web_background', { path: props.path, token });
    if (stopped) {
      await call('close_web_background', { token });
      return;
    }
    // convertFileSrc encodes the path, but relative asset requests need actual slashes.
    const origin = new URL(convertFileSrc(token, 'web-background'));
    url.value = origin.protocol + '//' + origin.host + '/' + token + '/' + entry.split('/').map(encodeURIComponent).join('/');
  } catch (error) { if (!stopped) emit('error', error); }
});
onBeforeUnmount(() => {
  stopped = true;
  sizeObserver?.disconnect();
  window.removeEventListener('window-resize-settled', syncSize);
  void call('close_web_background', { token }).catch(() => {});
});
</script>

<template>
  <canvas ref="canvas" class="h-full w-full" />
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { SceneInstance } from 'webwallgl';
import { call, convertFileSrc } from '../lib/desktop';
import { sceneSource } from '../lib/scene-source';

const props = withDefaults(
  defineProps<{ path: string; version?: string; fps: 30 | 60; paused: boolean; pauseOnBlur?: boolean; soundEnabled?: boolean }>(),
  { pauseOnBlur: true }
);
const emit = defineEmits<{ ready: []; error: [unknown] }>();
const canvas = ref<HTMLCanvasElement>();
const token = crypto.randomUUID();
const controller = new AbortController();
let player: SceneInstance | undefined;
let stopped = false;
let blurred = typeof document !== 'undefined' ? !document.hasFocus() : false;
let wallpaperMode = typeof document !== 'undefined'
  ? document.documentElement.classList.contains('wallpaper-mode')
  : false;
let modeObserver: MutationObserver | undefined;
let boundCanvas: HTMLCanvasElement | undefined;

function onBlur() {
  blurred = true;
  syncPlayback();
}

function onFocus() {
  blurred = false;
  syncPlayback();
}

function onContextLost(event: Event) {
  event.preventDefault();
  if (stopped) return;
  stop();
  emit('error', new Error('WebGL2 context lost'));
}

function stop() {
  if (stopped) return;
  stopped = true;
  controller.abort();
  document.removeEventListener('visibilitychange', syncPlayback);
  window.removeEventListener('blur', onBlur);
  window.removeEventListener('focus', onFocus);
  boundCanvas?.removeEventListener('webglcontextlost', onContextLost);
  boundCanvas = undefined;
  modeObserver?.disconnect();
  modeObserver = undefined;
  player?.destroy({ releasePkgCache: true });
  player = undefined;
  void call('close_dynamic_scene', { token }).catch(() => {});
}

function syncPlayback() {
  const pauseForBlur = props.pauseOnBlur && blurred && !wallpaperMode;
  if (document.hidden || props.paused || pauseForBlur) player?.pause();
  else player?.resume();
}

onMounted(async () => {
  try {
    const [{ createScene }, properties] = await Promise.all([
      import('webwallgl'),
      call('open_dynamic_scene', {
        token,
        source: { kind: 'file', path: props.path },
        version: props.version
      })
    ]);
    if (stopped) return;
    const endpoint = convertFileSrc('scene-' + token, 'workshop-preview');
    const source = sceneSource(endpoint, properties);
    const depth = await source.needsDepth(controller.signal);
    if (stopped) return;
    const element = canvas.value!;
    // The background is fully redrawn each frame and never read back for export.
    const gl = element.getContext('webgl2', {
      depth, alpha: false, antialias: false, premultipliedAlpha: false, preserveDrawingBuffer: false
    });
    if (!gl) throw new Error('WebGL2 context unavailable');
    boundCanvas = element;
    element.addEventListener('webglcontextlost', onContextLost);
    player = createScene(element, {
      fit: 'cover',
      fps: props.fps,
      scripts: false,
      autoQuality: false,
      quality: { antiAliasing: 'off', particles: 'high', postProcessing: 'medium' },
      videoTexScale: 1,
      pointer: null,
      localAssets: 'off',
      volume: props.soundEnabled ? 1 : 0,
      audio: null,
      fadeIn: false,
      media: null
    });
    await player.load(source);
    source.clearCache();
    if (stopped) return;
    player.setFps(props.fps);
    player.setVolume(props.soundEnabled ? 1 : 0);
    blurred = !document.hasFocus();
    wallpaperMode = document.documentElement.classList.contains('wallpaper-mode');
    syncPlayback();
    document.addEventListener('visibilitychange', syncPlayback);
    window.addEventListener('blur', onBlur);
    window.addEventListener('focus', onFocus);
    modeObserver = new MutationObserver(() => {
      wallpaperMode = document.documentElement.classList.contains('wallpaper-mode');
      syncPlayback();
    });
    modeObserver.observe(document.documentElement, { attributeFilter: ['class'] });
    emit('ready');
  } catch (error) {
    if (stopped) return;
    stop();
    emit('error', error);
  }
});
watch([() => props.paused, () => props.pauseOnBlur], syncPlayback);
watch(() => props.fps, fps => player?.setFps(fps));
watch(() => props.soundEnabled, enabled => player?.setVolume(enabled ? 1 : 0));
onBeforeUnmount(stop);
</script>

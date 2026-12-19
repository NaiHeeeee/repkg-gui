<template>
  <canvas ref="canvas" class="h-full w-full" />
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { SceneInstance } from 'webwallgl';
import { call, convertFileSrc } from '../lib/desktop';
import { sceneSource } from '../lib/scene-source';

const props = defineProps<{ path: string; version?: string; fps: 30 | 60; paused: boolean }>();
const emit = defineEmits<{ ready: []; error: [unknown] }>();
const canvas = ref<HTMLCanvasElement>();
const token = crypto.randomUUID();
const controller = new AbortController();
let player: SceneInstance | undefined;
let stopped = false;

function stop() {
  if (stopped) return;
  stopped = true;
  controller.abort();
  document.removeEventListener('visibilitychange', syncPlayback);
  player?.destroy({ releasePkgCache: true });
  player = undefined;
  void call('close_dynamic_scene', { token }).catch(() => {});
}

function syncPlayback() {
  if (document.hidden || props.paused) player?.pause();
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
    // The background is fully redrawn each frame and never read back for export.
    canvas.value!.getContext('webgl2', {
      depth, alpha: false, antialias: false, premultipliedAlpha: false, preserveDrawingBuffer: false
    });
    player = createScene(canvas.value!, {
      fit: 'cover',
      fps: props.fps,
      scripts: false,
      autoQuality: false,
      quality: { antiAliasing: 'off', particles: 'high', postProcessing: 'medium' },
      videoTexScale: 1,
      pointer: null,
      localAssets: 'off',
      volume: 0,
      audio: null,
      fadeIn: false,
      media: null
    });
    await player.load(source);
    source.clearCache();
    if (stopped) return;
    player.setFps(props.fps);
    syncPlayback();
    document.addEventListener('visibilitychange', syncPlayback);
    emit('ready');
  } catch (error) {
    if (stopped) return;
    stop();
    emit('error', error);
  }
});
watch(() => props.paused, syncPlayback);
watch(() => props.fps, fps => player?.setFps(fps));
onBeforeUnmount(stop);
</script>

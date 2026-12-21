<template>
  <canvas :key="canvasKey" ref="canvas" class="h-full w-full" />
</template>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { SceneInstance } from 'webwallgl';
import { call, convertFileSrc } from '../lib/desktop';
import { sceneSource } from '../lib/scene-source';
import {
  isRecoverableSceneFailure,
  readJsHeapMb,
  SAFE_SCENE_CONFIG,
  sceneRenderConfig,
  sceneTelemetry,
  type SceneQualityPreset,
} from '../lib/scene-performance';

const props = withDefaults(
  defineProps<{
    path: string;
    version?: string;
    fps: 30 | 60;
    quality?: SceneQualityPreset;
    paused: boolean;
    pauseOnBlur?: boolean;
    soundEnabled?: boolean;
    volume?: number;
  }>(),
  { pauseOnBlur: true, quality: 'balanced', volume: 1 }
);
const emit = defineEmits<{ ready: []; error: [unknown] }>();
const canvas = ref<HTMLCanvasElement>();
const canvasKey = ref(0);
const token = crypto.randomUUID();
const controller = new AbortController();
let player: SceneInstance | undefined;
let stopped = false;
let safeMode = false;
let autoDegraded = false;
let warnings = 0;
let lastWarning = '';
let currentRenderDpr = 0;
let telemetryTimer: ReturnType<typeof setInterval> | undefined;
let sceneProperties: Record<string, unknown> | null = null;
let createSceneFn: typeof import('webwallgl').createScene | undefined;
let blurred = typeof document !== 'undefined' ? !document.hasFocus() : false;
let wallpaperMode = typeof document !== 'undefined'
  ? document.documentElement.classList.contains('wallpaper-mode')
  : false;
let modeObserver: MutationObserver | undefined;
let boundCanvas: HTMLCanvasElement | undefined;

function pausedReason(): 'hidden' | 'blur' | 'opacity' | null {
  if (document.hidden) return 'hidden';
  if (props.paused) return 'opacity';
  if (props.pauseOnBlur && blurred && !wallpaperMode) return 'blur';
  return null;
}

function publishTelemetry() {
  if (stopped || !player || !boundCanvas) return;
  const stats = player.stats;
  const info = player.info;
  const reason = pausedReason();
  sceneTelemetry.value = {
    fps: Math.max(0, Math.round(stats.fps || 0)),
    targetFps: props.fps,
    running: stats.running && !player.paused,
    pausedReason: reason,
    width: boundCanvas.width,
    height: boundCanvas.height,
    layerCount: info?.layerCount ?? 0,
    hasModels: info?.hasModels ?? false,
    hasParticles: info?.hasParticles ?? false,
    quality: player.getQuality(),
    degraded: safeMode || autoDegraded,
    warnings,
    lastWarning,
    heapMb: readJsHeapMb(),
  };
}

function onBlur() {
  blurred = true;
  syncPlayback();
}

function onFocus() {
  blurred = false;
  syncPlayback();
}

function setTelemetryPolling(active: boolean) {
  if (active) {
    if (telemetryTimer === undefined && !stopped && player) {
      telemetryTimer = setInterval(() => {
        if (!document.hidden) publishTelemetry();
      }, 1000);
    }
  } else if (telemetryTimer !== undefined) {
    clearInterval(telemetryTimer);
    telemetryTimer = undefined;
  }
}

let mountGen = 0;
function detachPlayer(releasePkgCache: boolean) {
  mountGen++;
  setTelemetryPolling(false);
  boundCanvas?.removeEventListener('webglcontextlost', onContextLost);
  boundCanvas = undefined;
  player?.destroy({ releasePkgCache });
  player = undefined;
}

function onContextLost(event: Event) {
  event.preventDefault();
  if (stopped) return;
  if (!safeMode) {
    safeMode = true;
    warnings++;
    lastWarning = 'WebGL2 context lost';
    detachPlayer(false);
    canvasKey.value++;
    void nextTick(() => mountPlayer(true));
    return;
  }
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
  modeObserver?.disconnect();
  modeObserver = undefined;
  detachPlayer(true);
  sceneTelemetry.value = null;
  void call('close_dynamic_scene', { token }).catch(() => {});
}

function syncPlayback() {
  if (pausedReason()) {
    player?.pause();
    setTelemetryPolling(false);
  } else {
    player?.resume();
    setTelemetryPolling(true);
  }
  publishTelemetry();
}

async function mountPlayer(useSafeMode: boolean) {
  if (stopped || !createSceneFn) return;
  const gen = ++mountGen;
  try {
    const endpoint = convertFileSrc('scene-' + token, 'workshop-preview');
    const source = sceneSource(endpoint, sceneProperties);
    const depth = useSafeMode ? false : await source.needsDepth(controller.signal);
    if (stopped || gen !== mountGen) return;
    const element = canvas.value;
    if (!element) throw new Error('WebGL2 canvas unavailable');
    const config = useSafeMode ? SAFE_SCENE_CONFIG : sceneRenderConfig(props.quality);
    currentRenderDpr = config.renderDpr;
    // The background is fully redrawn each frame and never read back for export.
    // Hardware backbuffer MSAA smooths rotated quads, puppet meshes, and 3D models without blurring textures.
    const gl = element.getContext('webgl2', {
      depth,
      alpha: false,
      antialias: !useSafeMode,
      premultipliedAlpha: false,
      preserveDrawingBuffer: false,
      powerPreference: config.powerPreference,
    });
    if (!gl) throw new Error('WebGL2 context unavailable');
    boundCanvas = element;
    element.addEventListener('webglcontextlost', onContextLost);
    player = createSceneFn(element, {
      fit: 'cover',
      fps: props.fps,
      renderDpr: config.renderDpr,
      scripts: false,
      autoQuality: config.autoQuality,
      quality: config.quality,
      videoTexScale: config.videoTexScale,
      mountTimeoutMs: 30000,
      pointer: null,
      localAssets: 'off',
      volume: props.soundEnabled ? props.volume : 0,
      audio: null,
      fadeIn: false,
      media: null,
      onDiagnostic(message, level) {
        if (gen !== mountGen) return;
        if (level === 'warn' || level === 'error') {
          warnings++;
          lastWarning = message;
          if (/autoQuality/i.test(message)) autoDegraded = true;
        }
      },
    });
    await player.load(source);
    source.clearCache();
    if (stopped || gen !== mountGen) return;
    player.setFps(props.fps);
    player.setVolume(props.soundEnabled ? props.volume : 0);
    blurred = !document.hasFocus();
    wallpaperMode = document.documentElement.classList.contains('wallpaper-mode');
    syncPlayback();
    emit('ready');
  } catch (error) {
    if (stopped || gen !== mountGen) return;
    if (!useSafeMode && isRecoverableSceneFailure(error)) {
      safeMode = true;
      warnings++;
      lastWarning = error instanceof Error ? error.message : String(error ?? '');
      detachPlayer(false);
      canvasKey.value++;
      const recoveryGen = mountGen;
      await nextTick();
      if (recoveryGen === mountGen) await mountPlayer(true);
      return;
    }
    stop();
    emit('error', error);
  }
}

onMounted(async () => {
  try {
    const [{ createScene }, properties] = await Promise.all([
      import('webwallgl'),
      call('open_dynamic_scene', {
        token,
        source: { kind: 'file', path: props.path },
        version: props.version
      }).then(async properties => {
        if (stopped) await call('close_dynamic_scene', { token }).catch(() => {});
        return properties;
      })
    ]);
    if (stopped) {
      await call('close_dynamic_scene', { token }).catch(() => {});
      return;
    }
    createSceneFn = createScene;
    sceneProperties = properties;
    document.addEventListener('visibilitychange', syncPlayback);
    window.addEventListener('blur', onBlur);
    window.addEventListener('focus', onFocus);
    modeObserver = new MutationObserver(() => {
      const mode = document.documentElement.classList.contains('wallpaper-mode');
      if (mode === wallpaperMode) return;
      wallpaperMode = mode;
      syncPlayback();
    });
    modeObserver.observe(document.documentElement, { attributeFilter: ['class'] });
    await mountPlayer(false);
  } catch (error) {
    if (stopped) return;
    stop();
    emit('error', error);
  }
});

watch([() => props.paused, () => props.pauseOnBlur], syncPlayback);
watch(() => props.fps, fps => {
  player?.setFps(fps);
  publishTelemetry();
});
watch(() => props.quality, quality => {
  if (!player || stopped) return;
  safeMode = false;
  autoDegraded = false;
  const config = sceneRenderConfig(quality);
  player.setQuality(config.quality);
  player.setVideoTexScale(config.videoTexScale);
  if (config.renderDpr !== currentRenderDpr) {
    currentRenderDpr = config.renderDpr;
    player.setRenderDpr(config.renderDpr);
  }
  publishTelemetry();
});
watch(() => [props.soundEnabled, props.volume], () => player?.setVolume(props.soundEnabled ? props.volume : 0));
onBeforeUnmount(stop);
</script>

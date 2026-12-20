import { shallowRef } from 'vue';
import type { QualityOptions, ResolvedQuality } from 'webwallgl';

export const sceneQualityPresets = ['eco', 'balanced', 'high'] as const;
export type SceneQualityPreset = typeof sceneQualityPresets[number];

export function isSceneQualityPreset(value: unknown): value is SceneQualityPreset {
  return sceneQualityPresets.some(preset => preset === value);
}

export interface SceneRenderConfig {
  renderDpr: number;
  quality: Required<QualityOptions>;
  videoTexScale: number;
  autoQuality: boolean;
  powerPreference: WebGLPowerPreference;
}

// Emergency fallback only when WebGL2 loses context or fails shader/FBO allocation.
export const SAFE_SCENE_CONFIG: SceneRenderConfig = {
  renderDpr: 1,
  quality: { antiAliasing: 'off', particles: 'off', postProcessing: 'off' },
  videoTexScale: 0.5,
  autoQuality: false,
  powerPreference: 'low-power',
};

// All user-selectable tiers keep 100% native display resolution (renderDpr: 0),
// full-resolution video textures (videoTexScale: 1), and never silently blur via
// autoQuality or 0.5x half-res postProcessing. Performance scales via particle
// density, 1:1 screen-matched effect FBOs (medium) vs source-res FBOs (high),
// and GPU power preference.
export function sceneRenderConfig(preset: SceneQualityPreset): SceneRenderConfig {
  if (preset === 'eco') {
    return {
      renderDpr: 0,
      quality: { antiAliasing: 'off', particles: 'low', postProcessing: 'medium' },
      videoTexScale: 1,
      autoQuality: false,
      powerPreference: 'low-power',
    };
  }
  if (preset === 'high') {
    return {
      renderDpr: 0,
      quality: { antiAliasing: 'off', particles: 'high', postProcessing: 'high' },
      videoTexScale: 1,
      autoQuality: false,
      powerPreference: 'default',
    };
  }
  return {
    renderDpr: 0,
    quality: { antiAliasing: 'off', particles: 'medium', postProcessing: 'medium' },
    videoTexScale: 1,
    autoQuality: false,
    powerPreference: 'default',
  };
}

export interface SceneTelemetry {
  fps: number;
  targetFps: 30 | 60;
  running: boolean;
  pausedReason: 'hidden' | 'blur' | 'opacity' | null;
  width: number;
  height: number;
  layerCount: number;
  hasModels: boolean;
  hasParticles: boolean;
  quality: ResolvedQuality;
  degraded: boolean;
  warnings: number;
  lastWarning: string;
  heapMb: number | null;
}

export const sceneTelemetry = shallowRef<SceneTelemetry | null>(null);

export function readJsHeapMb(): number | null {
  const mem = (performance as Performance & { memory?: { usedJSHeapSize?: number } }).memory;
  if (!mem || typeof mem.usedJSHeapSize !== 'number' || !Number.isFinite(mem.usedJSHeapSize)) {
    return null;
  }
  return Math.round(mem.usedJSHeapSize / (1024 * 1024));
}

export function isRecoverableSceneFailure(error: unknown): boolean {
  const message = error instanceof Error ? `${error.name}: ${error.message}` : String(error ?? '');
  if (/missing scene\.json|source changed|not found|enoent|os error [23]\b|webgl2 context unavailable/i.test(message)) {
    return false;
  }
  return /context|shader|program|framebuffer|memory|out of memory|timeout|gl\.|webgl|bloom|effect/i.test(message);
}

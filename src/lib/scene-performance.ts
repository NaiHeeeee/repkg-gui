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
}

export const SAFE_SCENE_CONFIG: SceneRenderConfig = {
  renderDpr: 1,
  quality: { antiAliasing: 'off', particles: 'off', postProcessing: 'off' },
  videoTexScale: 0.5,
  autoQuality: true,
};

export function sceneRenderConfig(preset: SceneQualityPreset, deviceDpr = 1): SceneRenderConfig {
  const safeDpr = Number.isFinite(deviceDpr) && deviceDpr > 0 ? deviceDpr : 1;
  if (preset === 'eco') {
    return {
      renderDpr: Math.min(safeDpr, 1),
      quality: { antiAliasing: 'off', particles: 'low', postProcessing: 'off' },
      videoTexScale: 0.5,
      autoQuality: true,
    };
  }
  if (preset === 'high') {
    return {
      renderDpr: 0,
      quality: { antiAliasing: 'off', particles: 'high', postProcessing: 'medium' },
      videoTexScale: 1,
      autoQuality: true,
    };
  }
  return {
    renderDpr: Math.min(safeDpr, 1.25),
    quality: { antiAliasing: 'off', particles: 'medium', postProcessing: 'low' },
    videoTexScale: 0,
    autoQuality: true,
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

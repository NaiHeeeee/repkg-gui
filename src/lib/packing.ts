import { ref, shallowRef } from 'vue';
import { invoke } from '@tauri-apps/api/core';
import { listen } from '@tauri-apps/api/event';
import { call } from './desktop';

export const mediaExtensions = ['png', 'jpg', 'jpeg', 'webp', 'bmp', 'gif', 'mp4'];
export const packJob = ref('');
export const packProgress = shallowRef<{ current: number; total: number; entryPath: string }>();
export async function runPack<T>(action: (id: string) => Promise<T>): Promise<T> {
  if (packJob.value) throw new Error('Packing already in progress');
  const id = crypto.randomUUID();
  packJob.value = id;
  packProgress.value = undefined;
  let unlisten: (() => void) | undefined;
  try {
    unlisten = await listen<{ jobId: string; current: number; total: number; entryPath: string }>('pack-progress', event => {
      if (event.payload.jobId === id) packProgress.value = event.payload;
    });
    return await action(id);
  } finally {
    unlisten?.();
    packJob.value = '';
    packProgress.value = undefined;
  }
}
export function cancelPack() {
  if (packJob.value) void call('cancel_pack', { jobId: packJob.value });
}
export function selectPackOutput(ext: string, defaultPath: string) {
  return invoke<string | null>('plugin:dialog|save', {
    options: { defaultPath, filters: [{ name: ext.toUpperCase(), extensions: [ext] }] }
  });
}

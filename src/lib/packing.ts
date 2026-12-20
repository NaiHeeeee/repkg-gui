import { ref, shallowRef } from 'vue';
import { invoke } from '@tauri-apps/api/core';
import { listen } from '@tauri-apps/api/event';
import { call } from './desktop';
import { formatSize } from './format-size';
import { beginTask, finishTask, updateTask } from './tasks';

export const mediaExtensions = ['png', 'jpg', 'jpeg', 'webp', 'bmp', 'gif', 'mp4'];
export function formatSizeReport(input: number, output: number): string {
  return `${formatSize(input)} → ${formatSize(output)}${input ? ` (${(output / input * 100).toFixed(1)}%)` : ''}`;
}
export function formatPackBatchResult(
  summary: string,
  response: { completed: number; skipped: number; errors: string[]; cancelled: boolean; inputBytes: number; outputBytes: number },
  cancelledLabel: string,
): string {
  return [
    summary + (response.cancelled ? ' · ' + cancelledLabel : ''),
    response.completed > 0 ? formatSizeReport(response.inputBytes, response.outputBytes) : '',
    ...response.errors,
  ].filter(Boolean).join('\n');
}
export const packJob = ref('');
export const packProgress = shallowRef<{ current: number; total: number; entryPath: string }>();
export async function runPack<T>(action: (id: string) => Promise<T>, name = 'PKG / TEX', output?: string): Promise<T> {
  if (packJob.value) throw new Error('Packing already in progress');
  const id = crypto.randomUUID();
  packJob.value = id;
  packProgress.value = undefined;
  const task = beginTask('pack', name, () => runPack(action, name, output), cancelPack);
  let unlisten: (() => void) | undefined;
  try {
    unlisten = await listen<{ jobId: string; current: number; total: number; entryPath: string }>('pack-progress', event => {
      if (event.payload.jobId === id) {
        packProgress.value = event.payload;
        updateTask(task, { progress: event.payload.total ? Math.round(event.payload.current * 100 / event.payload.total) : undefined, details: event.payload.entryPath });
      }
    });
    const result = await action(id);
    const report = result as { cancelled?: boolean; errors?: string[] };
    finishTask(task, report.cancelled ? 'cancelled' : report.errors?.length ? 'warning' : 'success', report.errors?.join('\n'), output);
    return result;
  } catch (error) {
    finishTask(task, /cancel/i.test(String(error)) ? 'cancelled' : 'error', String(error));
    throw error;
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

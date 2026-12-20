import { shallowRef } from 'vue';

export type TaskKind = 'extract' | 'pack' | 'import';
export type TaskStatus = 'running' | 'success' | 'warning' | 'error' | 'cancelled' | 'interrupted';
export interface TaskRecord {
  id: string;
  kind: TaskKind;
  name: string;
  started: number;
  ended?: number;
  status: TaskStatus;
  progress?: number;
  details?: string;
  output?: string;
}

const storageKey = 'repkg-task-history-v1';
function restore(): TaskRecord[] {
  try {
    const records: TaskRecord[] = JSON.parse(localStorage.getItem(storageKey) ?? '[]');
    if (!Array.isArray(records)) return [];
    return records.filter(record => record && typeof record.id === 'string' && ['extract', 'pack', 'import'].includes(record.kind))
      .slice(0, 100).map(record => record.status === 'running' ? { ...record, status: 'interrupted', ended: Date.now() } : record);
  } catch { return []; }
}

export const taskRecords = shallowRef<TaskRecord[]>(restore());
const actions = new Map<string, { retry?: () => Promise<unknown>; cancel?: () => void }>();

function persist() {
  try { localStorage.setItem(storageKey, JSON.stringify(taskRecords.value)); } catch { /* History is optional. */ }
}

export function beginTask(kind: TaskKind, name: string, retry?: () => Promise<unknown>, cancel?: () => void) {
  const id = typeof crypto !== 'undefined' && crypto.randomUUID ? crypto.randomUUID() : `${Date.now()}-${Math.random()}`;
  const record: TaskRecord = { id, kind, name, started: Date.now(), status: 'running' };
  taskRecords.value = [record, ...taskRecords.value].slice(0, 100);
  actions.set(id, { retry, cancel });
  for (const key of actions.keys()) if (!taskRecords.value.some(task => task.id === key)) actions.delete(key);
  persist();
  return id;
}

export function updateTask(id: string, patch: Partial<Pick<TaskRecord, 'progress' | 'details' | 'output' | 'status'>>) {
  taskRecords.value = taskRecords.value.map(task => task.id === id ? { ...task, ...patch } : task);
}

export function finishTask(id: string, status: Exclude<TaskStatus, 'running' | 'interrupted'>, details?: string, output?: string) {
  taskRecords.value = taskRecords.value.map(task => task.id === id && task.status === 'running' ? { ...task, status, details, output, ended: Date.now() } : task);
  persist();
}

export function canCancelTask(id: string) { return !!actions.get(id)?.cancel; }
export function canRetryTask(id: string) { return !!actions.get(id)?.retry; }
export function cancelTask(id: string) { actions.get(id)?.cancel?.(); }
export async function retryTask(id: string) {
  const task = taskRecords.value.find(item => item.id === id);
  if (!task || task.status === 'running' || taskRecords.value.some(item => item.kind === task.kind && item.status === 'running')) return;
  await actions.get(id)?.retry?.();
}

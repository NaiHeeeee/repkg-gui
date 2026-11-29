import { ref, shallowReactive } from 'vue';
import { detectLanguage, isLanguage, t } from '../i18n';
import type { Language } from '../i18n';
import { call, isDesktop } from './desktop';
import { notify } from './notifications';
import { dedupePaths, normalizePath } from './workshop';

export type Theme = 'system' | 'light' | 'dark';
export type MediaType = 'image' | 'video';
export interface BackgroundSettings {
  enabled: boolean;
  url: string | null;
  type: MediaType | null;
  opacity: number;
  isLocalFile: boolean;
  fileName: string | null;
  fileSize: number | null;
  fileType: string | null;
  filePath: string | null;
}

interface Settings {
  language: Language;
  theme: Theme;
  'glass-effect': boolean;
  'auto-open-extract-folder': boolean;
  'auto-open-import-folder': boolean;
  'create-folder-per-wallpaper': boolean;
  'only-images': boolean;
  'no-tex-convert': boolean;
  'ignore-dir-structure': boolean;
  'overwrite-files': boolean;
  'extract-path': string;
  'extract-path-manual': string;
  'workshop-path': string;
  'workshop-paths': string[];
  'custom-background': BackgroundSettings | null;
}

const defaults: Settings = {
  language: detectLanguage(),
  theme: 'system',
  'glass-effect': false,
  'auto-open-extract-folder': false,
  'auto-open-import-folder': false,
  'create-folder-per-wallpaper': false,
  'only-images': false,
  'no-tex-convert': false,
  'ignore-dir-structure': false,
  'overwrite-files': false,
  'extract-path': '',
  'extract-path-manual': '',
  'workshop-path': '',
  'workshop-paths': [],
  'custom-background': null
};

export const settings = shallowReactive({ ...defaults });
export const settingsRecovered = ref(0);
let initialization: Promise<boolean> | undefined;
let loaded: boolean | undefined;
let timer: ReturnType<typeof setTimeout> | undefined;
let pending: { done: Promise<boolean>; finish: (saved: boolean) => void } | undefined;
let writing: Promise<void> | undefined;
let saveFailurePending = false;
let recoveryEdits: Partial<Settings> = {};
let recoveryReplacedBackground = false;

class InvalidSettings extends Error {
  constructor(readonly revision: string) {
    super('Invalid settings.json');
  }
}

export function parseBackgroundUrl(value: unknown) {
  if (typeof value !== 'string') return;
  try {
    const url = new URL(value);
    if (url.protocol === 'http:' || url.protocol === 'https:') return url;
  } catch {
    return;
  }
}

function readBackground(value: unknown): BackgroundSettings | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
  const data = value as Record<string, unknown>;
  const local = data.isLocalFile === true;
  const url = local ? null : parseBackgroundUrl(data.url)?.href ?? null;
  const size = data.fileSize;
  return {
    enabled: data.enabled === true,
    opacity: typeof data.opacity === 'number' && Number.isFinite(data.opacity)
      ? Math.min(1, Math.max(0, data.opacity)) : 0.3,
    url,
    type: (local || url) && (data.type === 'image' || data.type === 'video') ? data.type : null,
    isLocalFile: local,
    fileName: local && typeof data.fileName === 'string' ? data.fileName : null,
    fileSize: local && typeof size === 'number' && Number.isSafeInteger(size) && size >= 0 ? size : null,
    fileType: local && typeof data.fileType === 'string' ? data.fileType : null,
    filePath: local && typeof data.filePath === 'string' ? data.filePath : null
  };
}

async function readSettings() {
  const stored: Record<string, unknown> = Object.create(null);
  if (isDesktop()) {
    const file = await call('read_settings_file');
    if (file.status === 'invalid') throw new InvalidSettings(file.revision);
    if (file.status === 'ready') Object.assign(stored, file.value);
  } else {
    for (const key of Object.keys(defaults)) {
      const value = localStorage.getItem('repkg-' + key);
      if (value !== null) stored[key] = value;
    }
    for (const jsonKey of ['custom-background', 'workshop-paths'] as const) {
      if (typeof stored[jsonKey] === 'string') {
        try { stored[jsonKey] = JSON.parse(stored[jsonKey] as string); }
        catch { delete stored[jsonKey]; }
      }
    }
  }

  const parsed = { ...defaults, 'workshop-paths': [] as string[] };
  for (const key of Object.keys(defaults) as (keyof Settings)[]) {
    const value = stored[key];
    if (key === 'custom-background') parsed[key] = readBackground(value);
    else if (key === 'workshop-paths') {
      if (Array.isArray(value)) {
        parsed[key] = dedupePaths(value.filter((item): item is string => typeof item === 'string'));
      }
    } else if (key === 'language') {
      if (isLanguage(value)) parsed[key] = value;
    } else if (key === 'theme') {
      if (value === 'light' || value === 'claude-light') parsed[key] = 'light';
      else if (value === 'dark' || value === 'claude-dark') parsed[key] = 'dark';
      else if (value === 'system') parsed[key] = 'system';
    } else if (typeof defaults[key] === 'boolean') {
      if (typeof value === 'boolean' || value === 'true' || value === 'false') {
        Object.assign(parsed, { [key]: value === true || value === 'true' });
      }
    } else if (typeof value === 'string') {
      const clean = key === 'workshop-path' || key === 'extract-path' || key === 'extract-path-manual'
        ? normalizePath(value) : value;
      Object.assign(parsed, { [key]: clean });
    }
  }
  if (!parsed['workshop-paths'].length && parsed['workshop-path']) {
    parsed['workshop-paths'] = [parsed['workshop-path']];
  } else if (parsed['workshop-paths'].length && !parsed['workshop-path']) {
    parsed['workshop-path'] = parsed['workshop-paths'][0];
  }
  return parsed;
}

export function initializeSettings() {
  initialization ??= readSettings().then(parsed => {
    Object.assign(settings, parsed);
    return (loaded = true);
  }, error => {
    void notify(t('messages.settings_load_failed') + '\n' + error);
    return (loaded = false);
  });
  return initialization;
}

function reportSaveFailure(error: unknown) {
  if (saveFailurePending) return;
  saveFailurePending = true;
  void notify(t('messages.settings_save_failed') + '\n' + error).finally(() => { saveFailurePending = false; });
}

async function writeDesktopSettings() {
  let revision: string | undefined;
  if (!loaded) {
    try {
      const restored = await readSettings();
      const oldBackground = restored['custom-background'];
      const editedBackground = recoveryEdits['custom-background'];
      if (!recoveryReplacedBackground && oldBackground && editedBackground) {
        const { enabled, opacity } = editedBackground;
        recoveryEdits['custom-background'] = { ...oldBackground, enabled, opacity };
      }
      Object.assign(settings, restored, recoveryEdits);
      settingsRecovered.value++;
    } catch (error) {
      if (!(error instanceof InvalidSettings)) throw error;
      revision = error.revision;
    }
  }
  const contents = JSON.stringify(settings, null, 2);
  await call('write_settings_file', { revision, contents });
  loaded = true;
  recoveryEdits = {};
  recoveryReplacedBackground = false;
}

function writePending() {
  if (!pending || writing) return writing;
  const batch = pending;
  pending = undefined;
  writing = writeDesktopSettings().then(() => {
    batch.finish(true);
  }, error => {
    reportSaveFailure(error);
    batch.finish(false);
  }).finally(() => { writing = undefined; });
  return writing;
}

export async function flushSettings() {
  while (writing || pending) {
    clearTimeout(timer);
    timer = undefined;
    await writePending();
  }
}

export async function saveSetting<K extends keyof Settings>(
  key: K, value: Settings[K], kind?: 'automatic' | 'background-preferences'
) {
  if (loaded === undefined) await initializeSettings();
  if (!loaded && kind === 'automatic') return false;
  let nextValue = value;
  if (key === 'workshop-paths' && Array.isArray(value)) {
    nextValue = dedupePaths(value) as Settings[K];
    settings['workshop-path'] = (nextValue as string[])[0] ?? '';
  } else if ((key === 'workshop-path' || key === 'extract-path' || key === 'extract-path-manual') && typeof value === 'string') {
    nextValue = normalizePath(value) as Settings[K];
  }
  settings[key] = nextValue;

  if (!isDesktop()) {
    try {
      localStorage.setItem('repkg-' + key, typeof nextValue === 'object' ? JSON.stringify(nextValue) : String(nextValue));
      if (key === 'workshop-paths') localStorage.setItem('repkg-workshop-path', settings['workshop-path']);
      loaded = true;
      return true;
    } catch (error) {
      reportSaveFailure(error);
      return false;
    }
  }

  if (!loaded) {
    recoveryEdits[key] = nextValue;
    if (key === 'workshop-paths') recoveryEdits['workshop-path'] = settings['workshop-path'];
    if (key === 'custom-background' && kind !== 'background-preferences') recoveryReplacedBackground = true;
  }
  if (!pending) {
    let finish!: (saved: boolean) => void;
    const done = new Promise<boolean>(resolve => { finish = resolve; });
    pending = { done, finish };
  }
  clearTimeout(timer);
  timer = setTimeout(async () => {
    timer = undefined;
    await writing;
    if (timer === undefined) void writePending();
  }, 250);
  return pending.done;
}

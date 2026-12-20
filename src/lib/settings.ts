import { ref, shallowReactive, shallowRef } from 'vue';
import { detectLanguage, isLanguage, t } from '../i18n';
import type { Language } from '../i18n';
import { call, isDesktop } from './desktop';
import { notify } from './notifications';
import { dedupePaths, joinPath, normalizePath } from './workshop';
import {
  isLibrarySortKey,
  isLibrarySortOrder,
  type LibrarySortKey,
  type LibrarySortOrder
} from './library-sort';
import { isSceneQualityPreset, type SceneQualityPreset } from './scene-performance';

export const glassStrengths = ['subtle', 'standard', 'strong'] as const;
export const windowBackdrops = ['mica', 'mica_alt', 'acrylic', 'none'] as const;
type GlassStrength = typeof glassStrengths[number];
export type WindowBackdrop = typeof windowBackdrops[number];

function isGlassStrength(value: unknown): value is GlassStrength {
  return glassStrengths.some(strength => strength === value);
}

function isWindowBackdrop(value: unknown): value is WindowBackdrop {
  return windowBackdrops.some(backdrop => backdrop === value);
}

type Theme = 'system' | 'light' | 'dark';
export const extractFilterModes = ['all', 'media', 'only_exts', 'ignore_exts'] as const;
type ExtractFilterMode = typeof extractFilterModes[number];

function isExtractFilterMode(value: unknown): value is ExtractFilterMode {
  return extractFilterModes.some(mode => mode === value);
}
export type MediaType = 'image' | 'video';
export interface BackgroundSettings {
  wallpaperName?: string | null;
  enabled: boolean;
  soundEnabled?: boolean;
  volume?: number;
  url: string | null;
  type: MediaType | 'scene' | 'web' | null;
  sceneFps?: 30 | 60;
  sceneQuality?: SceneQualityPreset;
  scenePauseOnBlur?: boolean;
  sceneVersion?: string;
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
  'glass-strength': GlassStrength;
  'window-backdrop': WindowBackdrop;
  'auto-check-updates': boolean;
  'auto-open-extract-folder': boolean;
  'auto-open-import-folder': boolean;
  'create-folder-per-wallpaper': boolean;
  'only-images': boolean;
  'use-project-name': boolean;
  'extract-filter-mode': ExtractFilterMode;
  'extract-filter-exts': string;
  'keep-raw-tex': boolean;
  'write-tex-json': boolean;
  'copy-project-files': boolean;
  'no-tex-convert': boolean;
  'ignore-dir-structure': boolean;
  'overwrite-files': boolean;
  'extract-path': string;
  'extract-path-manual': string;
  'workshop-paths': string[];
  'library-sort-by': LibrarySortKey;
  'library-sort-order': LibrarySortOrder;
  'custom-background': BackgroundSettings | null;
}

const defaults: Settings = {
  language: detectLanguage(),
  theme: 'system',
  'glass-effect': false,
  'glass-strength': 'standard',
  'window-backdrop': 'mica',
  'auto-check-updates': true,
  'auto-open-extract-folder': false,
  'auto-open-import-folder': false,
  'create-folder-per-wallpaper': false,
  'only-images': false,
  'use-project-name': false,
  'extract-filter-mode': 'all',
  'extract-filter-exts': '',
  'keep-raw-tex': false,
  'write-tex-json': false,
  'copy-project-files': false,
  'no-tex-convert': false,
  'ignore-dir-structure': false,
  'overwrite-files': false,
  'extract-path': '',
  'extract-path-manual': '',
  'workshop-paths': [],
  'library-sort-by': 'date',
  'library-sort-order': 'desc',
  'custom-background': null
};

export const settings = shallowReactive({ ...defaults });
export const settingsInitialized = ref(false);
export const settingsRecovered = ref(0);
export const backgroundImported = ref(0);
export const legacyMigrationPrompt = shallowRef<{
  path: string;
  message: string;
  choose: (choice: 'retry' | 'new') => void;
}>();
export const closeUnsavedPrompt = shallowRef<{ choose: (choice: 'return' | 'discard') => void }>();
let initialization: Promise<boolean> | undefined;
let loaded: boolean | undefined;
let timer: ReturnType<typeof setTimeout> | undefined;
let pending: { done: Promise<boolean>; finish: (saved: boolean) => void } | undefined;
let writing: Promise<void> | undefined;
let saveFailurePending = false;
let edits: Partial<Settings> = {};
let backgroundPatch: Partial<Pick<BackgroundSettings, 'enabled' | 'opacity' | 'soundEnabled' | 'volume'>> = {};
let replacedBackground = false;
let workshopPathRevision = 0;

export function getWorkshopPathRevision() {
  return workshopPathRevision;
}

export function bumpWorkshopPathRevision() {
  return ++workshopPathRevision;
}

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
    ...(data.soundEnabled === true ? { soundEnabled: true } : {}),
    ...(typeof data.volume === 'number' && Number.isFinite(data.volume) ? { volume: Math.min(1, Math.max(0, data.volume)) } : {}),
    opacity: typeof data.opacity === 'number' && Number.isFinite(data.opacity)
      ? Math.min(1, Math.max(0, data.opacity)) : 0.3,
    url,
    ...(local && data.type === 'scene' ? {
      sceneFps: data.sceneFps === 60 ? 60 as const : 30 as const,
      sceneQuality: isSceneQualityPreset(data.sceneQuality) ? data.sceneQuality : 'balanced' as const,
      scenePauseOnBlur: data.scenePauseOnBlur !== false,
      sceneVersion: typeof data.sceneVersion === 'string' ? data.sceneVersion : undefined
    } : {}),
    type: local && (data.type === 'scene' || data.type === 'web') ? data.type : (local || url) && (data.type === 'image' || data.type === 'video') ? data.type : null,
    isLocalFile: local,
    ...(local && typeof data.wallpaperName === 'string' ? { wallpaperName: data.wallpaperName } : {}),
    fileName: local && typeof data.fileName === 'string' ? data.fileName : null,
    fileSize: local && typeof size === 'number' && Number.isSafeInteger(size) && size >= 0 ? size : null,
    fileType: local && typeof data.fileType === 'string' ? data.fileType : null,
    filePath: local && typeof data.filePath === 'string' ? data.filePath : null
  };
}

async function readSettings() {
  const stored: Record<string, unknown> = Object.create(null);
  if (isDesktop()) {
    let file = await call('read_settings_file');
    while (file.status === 'migration_blocked') {
      const { path, message } = file;
      const choice = await new Promise<'retry' | 'new'>(choose => {
        legacyMigrationPrompt.value = { path, message, choose };
      });
      legacyMigrationPrompt.value = undefined;
      file = await call('read_settings_file', { useNewSettings: choice === 'new' });
    }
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
    if (!Array.isArray(stored['workshop-paths'])) {
      stored['workshop-path'] = localStorage.getItem('repkg-workshop-path');
    }
  }

  return parseSettings(stored);
}

function parseSettings(stored: Record<string, unknown>) {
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
    } else if (key === 'glass-strength') {
      if (isGlassStrength(value)) parsed[key] = value;
    } else if (key === 'window-backdrop') {
      if (isWindowBackdrop(value)) parsed[key] = value;
    } else if (key === 'theme') {
      if (value === 'light' || value === 'claude-light') parsed[key] = 'light';
      else if (value === 'dark' || value === 'claude-dark') parsed[key] = 'dark';
      else if (value === 'system') parsed[key] = 'system';
    } else if (key === 'extract-filter-mode') {
      if (isExtractFilterMode(value)) parsed[key] = value;
    } else if (key === 'library-sort-by') {
      if (isLibrarySortKey(value)) parsed[key] = value;
    } else if (key === 'library-sort-order') {
      if (isLibrarySortOrder(value)) parsed[key] = value;
    } else if (typeof defaults[key] === 'boolean') {
      if (typeof value === 'boolean' || value === 'true' || value === 'false') {
        Object.assign(parsed, { [key]: value === true || value === 'true' });
      }
    } else if (typeof value === 'string') {
      const clean = key === 'extract-path' || key === 'extract-path-manual'
        ? normalizePath(value) : value;
      Object.assign(parsed, { [key]: clean });
    }
  }
  if (!isExtractFilterMode(stored['extract-filter-mode']) && parsed['only-images']) {
    parsed['extract-filter-mode'] = 'media';
  }
  parsed['only-images'] = parsed['extract-filter-mode'] === 'media';
  const legacyPath = stored['workshop-path'];
  if (!Array.isArray(stored['workshop-paths']) && typeof legacyPath === 'string') {
    parsed['workshop-paths'] = dedupePaths([legacyPath]);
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
  }).finally(() => {
    settingsInitialized.value = true;
  });
  return initialization;
}

function reportSaveFailure(error: unknown) {
  if (saveFailurePending) return;
  saveFailurePending = true;
  void notify(t('messages.settings_save_failed') + '\n' + error).finally(() => { saveFailurePending = false; });
}

function emptyBackground(): BackgroundSettings {
  return {
    enabled: false,
    url: null,
    type: null,
    opacity: 0.3,
    isLocalFile: false,
    fileName: null,
    fileSize: null,
    fileType: null,
    filePath: null,
  };
}

async function writeDesktopSettings() {
  const changes = edits;
  const bgPatch = backgroundPatch;
  const replaceBackground = replacedBackground;
  edits = {};
  backgroundPatch = {};
  replacedBackground = false;
  try {
    await persistChanges(changes, replaceBackground, bgPatch);
  } catch (error) {
    edits = { ...changes, ...edits };
    if (
      replaceBackground &&
      !replacedBackground &&
      Object.keys(backgroundPatch).length > 0
    ) {
      edits['custom-background'] = {
        ...(changes['custom-background'] ?? emptyBackground()),
        ...backgroundPatch,
      };
      backgroundPatch = {};
    } else if (!replacedBackground) {
      backgroundPatch = { ...bgPatch, ...backgroundPatch };
    }
    replacedBackground ||= replaceBackground;
    throw error;
  }
}

function buildPayload(
  changes: Partial<Settings>,
  replaceBackground: boolean,
  bgPatch: Partial<Pick<BackgroundSettings, 'enabled' | 'opacity' | 'soundEnabled' | 'volume'>>,
): Record<string, unknown> {
  const payload: Record<string, unknown> = { ...changes };
  if (Object.keys(bgPatch).length > 0) {
    if (!replaceBackground) {
      payload['custom-background'] = { ...bgPatch };
    } else {
      payload['custom-background'] = {
        ...((payload['custom-background'] as BackgroundSettings | null) ?? emptyBackground()),
        ...bgPatch,
      };
    }
  }
  return payload;
}

async function recoverAndWrite(
  revision: string,
  changes: Partial<Settings>,
  replaceBackground: boolean,
  bgPatch: Partial<Pick<BackgroundSettings, 'enabled' | 'opacity' | 'soundEnabled' | 'volume'>>,
) {
  const currentBg = settings['custom-background'];
  const fullChanges: Partial<Settings> = {
    ...settings,
    ...changes,
    ...(!replaceBackground && Object.keys(bgPatch).length > 0 && currentBg
      ? { 'custom-background': { ...currentBg, ...bgPatch } }
      : {}),
  };
  await call('write_settings_file', {
    revision,
    changes: fullChanges,
    backgroundPreferencesOnly: false,
  });
}

function applyRestoredSettings(
  restored: Settings,
  changes: Partial<Settings>,
  replaceBackground: boolean,
  bgPatch: Partial<Pick<BackgroundSettings, 'enabled' | 'opacity' | 'soundEnabled' | 'volume'>>,
) {
  let mergedBackground: BackgroundSettings | null = restored['custom-background'];
  if (replaceBackground && Object.hasOwn(changes, 'custom-background')) {
    mergedBackground = changes['custom-background'] ?? null;
  }
  if (Object.keys(bgPatch).length > 0) {
    mergedBackground = { ...(mergedBackground ?? emptyBackground()), ...bgPatch };
  }
  if (replacedBackground && Object.hasOwn(edits, 'custom-background')) {
    mergedBackground = edits['custom-background'] ?? null;
  }
  if (Object.keys(backgroundPatch).length > 0) {
    mergedBackground = { ...(mergedBackground ?? emptyBackground()), ...backgroundPatch };
  }
  Object.assign(settings, restored, changes, edits);
  settings['custom-background'] = mergedBackground;
  settingsRecovered.value++;
}

async function persistChanges(
  changes: Partial<Settings>,
  replaceBackground: boolean,
  bgPatch: Partial<Pick<BackgroundSettings, 'enabled' | 'opacity' | 'soundEnabled' | 'volume'>>,
) {
  let revision: string | undefined;
  if (!loaded) {
    try {
      const restored = await readSettings();
      applyRestoredSettings(restored, changes, replaceBackground, bgPatch);
    } catch (error) {
      if (!(error instanceof InvalidSettings)) throw error;
      revision = error.revision;
    }
  }
  if (revision) {
    await recoverAndWrite(revision, changes, replaceBackground, bgPatch);
    loaded = true;
    return;
  }
  try {
    await call('write_settings_file', {
      revision: undefined,
      changes: buildPayload(changes, replaceBackground, bgPatch),
      backgroundPreferencesOnly: !replaceBackground,
    });
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    if (!message.startsWith('SETTINGS_CORRUPT:')) throw error;
    loaded = false;
    try {
      const restored = await readSettings();
      applyRestoredSettings(restored, changes, replaceBackground, bgPatch);
      await call('write_settings_file', {
        revision: undefined,
        changes: buildPayload(changes, replaceBackground, bgPatch),
        backgroundPreferencesOnly: !replaceBackground,
      });
    } catch (readError) {
      if (!(readError instanceof InvalidSettings)) throw readError;
      await recoverAndWrite(readError.revision, changes, replaceBackground, bgPatch);
    }
  }
  loaded = true;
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

function ensurePending() {
  if (!pending) {
    let finish!: (saved: boolean) => void;
    const done = new Promise<boolean>(resolve => { finish = resolve; });
    pending = { done, finish };
  }
  return pending;
}

function hasPendingEdits() {
  return Object.keys(edits).length > 0 || Object.keys(backgroundPatch).length > 0;
}

export async function flushSettings() {
  let retried = false;
  while (writing || pending || (isDesktop() && !retried && hasPendingEdits())) {
    clearTimeout(timer);
    timer = undefined;
    if (!writing && !pending) {
      retried = true;
      ensurePending();
    }
    await (writing ?? writePending());
  }
  return !hasPendingEdits() && !pending && !writing;
}

function scheduleDesktopWrite() {
  const batch = ensurePending();
  clearTimeout(timer);
  timer = setTimeout(async () => {
    timer = undefined;
    await writing;
    if (timer === undefined) void writePending();
  }, 250);
  return batch.done;
}

export async function saveBackgroundPreference(
  patch: Partial<Pick<BackgroundSettings, 'enabled' | 'opacity' | 'soundEnabled' | 'volume'>>,
) {
  if (loaded === undefined) await initializeSettings();
  const base = (replacedBackground ? edits['custom-background'] : settings['custom-background']) ?? emptyBackground();
  settings['custom-background'] = { ...base, ...patch };

  if (!isDesktop()) {
    try {
      localStorage.setItem('repkg-custom-background', JSON.stringify(settings['custom-background']));
      loaded = true;
      return true;
    } catch (error) {
      reportSaveFailure(error);
      return false;
    }
  }

  if (replacedBackground) {
    edits['custom-background'] = settings['custom-background'];
  } else {
    backgroundPatch = { ...backgroundPatch, ...patch };
  }
  return scheduleDesktopWrite();
}

export async function defaultExtractPath() {
  const home = isDesktop() ? await call('get_home_dir').catch(() => '') : '';
  return home ? joinPath(home, 'Desktop', 'RePKG-GUI') : 'C:\\RePKG-GUI';
}

function encodeBrowserSetting(value: Settings[keyof Settings]) {
  return typeof value === 'object' ? JSON.stringify(value) : String(value);
}

function writeBrowserSettings(changes: Partial<Settings>) {
  const previous = new Map<string, string | null>();
  try {
    for (const [key, value] of Object.entries(changes)) {
      const storageKey = 'repkg-' + key;
      previous.set(storageKey, localStorage.getItem(storageKey));
      localStorage.setItem(storageKey, encodeBrowserSetting(value));
    }
    if (Object.hasOwn(changes, 'workshop-paths')) {
      const legacyKey = 'repkg-workshop-path';
      previous.set(legacyKey, localStorage.getItem(legacyKey));
      localStorage.removeItem(legacyKey);
    }
  } catch (error) {
    for (const [key, value] of [...previous].reverse()) {
      try {
        if (value === null) localStorage.removeItem(key);
        else localStorage.setItem(key, value);
      } catch {
        // Attempt to restore the remaining keys even if storage is still failing.
      }
    }
    throw error;
  }
}

export async function resetSettingsToDefaults() {
  if (loaded === undefined) await initializeSettings();
  const desktop = isDesktop();
  const path = await defaultExtractPath();
  const next: Settings = {
    ...defaults,
    language: detectLanguage(),
    'extract-path': path,
    'extract-path-manual': path,
    'workshop-paths': [],
  };

  if (!desktop) {
    try {
      writeBrowserSettings(next);
    } catch (error) {
      reportSaveFailure(error);
      return false;
    }
    loaded = true;
  } else {
    edits = { ...next };
    backgroundPatch = {};
    replacedBackground = true;
  }

  bumpWorkshopPathRevision();
  Object.assign(settings, next);
  backgroundImported.value++;
  return desktop ? scheduleDesktopWrite() : true;
}

export async function saveSetting<K extends keyof Settings>(
  key: K, value: Settings[K], kind?: 'automatic'
) {
  if (key === 'workshop-paths' && kind !== 'automatic') {
    bumpWorkshopPathRevision();
  }
  if (loaded === undefined) await initializeSettings();
  if (!loaded && kind === 'automatic') return false;
  let nextValue = value;
  if (key === 'workshop-paths' && Array.isArray(value)) {
    nextValue = dedupePaths(value) as Settings[K];
  } else if ((key === 'extract-path' || key === 'extract-path-manual') && typeof value === 'string') {
    nextValue = normalizePath(value) as Settings[K];
  }
  const desktop = isDesktop();
  if (desktop || key !== 'workshop-paths') settings[key] = nextValue;
  if (key === 'extract-filter-mode') settings['only-images'] = nextValue === 'media';

  if (!desktop) {
    try {
      if (key === 'workshop-paths') {
        writeBrowserSettings({ [key]: nextValue });
        settings[key] = nextValue;
      } else {
        localStorage.setItem('repkg-' + key, encodeBrowserSetting(nextValue));
        if (key === 'extract-filter-mode') localStorage.setItem('repkg-only-images', String(settings['only-images']));
      }
      loaded = true;
      return true;
    } catch (error) {
      reportSaveFailure(error);
      return false;
    }
  }

  edits[key] = nextValue;
  if (key === 'extract-filter-mode') edits['only-images'] = settings['only-images'];
  if (key === 'custom-background') {
    replacedBackground = true;
    backgroundPatch = {};
  }
  return scheduleDesktopWrite();
}

function isValidBackground(value: unknown) {
  if (value === null) return true;
  if (!value || typeof value !== 'object' || Array.isArray(value)) return false;
  const data = value as Record<string, unknown>;
  if ('soundEnabled' in data && typeof data.soundEnabled !== 'boolean') return false;
  if ('volume' in data && (typeof data.volume !== 'number' || !Number.isFinite(data.volume))) return false;
  if ('enabled' in data && typeof data.enabled !== 'boolean') return false;
  if ('opacity' in data && (typeof data.opacity !== 'number' || !Number.isFinite(data.opacity))) return false;
  if ('isLocalFile' in data && typeof data.isLocalFile !== 'boolean') return false;
  if ('type' in data && data.type !== null && data.type !== 'image' && data.type !== 'video' && data.type !== 'scene' && data.type !== 'web') return false;
  if (data.type === 'scene' && (data.isLocalFile !== true || typeof data.filePath !== 'string' || !/\.m?pkg$/i.test(data.filePath))) return false;
  if (data.type === 'web' && (data.isLocalFile !== true || typeof data.filePath !== 'string' || !/\.html?$/i.test(data.filePath))) return false;
  if ('scenePauseOnBlur' in data && typeof data.scenePauseOnBlur !== 'boolean') return false;
  if ('sceneQuality' in data && !isSceneQualityPreset(data.sceneQuality)) return false;
  if ('url' in data && data.url !== null && !parseBackgroundUrl(data.url)) return false;
  for (const field of ['fileName', 'fileType', 'filePath', 'wallpaperName'] as const) {
    if (field in data && data[field] !== null && typeof data[field] !== 'string') return false;
  }
  if ('fileSize' in data && data.fileSize !== null
    && (typeof data.fileSize !== 'number' || !Number.isSafeInteger(data.fileSize) || data.fileSize < 0)) {
    return false;
  }
  return true;
}

function validateImportedSetting(key: keyof Settings, value: unknown) {
  if (key === 'custom-background') return isValidBackground(value);
  if (key === 'workshop-paths') return Array.isArray(value) && value.every(item => typeof item === 'string');
  if (key === 'language') return isLanguage(value);
  if (key === 'extract-filter-mode') return isExtractFilterMode(value);
  if (key === 'library-sort-by') return isLibrarySortKey(value);
  if (key === 'library-sort-order') return isLibrarySortOrder(value);
  if (key === 'glass-strength') return isGlassStrength(value);
  if (key === 'window-backdrop') return isWindowBackdrop(value);
  if (key === 'theme') {
    return value === 'light' || value === 'claude-light' || value === 'dark' || value === 'claude-dark' || value === 'system';
  }
  if (typeof defaults[key] === 'boolean') return typeof value === 'boolean' || value === 'true' || value === 'false';
  return typeof value === 'string';
}

export async function importLegacySettings(file: File) {
  const stored = JSON.parse(await file.text());
  if (!stored || typeof stored !== 'object' || Array.isArray(stored)) throw new Error(file.name);
  const hasLegacyWorkshopPath = Object.hasOwn(stored, 'workshop-path');
  if (hasLegacyWorkshopPath && typeof stored['workshop-path'] !== 'string') {
    throw new Error('Invalid setting: workshop-path');
  }
  const keys = (Object.keys(defaults) as (keyof Settings)[]).filter(key => Object.hasOwn(stored, key));
  if (!keys.length && !hasLegacyWorkshopPath) throw new Error(file.name);
  for (const key of keys) {
    if (!validateImportedSetting(key, stored[key])) throw new Error(`Invalid setting: ${key}`);
  }
  const parsed = parseSettings(stored);
  if (hasLegacyWorkshopPath && !keys.includes('workshop-paths')) keys.push('workshop-paths');
  if (loaded === undefined) await initializeSettings();
  if (keys.includes('only-images') && !keys.includes('extract-filter-mode')) keys.push('extract-filter-mode');
  const saves = keys.filter(key => key !== 'only-images').map(key => saveSetting(key, parsed[key]));
  if (keys.includes('custom-background')) backgroundImported.value++;
  return (await Promise.all(saves)).every(Boolean);
}

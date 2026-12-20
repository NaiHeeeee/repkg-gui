import { ref, shallowRef } from 'vue';
import { t } from '../i18n';
import { call, convertFileSrc, isDesktop } from './desktop';
import type { WorkshopPathError } from './desktop';
import { bumpWorkshopPathRevision, getWorkshopPathRevision, initializeSettings, saveSetting, settings } from './settings';

export interface Wallpaper {
  key: string;
  id: string;
  name: string;
  image?: string;
  path?: string;
  previewKey?: string;
  workshopId?: string;
  contentRating?: string;
  modifiedDate?: string | null;
  type?: string;
  tags?: string[];
  pkgSize?: number | null;
  sizeBytes?: number | null;
  author?: string | null;
  category?: string | null;
  description?: string | null;
  file?: string | null;
  version?: string | null;
}

export function normalizePath(value: string): string {
  const trimmed = value.trim();
  if (!trimmed) return '';
  const unc = trimmed.startsWith('\\\\') || trimmed.startsWith('//');
  const slashFixed = trimmed.replaceAll('/', '\\').replace(/\\{2,}/g, '\\');
  const restored = unc ? '\\' + slashFixed : slashFixed;
  return /^[a-zA-Z]:\\$/.test(restored) ? restored : restored.replace(/\\+$/, '');
}

export function joinPath(base: string, ...parts: string[]): string {
  let result = normalizePath(base);
  for (const part of parts) {
    const clean = part.replace(/^[/\\]+|[/\\]+$/g, '').replaceAll('/', '\\');
    if (!clean) continue;
    result = !result ? clean : result.endsWith('\\') ? result + clean : result + '\\' + clean;
  }
  return result;
}

function pathKey(normalized: string): string {
  return normalized.toLowerCase();
}

export function dedupePaths(paths: readonly string[]): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const raw of paths) {
    const clean = normalizePath(raw);
    if (!clean) continue;
    const key = pathKey(clean);
    if (seen.has(key)) continue;
    seen.add(key);
    result.push(clean);
  }
  return result;
}

const workshopSuffix = 'steamapps\\workshop\\content\\431960';
const defaultWorkshopPath = joinPath('C:\\Program Files (x86)\\Steam', workshopSuffix);
const emptyPreview = 'https://placehold.co/600x400/6B7280/FFFFFF?text=No+Preview';
const sampleWallpapers: Wallpaper[] = [
  { key: '1', id: '1', name: 'Cyberpunk Cityscape', type: 'scene', image: 'https://placehold.co/600x400/000000/FFFFFF?text=Cyberpunk' },
  { key: '2', id: '2', name: 'Peaceful Lake', type: 'scene', image: 'https://placehold.co/600x400/3B82F6/FFFFFF?text=Lake' },
  { key: '3', id: '3', name: 'Anime Girl Reading', type: 'scene', image: 'https://placehold.co/600x400/EC4899/FFFFFF?text=Anime' }
];

export const wallpapers = shallowRef<Wallpaper[]>([]);
export const status = ref<'loading' | 'ready' | 'error'>('loading');
export const loadError = ref('');
export const scanErrors = shallowRef<WorkshopPathError[]>([]);
export const savingWorkshopPaths = ref(false);
export const myProjectPaths = shallowRef<string[]>([]);
let loadVersion = 0;

const exists = (path: string) => call('check_file_exists', { path });

export function steamappsFromPath(path: string) {
  const normalized = normalizePath(path);
  return /^(.*?\\)?steamapps(?=\\|$)/i.exec(normalized)?.[0];
}

export async function completeWorkshopPath(base: string) {
  const normalized = normalizePath(base);
  if (!normalized) return '';
  if (!isDesktop() || /(?:^|\\)workshop\\content\\431960$/i.test(normalized)) return normalized;

  const steamapps = steamappsFromPath(normalized);
  if (steamapps) {
    const tail = normalized.slice(steamapps.length).toLowerCase();
    if (tail === '' || tail === '\\workshop' || tail === '\\workshop\\content') {
      const workshop = joinPath(steamapps, 'workshop\\content\\431960');
      return await exists(workshop).catch(() => false) ? workshop : normalized;
    }
    return normalized;
  }
  const candidates = dedupePaths([
    ...['', 'SteamLibrary', 'steamapps\\common\\SteamLibrary', 'Program Files (x86)\\Steam', 'Program Files\\Steam', 'Steam']
      .map(prefix => joinPath(normalized, prefix, workshopSuffix)),
    joinPath(normalized, 'workshop\\content\\431960'),
    joinPath(normalized, 'common\\SteamLibrary\\workshop\\content\\431960')
  ]);
  for (const path of candidates) {
    if (await exists(path).catch(() => false)) return path;
  }
  return normalized;
}

export async function discoverWorkshopPaths(candidates: readonly string[] = []): Promise<string[]> {
  if (!isDesktop()) return [defaultWorkshopPath];
  const found = await call('discover_workshop_paths', { candidates: dedupePaths(candidates) }).catch(() => []);
  return dedupePaths(found);
}

export async function saveWorkshopPaths(paths: string[]) {
  if (savingWorkshopPaths.value) return false;
  const revision = bumpWorkshopPathRevision();
  savingWorkshopPaths.value = true;
  let saved: boolean;
  try {
    const completed = await Promise.all(paths.map(completeWorkshopPath));
    if (revision !== getWorkshopPathRevision()) return false;
    saved = await saveSetting('workshop-paths', completed);
  } finally {
    savingWorkshopPaths.value = false;
  }
  if (saved) void loadWallpapers();
  return saved;
}

const previews = new WeakMap<Wallpaper, Promise<{ url: string; video: boolean }>>();

export function loadWallpaperPreview(wallpaper: Wallpaper) {
  const cached = previews.get(wallpaper);
  if (cached) return cached;
  const key = wallpaper.previewKey;
  const fallback = { url: wallpaper.image ?? emptyPreview, video: false };
  const preview = key ? call('resolve_workshop_preview', { key }).then(video =>
    video === null ? fallback : { url: convertFileSrc(key, 'workshop-preview'), video }
  ).catch(() => fallback) : Promise.resolve(fallback);
  previews.set(wallpaper, preview);
  return preview;
}

export async function loadWallpapers() {
  const version = ++loadVersion;
  const pathRevision = getWorkshopPathRevision();
  const canSavePaths = !savingWorkshopPaths.value;
  status.value = 'loading';
  loadError.value = '';
  scanErrors.value = [];
  const errors: WorkshopPathError[] = [];
  try {
    const desktop = isDesktop();
    let entries: Wallpaper[] = desktop ? [] : sampleWallpapers;
    if (desktop) {
      await initializeSettings();
      if (version !== loadVersion) return;
      const configured = settings['workshop-paths'];
      const paths = configured.length
        ? dedupePaths(await Promise.all(configured.map(completeWorkshopPath)))
        : await discoverWorkshopPaths();
      if (version !== loadVersion) return;
      let listing = paths.length ? await call('read_workshop_directories', { paths }) : undefined;
      if (version !== loadVersion) return;
      if (listing) {
        errors.push(...listing.errors);
        if (!listing.folders.length && errors.length && configured.length) {
          const discovered = await discoverWorkshopPaths(configured);
          if (version !== loadVersion) return;
          const tried = new Set(paths.map(pathKey));
          const fallbackPaths = discovered.filter(path => !tried.has(pathKey(path)));
          if (fallbackPaths.length) {
            listing = await call('read_workshop_directories', { paths: fallbackPaths });
            if (version !== loadVersion) return;
            errors.push(...listing.errors);
          }
        }
      }
      if (version !== loadVersion) return;
      const changed = paths.length !== configured.length || paths.some((path, i) => path !== configured[i]);
      if (listing && !errors.length && changed && canSavePaths && pathRevision === getWorkshopPathRevision()) {
        void saveSetting('workshop-paths', paths, 'automatic');
      }
      myProjectPaths.value = dedupePaths(listing?.myProjectPaths ?? []);
      const { generation, folders } = listing ?? { generation: 0, folders: [] };
      entries = folders.map(({ key, name: id, path, modified, project, workshopId, pkgSize, sizeBytes }, index) => ({
        key,
        id,
        name: typeof project?.title === 'string' && project.title ? project.title : t('wallpapers.untitled', { id }),
        path: normalizePath(path),
        previewKey: generation + '-' + index,
        workshopId: workshopId ?? undefined,
        contentRating: typeof project?.contentrating === 'string' ? project.contentrating : undefined,
        modifiedDate: modified,
        type: typeof project?.type === 'string' ? project.type.toLowerCase() : pkgSize != null ? 'scene' : undefined,
        author: project?.author, category: project?.category, description: project?.description, file: project?.file, version: project?.version,
        tags: Array.isArray(project?.tags) ? project.tags.filter((tag): tag is string => typeof tag === 'string') : [],
        pkgSize, sizeBytes
      }));
    }
    if (version === loadVersion) {
      wallpapers.value = entries.filter(item => !['asset', 'assets'].includes(item.type ?? ''));
      scanErrors.value = errors;
      status.value = !entries.length && errors.length ? 'error' : 'ready';
    }
  } catch (error) {
    if (version === loadVersion) {
      loadError.value = error instanceof Error ? error.message : String(error);
      scanErrors.value = errors;
      status.value = 'error';
    }
  }
}


const authors = new Map<string, Promise<string | null>>();
export function loadWallpaperAuthor(wallpaper: Wallpaper): Promise<string | null> {
  if (wallpaper.author?.trim()) return Promise.resolve(wallpaper.author.trim());
  const id = wallpaper.workshopId;
  if (!id || !isDesktop()) return Promise.resolve(null);
  const previous = authors.get(id);
  if (previous) return previous;
  const request = call('resolve_workshop_author', { id }).catch(() => null).then(name => {
    if (!name) authors.delete(id);
    return name;
  });
  authors.set(id, request);
  return request;
}

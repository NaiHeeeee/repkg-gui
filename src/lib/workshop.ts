import { ref, shallowRef } from 'vue';
import { t } from '../i18n';
import { call, convertFileSrc, isDesktop } from './desktop';
import { saveSetting, settings } from './settings';

export interface Wallpaper {
  id: string;
  name: string;
  image?: string;
  path?: string;
  previewKey?: string;
  workshopId?: string;
  contentRating?: string;
  modifiedDate?: string | null;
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

export function dedupePaths(paths: readonly string[]): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const raw of paths) {
    const clean = normalizePath(raw);
    if (!clean) continue;
    const key = clean.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    result.push(clean);
  }
  return result;
}

const workshopSuffix = 'steamapps\\workshop\\content\\431960';
const defaultPaths = [
  'C:\\Program Files (x86)\\Steam',
  'D:\\Steam', 'D:\\SteamLibrary',
  'E:\\Steam', 'E:\\SteamLibrary',
  'F:\\Steam', 'F:\\SteamLibrary'
].map(path => joinPath(path, workshopSuffix));

export const defaultWorkshopPath = defaultPaths[0];
const emptyPreview = 'https://placehold.co/600x400/6B7280/FFFFFF?text=No+Preview';
const sampleWallpapers: Wallpaper[] = [
  { id: '1', name: 'Cyberpunk Cityscape', image: 'https://placehold.co/600x400/000000/FFFFFF?text=Cyberpunk' },
  { id: '2', name: 'Peaceful Lake', image: 'https://placehold.co/600x400/3B82F6/FFFFFF?text=Lake' },
  { id: '3', name: 'Anime Girl Reading', image: 'https://placehold.co/600x400/EC4899/FFFFFF?text=Anime' }
];

export const wallpapers = shallowRef<Wallpaper[]>([]);
export const status = ref<'loading' | 'ready' | 'error'>('loading');
export const loadError = ref('');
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
  const candidates = dedupePaths([
    ...(steamapps ? [joinPath(normalized, 'workshop\\content\\431960'), joinPath(steamapps, 'workshop\\content\\431960')] : []),
    ...['', 'SteamLibrary', 'steamapps\\common\\SteamLibrary', 'Program Files (x86)\\Steam', 'Program Files\\Steam', 'Steam']
      .map(prefix => joinPath(normalized, prefix, workshopSuffix)),
    joinPath(normalized, 'workshop\\content\\431960'),
    joinPath(steamapps ?? normalized, 'common\\SteamLibrary\\workshop\\content\\431960')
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

function workshopIdFromUrl(url: unknown) {
  if (typeof url !== 'string') return;
  const steam = /^steam:\/\/url\/CommunityFilePage\/(\d+)\/?$/i.exec(url.trim());
  const web = /^https?:\/\/steamcommunity\.com\/sharedfiles\/filedetails\/?\?(?:[^#]*&)?id=(\d+)(?:[&#]|$)/i.exec(url.trim());
  return steam?.[1] ?? web?.[1];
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
  status.value = 'loading';
  try {
    const desktop = isDesktop();
    let entries: Wallpaper[] = desktop ? [] : sampleWallpapers;
    if (desktop) {
      const configured = settings['workshop-paths'].length
        ? settings['workshop-paths']
        : (settings['workshop-path'] ? [settings['workshop-path']] : []);
      let scanPaths: string[] = [];
      if (configured.length) {
        const completed = await Promise.all(configured.map(completeWorkshopPath));
        if (version !== loadVersion) return;
        scanPaths = dedupePaths(completed);
        const changed = scanPaths.length !== configured.length || scanPaths.some((p, i) => p !== configured[i]);
        if (changed) void saveSetting('workshop-paths', scanPaths, 'automatic');
      } else {
        const discovered = await discoverWorkshopPaths();
        if (version !== loadVersion) return;
        if (discovered.length) {
          scanPaths = discovered;
          void saveSetting('workshop-paths', discovered, 'automatic');
        } else {
          scanPaths = defaultPaths;
        }
      }

      const listing = await call('read_workshop_directories', { paths: scanPaths }).catch(() => null);
      if (version !== loadVersion) return;
      if (listing) {
        entries = listing.folders.map(({ name: id, path, modified, project }, index) => ({
          id,
          name: typeof project?.title === 'string' && project.title ? project.title : t('wallpapers.untitled', { id }),
          path: normalizePath(path),
          previewKey: listing.generation + '-' + index,
          workshopId: /^\d+$/.test(id) ? id : workshopIdFromUrl(project?.workshopurl),
          contentRating: typeof project?.contentrating === 'string' ? project.contentrating : undefined,
          modifiedDate: modified
        }));
      }
    }
    if (version === loadVersion) {
      wallpapers.value = entries;
      status.value = 'ready';
    }
  } catch (error) {
    if (version === loadVersion) {
      loadError.value = error instanceof Error ? error.message : String(error);
      status.value = 'error';
    }
  }
}

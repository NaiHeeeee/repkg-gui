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

const workshopSuffix = 'steamapps/workshop/content/431960';
const defaultPaths = [
  'C:/Program Files (x86)/Steam',
  'D:/Steam', 'D:/SteamLibrary',
  'E:/Steam', 'E:/SteamLibrary',
  'F:/Steam', 'F:/SteamLibrary'
].map(path => path + '/' + workshopSuffix);

export const defaultWorkshopPath = defaultPaths[0].replaceAll('/', '\\');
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
  return /^(.*?[\\/])?steamapps(?=[\\/]|$)/i.exec(path)?.[0];
}

export async function completeWorkshopPath(base: string) {
  const normalized = base.replaceAll('\\', '/').replace(/\/$/, '');
  if (!isDesktop() || /(?:^|\/)workshop\/content\/431960$/i.test(normalized)) return base;

  const steamapps = steamappsFromPath(normalized);
  const candidates = [
    ...(steamapps ? [normalized + '/workshop/content/431960', steamapps + '/workshop/content/431960'] : []),
    ...['', '/SteamLibrary', '/steamapps/common/SteamLibrary', '/Program Files (x86)/Steam', '/Program Files/Steam', '/Steam']
      .map(prefix => normalized + prefix + '/' + workshopSuffix),
    normalized + '/workshop/content/431960',
    (steamapps ?? normalized) + '/common/SteamLibrary/workshop/content/431960'
  ];
  for (const path of new Set(candidates)) {
    if (await exists(path).catch(() => false)) return path;
  }
  return base;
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
      const configured = settings['workshop-path'];
      const custom = configured ? await completeWorkshopPath(configured) : '';
      for (const path of new Set([custom, ...defaultPaths])) {
        if (version !== loadVersion) return;
        if (!path) continue;
        const listing = await call('read_workshop_directory', { path }).catch(() => null);
        if (version !== loadVersion) return;
        if (!listing) continue;
        if (path === custom && custom !== configured && settings['workshop-path'] === configured) {
          void saveSetting('workshop-path', custom, 'automatic');
        }
        entries = listing.folders.map(({ name: id, modified, project }, index) => ({
          id,
          name: typeof project?.title === 'string' && project.title ? project.title : t('wallpapers.untitled', { id }),
          path: path + '/' + id,
          previewKey: listing.generation + '-' + index,
          workshopId: /^\d+$/.test(id) ? id : workshopIdFromUrl(project?.workshopurl),
          contentRating: typeof project?.contentrating === 'string' ? project.contentrating : undefined,
          modifiedDate: modified
        }));
        break;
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

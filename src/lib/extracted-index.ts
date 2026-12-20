import { shallowRef } from 'vue';
import { call, isDesktop, type ExtractedIndex } from './desktop';
import type { Wallpaper } from './workshop';

const index = shallowRef<ExtractedIndex>({});
let revision = 0;
let pendingRefresh: Promise<void> | undefined;

export function extractedPath(wallpaper?: Wallpaper) {
  return wallpaper && index.value[wallpaper.key]?.outputPath;
}

export function refreshExtractedIndex(): Promise<void> {
  if (!isDesktop()) return Promise.resolve();
  if (pendingRefresh) return pendingRefresh;
  const request = ++revision;
  pendingRefresh = call('read_extracted_index').then(entries => {
    if (revision === request) index.value = entries;
  }).catch(() => {
    if (revision === request) index.value = {};
  }).finally(() => {
    pendingRefresh = undefined;
  });
  return pendingRefresh;
}

export async function recordExtractedWallpaper(wallpaper: Wallpaper, outputPath: string) {
  const request = ++revision;
  const entries = await call('record_extracted_wallpaper', {
    key: wallpaper.key, name: wallpaper.name, sourcePath: wallpaper.path,
    outputPath, pkgSize: wallpaper.pkgSize ?? null,
  });
  if (revision === request) index.value = entries;
  else {
    await pendingRefresh;
    await refreshExtractedIndex();
  }
}

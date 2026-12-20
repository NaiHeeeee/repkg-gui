import type { Wallpaper } from './workshop';

export const wallpaperTypes = ['all', 'scene', 'video', 'web'] as const;
export type WallpaperType = typeof wallpaperTypes[number];

export function filterWallpapers(items: readonly Wallpaper[], search: string, type: WallpaperType, ratings: readonly string[]) {
  const term = search.trim().toLowerCase();
  return items.filter(wallpaper => {
    const matchesSearch = [wallpaper.name, wallpaper.id, wallpaper.workshopId, wallpaper.author, wallpaper.category, ...(wallpaper.tags ?? [])]
      .some(value => value?.toLowerCase().includes(term));
    return matchesSearch &&
      (type === 'all' || (wallpaper.type?.toLowerCase() ?? (wallpaper.pkgSize != null ? 'scene' : undefined)) === type) &&
      (!ratings.length || ratings.length === 3 || ratings.includes(wallpaper.contentRating?.toLowerCase() ?? ''));
  });
}

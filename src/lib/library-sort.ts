export const librarySortKeys = ['date', 'name', 'size'] as const;
export type LibrarySortKey = typeof librarySortKeys[number];

export const librarySortOrders = ['asc', 'desc'] as const;
export type LibrarySortOrder = typeof librarySortOrders[number];

export interface SortableWallpaper {
  key: string;
  id: string;
  name: string;
  modifiedDate?: string | null;
  pkgSize?: number | null;
  sizeBytes?: number | null;
}

export function isLibrarySortKey(value: unknown): value is LibrarySortKey {
  return librarySortKeys.some(key => key === value);
}

export function isLibrarySortOrder(value: unknown): value is LibrarySortOrder {
  return librarySortOrders.some(order => order === value);
}

export function defaultSortOrder(key: LibrarySortKey): LibrarySortOrder {
  return key === 'name' ? 'asc' : 'desc';
}

export function nextSortState(
  currentKey: LibrarySortKey,
  currentOrder: LibrarySortOrder,
  targetKey: LibrarySortKey,
): { key: LibrarySortKey; order: LibrarySortOrder } {
  if (currentKey === targetKey) {
    return { key: targetKey, order: currentOrder === 'asc' ? 'desc' : 'asc' };
  }
  return { key: targetKey, order: defaultSortOrder(targetKey) };
}

const collatorCache = new Map<string, Intl.Collator>();

function getNaturalCollator(locale: string): Intl.Collator {
  const normalized = locale === 'zh-CN' ? 'zh-CN-u-co-pinyin' : (locale || 'en-US');
  let collator = collatorCache.get(normalized);
  if (!collator) {
    collator = new Intl.Collator(normalized, { numeric: true, sensitivity: 'base' });
    collatorCache.set(normalized, collator);
  }
  return collator;
}

function compareStableId(a: SortableWallpaper, b: SortableWallpaper, collator: Intl.Collator): number {
  const byId = collator.compare(a.id, b.id);
  if (byId !== 0) return byId;
  return a.key < b.key ? -1 : a.key > b.key ? 1 : 0;
}

export function sortWallpapers<T extends SortableWallpaper>(
  items: readonly T[],
  key: LibrarySortKey,
  order: LibrarySortOrder,
  locale: string,
): T[] {
  const collator = getNaturalCollator(locale);
  const direction = order === 'asc' ? 1 : -1;

  return [...items].sort((a, b) => {
    if (key === 'name') {
      const byName = collator.compare(a.name, b.name);
      if (byName !== 0) return direction * byName;
      return compareStableId(a, b, collator);
    }

    const aTime = key === 'size' ? (a.sizeBytes ?? a.pkgSize ?? NaN) : Date.parse(a.modifiedDate ?? '');
    const bTime = key === 'size' ? (b.sizeBytes ?? b.pkgSize ?? NaN) : Date.parse(b.modifiedDate ?? '');
    const aValid = Number.isFinite(aTime);
    const bValid = Number.isFinite(bTime);
    if (aValid !== bValid) return aValid ? -1 : 1;
    if (aValid && bValid && aTime !== bTime) {
      return direction * (aTime - bTime);
    }
    const byName = collator.compare(a.name, b.name);
    if (byName !== 0) return byName;
    return compareStableId(a, b, collator);
  });
}

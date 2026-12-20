import { shallowRef } from 'vue';

interface CollectionEntry { favorite?: boolean; group?: string; recent?: number }
type CollectionIndex = Record<string, CollectionEntry>;
const storageKey = 'repkg-library-collections-v1';
function restore(): CollectionIndex {
  try {
    const raw = JSON.parse(localStorage.getItem(storageKey) ?? '{}');
    return raw && typeof raw === 'object' && !Array.isArray(raw) ? raw : {};
  } catch { return {}; }
}
export const collections = shallowRef<CollectionIndex>(restore());

function update(key: string, entry: CollectionEntry) {
  collections.value = { ...collections.value, [key]: { ...collections.value[key], ...entry } };
  try { localStorage.setItem(storageKey, JSON.stringify(collections.value)); } catch { /* Keep the session usable. */ }
}
export function toggleFavorite(key: string) { update(key, { favorite: !collections.value[key]?.favorite }); }
export function setCollectionGroup(key: string, group: string) { update(key, { group: group.trim().slice(0, 80) }); }
export function recordRecent(key: string) { update(key, { recent: Date.now() }); }
export function matchesCollection(key: string, filter: string) {
  const item = collections.value[key];
  if (filter === 'favorite') return item?.favorite === true;
  if (filter === 'recent') return !!item?.recent;
  if (filter.startsWith('group:')) return item?.group === filter.slice(6);
  return true;
}

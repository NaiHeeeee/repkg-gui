import { nextTick, ref, shallowRef } from 'vue';
import type { Wallpaper } from './workshop';

export interface CardSelection {
  wallpaper: Wallpaper;
  anchor: HTMLElement;
}

export const selected = shallowRef<Wallpaper>();
export const detailsAnchor = shallowRef<HTMLElement>();
export const drawerOpen = ref(false);

export function showDetails({ wallpaper, anchor }: CardSelection) {
  selected.value = wallpaper;
  detailsAnchor.value = anchor;
  drawerOpen.value = true;
}

export function closeDetails() {
  if (!drawerOpen.value) return;
  drawerOpen.value = false;
  void nextTick(() => {
    if (!drawerOpen.value) detailsAnchor.value?.focus({ preventScroll: true });
  });
}


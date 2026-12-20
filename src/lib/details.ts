import { nextTick, ref, shallowRef } from 'vue';
import type { Wallpaper } from './workshop';

export interface CardSelection {
  wallpaper: Wallpaper;
  anchor: HTMLElement;
}

export const selected = shallowRef<Wallpaper>();
export const detailsAnchor = shallowRef<HTMLElement>();
export const drawerOpen = ref(false);

export function fitDetailsPanel(anchorTop: number, contentHeight: number, topLimit: number, bottomLimit: number) {
  const height = Math.min(contentHeight, Math.max(0, bottomLimit - topLimit));
  return { height, top: Math.max(topLimit, Math.min(anchorTop, bottomLimit - height)) };
}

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


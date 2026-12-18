import { computed, ref, watch } from 'vue';
import type { Ref } from 'vue';
import { call, isDesktop } from './desktop';
import { settings } from './settings';

export type WallpaperState = 'loading' | 'visible' | 'inactive';

export function useWindowBackdrop(dark: Ref<boolean>) {
  // Settings can arrive before the saved file resolves or the first frame decodes.
  const wallpaperState = ref<WallpaperState>('loading');
  const wallpaperVisible = computed(() => wallpaperState.value === 'visible');
  const unsupported = ref(false);
  const mode = computed(() => settings['glass-effect'] && wallpaperState.value === 'inactive'
    ? settings['window-backdrop'] : 'none');

  watch([mode, dark], async ([backdrop, dark], _, onCleanup) => {
    const root = document.documentElement;
    if (backdrop === 'none') root.classList.remove('native-backdrop');
    if (!isDesktop()) return;

    let stale = false;
    onCleanup(() => { stale = true; });
    const status = await call('set_window_backdrop', { backdrop, dark }).catch(() => 'unsupported');
    if (stale) return;
    unsupported.value = status === 'unsupported';
    root.classList.toggle('native-backdrop', backdrop !== 'none' && status === 'active');
  }, { immediate: true });

  return { unsupported, wallpaperState, wallpaperVisible };
}

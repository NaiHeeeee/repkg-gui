import { computed, onScopeDispose, ref, watch } from 'vue';
import type { Ref } from 'vue';
import { call, isDesktop } from './desktop';
import { settings } from './settings';

export type WallpaperState = 'loading' | 'visible' | 'inactive';

// Windows' app-theme preference is independent of a WebView's preferred color scheme.
export function useSystemTheme() {
  const media = matchMedia('(prefers-color-scheme: dark)');
  const systemDark = ref(media.matches);
  let request = 0;
  let timer: number | undefined;

  async function refresh() {
    if (settings.theme !== 'system') return;
    const current = ++request;
    const native = isDesktop() ? await call('get_system_theme_dark').catch(() => null) : null;
    if (current === request && settings.theme === 'system') systemDark.value = native ?? media.matches;
  }

  function sync() {
    window.clearInterval(timer);
    request++;
    if (settings.theme !== 'system') return;
    void refresh();
    if (isDesktop()) timer = window.setInterval(refresh, 1000);
  }

  media.addEventListener('change', refresh);
  window.addEventListener('focus', refresh);
  watch(() => settings.theme, sync, { immediate: true });
  onScopeDispose(() => {
    request++;
    window.clearInterval(timer);
    window.removeEventListener('focus', refresh);
    media.removeEventListener('change', refresh);
  });
  return computed(() => settings.theme === 'dark' || (settings.theme === 'system' && systemDark.value));
}

export function useWindowBackdrop(dark: Ref<boolean>) {
  // Settings can arrive before the saved file resolves or the first frame decodes.
  const wallpaperState = ref<WallpaperState>('loading');
  const wallpaperVisible = computed(() => wallpaperState.value === 'visible');
  const unsupported = ref(false);
  const mode = computed(() => settings['glass-effect'] && wallpaperState.value === 'inactive'
    ? settings['window-backdrop'] : 'none');

  watch([mode, dark, () => settings.theme], async ([backdrop, dark, theme], _, onCleanup) => {
    const root = document.documentElement;
    if (backdrop === 'none') root.classList.remove('native-backdrop');
    if (!isDesktop()) return;

    let stale = false;
    onCleanup(() => { stale = true; });
    const status = await call('set_window_backdrop', { backdrop, dark, followSystem: theme === 'system' }).catch(() => 'unsupported');
    if (stale) return;
    unsupported.value = status === 'unsupported';
    root.classList.toggle('native-backdrop', backdrop !== 'none' && status === 'active');
  }, { immediate: true });

  return { unsupported, wallpaperState, wallpaperVisible };
}

<template>
  <header id="titlebar"
      class="flex items-center justify-between drag-region fixed top-0 left-0 right-0 z-50">
      <div class="flex items-center justify-center">
          <span class="titlebar-label text-xs font-medium">RePKG-GUI</span>
      </div>
      <div class="mr-2 flex items-center space-x-1 no-drag">
          <button id="wallpaper-mode-btn" type="button" @click="setWallpaperMode(true)" :title="t('window.wallpaper_mode')"
              :aria-label="t('window.wallpaper_mode')" aria-keyshortcuts="F11"
              class="w-8 h-6 flex items-center justify-center hover:bg-[var(--bg-tertiary)] rounded text-[var(--text-secondary)] transition-colors">
              <svg class="w-3 h-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="M9 3H3v6m12-6h6v6M3 15v6h6m12-6v6h-6"/>
              </svg>
          </button>
          <button id="minimize-btn" @click="windowAction('minimize')" :title="t('window.minimize')" :aria-label="t('window.minimize')"
              class="w-8 h-6 flex items-center justify-center hover:bg-[var(--bg-tertiary)] rounded text-[var(--text-secondary)] transition-colors">
              <svg class="w-3 h-3" viewBox="0 0 1024 1024" xmlns="http://www.w3.org/2000/svg">
                  <path
                      d="M853.333333 469.333333H170.666667a42.666667 42.666667 0 0 1 0-85.333333h682.666666a42.666667 42.666667 0 0 1 0 85.333333z"
                      fill="currentColor"></path>
              </svg>
          </button>
          <button id="maximize-btn" @click="windowAction('maximize')" :title="t(maximized ? 'window.restore' : 'window.maximize')" :aria-label="t(maximized ? 'window.restore' : 'window.maximize')"
              class="w-8 h-6 flex items-center justify-center hover:bg-[var(--bg-tertiary)] rounded text-[var(--text-secondary)] transition-colors">
              <svg class="w-3 h-3" viewBox="0 0 1024 1024" xmlns="http://www.w3.org/2000/svg">
                  <path :d="maximized ? restoreIcon : maximizeIcon"
                      fill="currentColor"></path>
              </svg>
          </button>
          <button id="close-btn" @click="windowAction('close')" :title="t('window.close')" :aria-label="t('window.close')"
              class="w-8 h-6 flex items-center justify-center hover:bg-[var(--danger-bg)] hover:text-[var(--danger-text-on-bg)] rounded text-[var(--text-secondary)] transition-colors">
              <svg class="w-3 h-3" viewBox="0 0 1024 1024" xmlns="http://www.w3.org/2000/svg">
                  <path
                      d="M481.834667 512L155.584 185.749333a21.333333 21.333333 0 0 1 30.165333-30.165333L512 481.834667 838.250667 155.584a21.333333 21.333333 0 0 1 30.165333 30.165333L542.165333 512l326.250667 326.250667a21.333333 21.333333 0 0 1-30.165333 30.165333L512 542.165333 185.749333 868.416a21.333333 21.333333 0 1 1-30.165333-30.165333L481.834667 512z"
                      fill="currentColor"></path>
              </svg>
          </button>
      </div>
  </header>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue';
import { getCurrentWindow } from '@tauri-apps/api/window';
import { t } from '../i18n';
import { call, isDesktop } from '../lib/desktop';
import { extracting, importing, manualExtracting } from '../lib/extraction';
import { notify } from '../lib/notifications';
import { closeUnsavedPrompt, flushSettings } from '../lib/settings';

const maximized = ref(false);
let closeListener: Promise<() => void> | undefined;
let closing = false;
let allowClose = false;
const restoreIcon = 'M597.333333 395.861333V192a21.333333 21.333333 0 0 0-42.666666 0v256a21.333333 21.333333 0 0 0 21.333333 21.333333h256a21.333333 21.333333 0 0 0 0-42.666666h-205.12L890.24 163.306667a21.333333 21.333333 0 0 0-30.165333-30.165334L597.333333 395.861333z m-170.666666 232.277334V832a21.333333 21.333333 0 0 0 42.666666 0V576a21.333333 21.333333 0 0 0-21.333333-21.333333H192a21.333333 21.333333 0 0 0 0 42.666666h205.12L133.76 860.693333a21.333333 21.333333 0 0 0 30.165333 30.165334L426.666667 628.138667z';
const maximizeIcon = 'M170.666667 822.528V618.666667a21.333333 21.333333 0 0 0-42.666667 0v256a21.333333 21.333333 0 0 0 21.333333 21.333333h256a21.333333 21.333333 0 0 0 0-42.666667H200.213333L463.573333 589.973333a21.333333 21.333333 0 0 0-30.165333-30.165333L170.666667 822.528zM853.333333 201.472L590.592 464.192a21.333333 21.333333 0 1 1-30.165333-30.165333L823.786667 170.666667H618.666667a21.333333 21.333333 0 0 1 0-42.666667h256a21.333333 21.333333 0 0 1 21.333333 21.333333v256a21.333333 21.333333 0 0 1-42.666667 0V201.472z';

let presenting = false;
let switching = false;

function showWallpaper(active: boolean) {
  presenting = active;
  document.documentElement.classList.toggle('wallpaper-mode', active);
}

async function setWallpaperMode(active: boolean) {
  if (switching || active === presenting) return;
  const root = document.documentElement;
  if (active && !root.classList.contains('wallpaper-visible')) {
    void notify(t('window.no_background'));
    return;
  }
  switching = true;
  try {
    if (isDesktop()) await getCurrentWindow().setFullscreen(active);
    else if (active) await root.requestFullscreen();
    else if (document.fullscreenElement) await document.exitFullscreen();
    showWallpaper(active);
  } catch {
    showWallpaper(false);
    void notify(t('window.fullscreen_failed'));
  } finally {
    switching = false;
  }
}

function wallpaperKey(event: KeyboardEvent) {
  if (event.key !== 'F11' && !(presenting && event.key === 'Escape')) return;
  if (!presenting && document.querySelector('dialog:modal')) return;
  event.preventDefault();
  event.stopImmediatePropagation();
  if (!event.repeat) void setWallpaperMode(!presenting);
}

function exitWallpaper() {
  if (presenting) void setWallpaperMode(false);
}

function fullscreenChanged() {
  if (!isDesktop() && !document.fullscreenElement) showWallpaper(false);
}

const observer = new MutationObserver(() => {
  if (presenting && (!document.documentElement.classList.contains('wallpaper-visible') ||
      document.querySelector('dialog:modal'))) exitWallpaper();
});

async function isBusy() {
  if (extracting.value || manualExtracting.value || importing.value) return true;
  return await call('has_active_tasks').catch(() => false);
}

async function handleCloseRequested(event: { preventDefault: () => void }) {
  if (allowClose) return;
  event.preventDefault();
  if (closing) return;
  if (presenting) await setWallpaperMode(false);
  closing = true;
  try {
    if (await isBusy()) {
      void notify(t('messages.close_busy'));
      return;
    }
    const saved = await flushSettings();
    if (!saved) {
      const choice = await new Promise<'return' | 'discard'>(choose => {
        closeUnsavedPrompt.value = { choose };
      });
      closeUnsavedPrompt.value = undefined;
      if (choice === 'return') return;
    }
    if (await isBusy()) {
      void notify(t('messages.close_busy'));
      return;
    }
    allowClose = true;
    await getCurrentWindow().destroy();
  } finally {
    closing = false;
  }
}

async function updateMaximized() {
  if (isDesktop()) maximized.value = await call('is_window_maximized').catch(() => false);
}

async function windowAction(action: 'minimize' | 'maximize' | 'close') {
  if (!isDesktop()) return;
  if (action === 'maximize') {
    await updateMaximized();
    await call(maximized.value ? 'unmaximize_window' : 'maximize_window').catch(() => undefined);
    await updateMaximized();
  } else {
    await call(action === 'minimize' ? 'minimize_window' : 'close_window').catch(() => undefined);
  }
}

onMounted(() => {
  if (isDesktop()) closeListener = getCurrentWindow().onCloseRequested(handleCloseRequested);
  void updateMaximized();
  window.addEventListener('resize', updateMaximized);
  window.addEventListener('keydown', wallpaperKey, true);
  window.addEventListener('dblclick', exitWallpaper);
  document.addEventListener('fullscreenchange', fullscreenChanged);
  observer.observe(document.documentElement, { attributeFilter: ['class'] });
  observer.observe(document.body, { subtree: true, attributeFilter: ['open'] });
});
onUnmounted(() => {
  void closeListener?.then(unlisten => unlisten());
  window.removeEventListener('resize', updateMaximized);
  window.removeEventListener('keydown', wallpaperKey, true);
  window.removeEventListener('dblclick', exitWallpaper);
  document.removeEventListener('fullscreenchange', fullscreenChanged);
  observer.disconnect();
});
</script>

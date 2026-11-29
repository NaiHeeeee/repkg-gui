<template>
    <TitleBar />
    <div class="app-layout h-screen pt-8">
        <aside :inert="drawerOpen" class="flex flex-col bg-[var(--bg-secondary)] p-4">
            <div class="mb-6 flex justify-center">
                <img src="./assets/icon.svg" alt="" width="30" height="30" class="shrink-0">
                <h1 class="sr-only">RePKG</h1>
            </div>
            <nav class="flex flex-1 flex-col gap-2">
                <a href="#" class="nav-link" data-page="home" :class="{ active: page === 'home' }" :aria-current="page === 'home' ? 'page' : undefined" :title="t('nav.home')" @click.prevent="navigate('home')">
                    <svg xmlns="http://www.w3.org/2000/svg" width="23" height="23" viewBox="0 0 24 24" fill="none"
                        stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path d="m3 9 9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" />
                        <polyline points="9 22 9 12 15 12 15 22" />
                    </svg>
                    <span class="sr-only">{{ t('nav.home') }}</span>
                </a>
                <a href="#" class="nav-link" data-page="manual" :class="{ active: page === 'manual' }" :aria-current="page === 'manual' ? 'page' : undefined" :title="t('nav.manual')" @click.prevent="navigate('manual')">
                    <svg xmlns="http://www.w3.org/2000/svg" width="23" height="23" viewBox="0 0 24 24" fill="none"
                        stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path
                            d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16z" />
                        <polyline points="3.27 6.96 12 12.01 20.73 6.96" />
                        <line x1="12" y1="22.08" x2="12" y2="12" />
                    </svg>
                    <span class="sr-only">{{ t('nav.manual') }}</span>
                </a>
                <a href="#" class="nav-link mt-auto" data-page="settings" :class="{ active: page === 'settings' }" :aria-current="page === 'settings' ? 'page' : undefined" :title="t('nav.settings')" @click.prevent="navigate('settings')">
                    <svg xmlns="http://www.w3.org/2000/svg" width="23" height="23" viewBox="0 0 1024 1024" aria-hidden="true">
                        <path
                            d="M449.194667 82.346667a128 128 0 0 1 125.610666 0l284.16 160a128 128 0 0 1 65.194667 111.530666v316.245334a128 128 0 0 1-65.194667 111.530666l-284.16 160a128 128 0 0 1-125.610666 0l-284.16-160a128 128 0 0 1-65.194667-111.530666V353.877333A128 128 0 0 1 165.034667 242.346667z m83.754666 74.410666a42.666667 42.666667 0 0 0-41.898666 0L206.933333 316.714667a42.666667 42.666667 0 0 0-21.76 37.162666v316.245334a42.666667 42.666667 0 0 0 21.76 37.162666l284.16 160a42.666667 42.666667 0 0 0 41.898667 0l284.16-160a42.666667 42.666667 0 0 0 21.76-37.162666V353.877333a42.666667 42.666667 0 0 0-21.76-37.162666zM512 341.333333a170.666667 170.666667 0 1 1 0 341.333334 170.666667 170.666667 0 0 1 0-341.333334z m0 85.333334a85.333333 85.333333 0 1 0 0 170.666666 85.333333 85.333333 0 0 0 0-170.666666z"
                            fill="currentColor"></path>
                    </svg>
                    <span class="sr-only">{{ t('nav.settings') }}</span>
                </a>
            </nav>
        </aside>
        <main class="overflow-y-auto relative" :inert="drawerOpen">
            <WallpaperLibrary :class="{ active: page === 'home' }" />
            <ManualExtract :class="{ active: page === 'manual' }" />
            <SettingsPage :class="{ active: page === 'settings' }" />
        </main>
        <WallpaperDetails />
    </div>
    <dialog id="app-notification" ref="dialog" @close="finishNotification" class="rounded-xl p-5 shadow-2xl"
        aria-labelledby="app-notification-title" aria-describedby="app-notification-message">
        <h2 id="app-notification-title" class="text-lg font-semibold">{{ t(notification?.titleKey ?? 'messages.notification_title') }}</h2>
        <p id="app-notification-message" class="mt-2 text-sm text-[var(--text-secondary)]">{{ notification?.message }}</p>
        <form method="dialog" class="mt-5 flex justify-end">
            <button type="submit" autofocus
                class="btn-blue min-h-10 px-4 py-2 text-sm rounded-md focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--accent-fg)]"
                >{{ t('buttons.confirm') }}</button>
        </form>
    </dialog>
</template>

<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { setLanguage, t } from './i18n';
import { drawerOpen } from './lib/details';
import { initializeSettings, settings } from './lib/settings';
import { notification } from './lib/notifications';
import { restoreExtractPaths } from './lib/extraction';
import { loadWallpapers } from './lib/workshop';
import TitleBar from './components/TitleBar.vue';
import ManualExtract from './components/ManualExtract.vue';
import SettingsPage from './components/SettingsPage.vue';
import WallpaperLibrary from './components/WallpaperLibrary.vue';
import WallpaperDetails from './components/WallpaperDetails.vue';

type Page = 'home' | 'manual' | 'settings';
const page = ref<Page>('home');
const dialog = ref<HTMLDialogElement>();

function navigate(nextPage: Page) {
  page.value = nextPage;
}

watch(notification, async (item, _, onCleanup) => {
  if (!item) return;
  let cancelled = false;
  let timer: number | undefined;
  onCleanup(() => {
    cancelled = true;
    window.clearTimeout(timer);
  });
  await nextTick();
  if (cancelled || notification.value !== item) return;
  const element = dialog.value;
  try {
    if (!element) return item.finish();
    element.showModal();
  } catch {
    element?.close();
    return item.finish();
  }
  if (item.duration > 0) {
    timer = window.setTimeout(() => {
      if (notification.value === item) element.close();
    }, item.duration);
  }
}, { immediate: true });

function finishNotification() {
  if (!dialog.value?.open) notification.value?.finish();
}

function blockContextMenu(event: MouseEvent) {
  event.preventDefault();
}

function blockImageDrag(event: DragEvent) {
  if (event.target instanceof HTMLImageElement) event.preventDefault();
}

watch(() => settings.language, setLanguage, { immediate: true });

onMounted(async () => {
  window.addEventListener('contextmenu', blockContextMenu);
  window.addEventListener('dragstart', blockImageDrag);
  const loaded = await initializeSettings();
  const missingPaths = (['extract-path', 'extract-path-manual'] as const).filter(key => !settings[key]);
  if (loaded && missingPaths.length) void restoreExtractPaths(missingPaths, true);
  void loadWallpapers();
});
onUnmounted(() => {
  notification.value?.finish();
  window.removeEventListener('contextmenu', blockContextMenu);
  window.removeEventListener('dragstart', blockImageDrag);
});
</script>

<template>
    <TitleBar />
    <div class="app-layout h-screen">
        <aside :inert="drawerOpen" class="flex flex-col bg-[var(--bg-secondary)] p-4">
            <div class="mb-5 flex h-9 items-center justify-center">
                <img src="./assets/icon.svg" alt="" width="38" height="31" class="shrink-0">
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
                <a href="#" class="nav-link" data-page="pack" :class="{ active: page === 'pack' }" :aria-current="page === 'pack' ? 'page' : undefined" :title="t('pack.title')" @click.prevent="navigate('pack')">
                    <svg width="23" height="23" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 5h18v4H3zM5 9v12h14V9M10 13h4"/></svg>
                    <span class="sr-only">{{ t('pack.title') }}</span>
                </a>
                <a href="#" class="nav-link" data-page="tasks" :class="{ active: page === 'tasks' }" :aria-current="page === 'tasks' ? 'page' : undefined" :title="t('tasks.title')" @click.prevent="navigate('tasks')">
                    <svg width="23" height="23" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="4" y="3" width="16" height="18" rx="3"/><path d="m7 9 2 2 4-4m-6 9h10"/></svg>
                    <span class="sr-only">{{ t('tasks.title') }}</span>
                </a>
                <a href="#" class="nav-link mt-auto relative" data-page="settings" :class="{ active: page === 'settings' }" :aria-current="page === 'settings' ? 'page' : undefined" :title="t('nav.settings')" @click.prevent="navigate('settings')">
                    <svg xmlns="http://www.w3.org/2000/svg" width="23" height="23" viewBox="0 0 1024 1024" aria-hidden="true">
                        <path
                            d="M449.194667 82.346667a128 128 0 0 1 125.610666 0l284.16 160a128 128 0 0 1 65.194667 111.530666v316.245334a128 128 0 0 1-65.194667 111.530666l-284.16 160a128 128 0 0 1-125.610666 0l-284.16-160a128 128 0 0 1-65.194667-111.530666V353.877333A128 128 0 0 1 165.034667 242.346667z m83.754666 74.410666a42.666667 42.666667 0 0 0-41.898666 0L206.933333 316.714667a42.666667 42.666667 0 0 0-21.76 37.162666v316.245334a42.666667 42.666667 0 0 0 21.76 37.162666l284.16 160a42.666667 42.666667 0 0 0 41.898667 0l284.16-160a42.666667 42.666667 0 0 0 21.76-37.162666V353.877333a42.666667 42.666667 0 0 0-21.76-37.162666zM512 341.333333a170.666667 170.666667 0 1 1 0 341.333334 170.666667 170.666667 0 0 1 0-341.333334z m0 85.333334a85.333333 85.333333 0 1 0 0 170.666666 85.333333 85.333333 0 0 0 0-170.666666z"
                            fill="currentColor"></path>
                    </svg>
                    <span v-if="availableVersion" aria-hidden="true"
                        class="absolute top-1.5 right-1.5 w-2 h-2 rounded-full bg-[var(--accent-color)] ring-2 ring-[var(--bg-secondary)]"></span>
                    <span class="sr-only">{{ t('nav.settings') }}</span>
                </a>
            </nav>
        </aside>
        <main class="overflow-hidden relative" :inert="drawerOpen">
            <WallpaperLibrary :class="{ active: page === 'home' }" />
            <ManualExtract :class="{ active: page === 'manual' }" />
            <PackWorkbench :class="{ active: page === 'pack' }" />
            <TaskCenter :class="{ active: page === 'tasks' }" />
            <SettingsPage :class="{ active: page === 'settings' }" />
        </main>
        <WallpaperDetails />
    </div>
    <WallpaperBackgroundPicker />
    <ResourceBrowser v-if="resourceSource" :source="resourceSource" />
    <div class="fixed bottom-4 right-4 z-40 flex flex-col items-end gap-2.5 pointer-events-none">
        <p v-if="backgroundSuccess" role="status" class="settings-glass rounded-xl px-4 py-3 text-sm shadow-lg">{{ t('background.success') }}</p>
        <ExtractionProgressCard />
        <aside v-if="availableVersion && !updateDismissed" id="update-banner" role="status"
            class="pointer-events-auto settings-glass rounded-xl shadow-lg px-4 py-2.5 flex items-center gap-3 text-sm">
            <span class="w-2 h-2 rounded-full bg-[var(--accent-color)] shrink-0" aria-hidden="true"></span>
            <span>{{ t('about.update_available', { latest: availableVersion }) }}</span>
            <button v-if="canDownloadInstaller" type="button" class="btn-blue rounded-md px-3 whitespace-nowrap"
                @click="downloadInstaller">{{ t('update.download') }}</button>
            <button type="button" @click="openUpdateDialog"
                class="font-medium text-[var(--accent-fg)] hover:underline whitespace-nowrap"
                ><template v-if="updateState.kind === 'downloading'">{{ updateState.stage === 'verifying' ? t('update.verifying') :
                    updateState.percent == null ? t('update.progress') : Math.floor(updateState.percent) + '%' }}</template>
                <template v-else>{{ t(updateState.kind === 'ready' ? 'update.verified' : 'update.details') }}</template></button>
            <button type="button" @click="dismissUpdate" :aria-label="t('window.close')" :title="t('window.close')"
                class="w-6 h-6 -mr-1 flex items-center justify-center rounded-md text-[var(--text-secondary)] hover:bg-[var(--bg-tertiary)] hover:text-[var(--text-primary)] transition-colors">×</button>
        </aside>
    </div>
    <UpdateDialog />
    <dialog id="import-conflict" ref="conflictDialog" class="rounded-xl p-5 shadow-2xl"
        aria-labelledby="import-conflict-message" @close="finishConflict">
        <p id="import-conflict-message">{{ t('messages.project_exists', { path: importConflict?.path ?? '' }) }}</p>
        <form method="dialog" class="mt-5 flex justify-end gap-2">
            <button value="cancel" class="glass-effect rounded-md px-3">{{ t('buttons.cancel') }}</button>
            <button value="replace" :disabled="!importConflict?.canReplace" class="glass-effect rounded-md px-3 disabled:opacity-50">{{ t('buttons.replace_project') }}</button>
            <button value="copy" autofocus class="btn-blue rounded-md px-3">{{ t('buttons.save_copy') }}</button>
        </form>
    </dialog>
    <dialog id="close-unsaved" ref="closeUnsavedDialog" class="rounded-xl p-5 shadow-2xl"
        aria-labelledby="close-unsaved-message" @close="finishCloseUnsaved">
        <p id="close-unsaved-message">{{ t('messages.close_unsaved_settings') }}</p>
        <form method="dialog" class="mt-5 flex justify-end gap-2">
            <button value="discard" class="glass-effect rounded-md px-3">{{ t('buttons.discard_and_close') }}</button>
            <button value="return" autofocus class="btn-blue rounded-md px-3">{{ t('buttons.return_to_app') }}</button>
        </form>
    </dialog>
    <dialog ref="legacyMigrationDialog" class="max-w-lg rounded-xl p-5 shadow-2xl"
        aria-labelledby="legacy-migration-message" @cancel.prevent @close="finishLegacyMigration">
        <p id="legacy-migration-message">{{ t('messages.legacy_migration_blocked') }}</p>
        <p class="mt-2 break-all text-sm text-[var(--text-secondary)]">{{ legacyMigrationPrompt?.path }}</p>
        <p class="mt-1 text-sm text-[var(--text-secondary)]">{{ legacyMigrationPrompt?.message }}</p>
        <form method="dialog" class="mt-5 flex flex-wrap justify-end gap-2">
            <button value="new" type="submit" class="glass-effect rounded-md px-3">{{ t('buttons.use_new_settings') }}</button>
            <button value="retry" type="submit" autofocus class="btn-blue rounded-md px-3">{{ t('buttons.retry_migration') }}</button>
        </form>
    </dialog>
    <dialog id="app-notification" ref="dialog" @close="finishNotification" class="rounded-xl p-5 shadow-2xl"
        aria-labelledby="app-notification-title" aria-describedby="app-notification-message">
        <h2 id="app-notification-title" class="text-lg font-semibold">{{ t(notification?.titleKey ?? 'messages.notification_title') }}</h2>
        <p id="app-notification-message" class="mt-2 max-h-[60vh] overflow-y-auto whitespace-pre-wrap break-words text-sm text-[var(--text-secondary)]">{{ notification?.message }}</p>
        <form method="dialog" class="mt-5 flex flex-wrap justify-end gap-2">
            <button v-if="notification?.action" type="button"
                class="glass-effect rounded-md px-3" @click="runNotificationAction"
                >{{ t(notification.action.labelKey) }}</button>
            <button type="submit" autofocus
                class="btn-blue min-h-10 px-4 py-2 text-sm rounded-md focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--accent-fg)]"
                >{{ t('buttons.confirm') }}</button>
        </form>
    </dialog>
</template>

<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import type { Ref } from 'vue';
import { setLanguage, t } from './i18n';
import { drawerOpen } from './lib/details';
import { closeUnsavedPrompt, initializeSettings, legacyMigrationPrompt, settings } from './lib/settings';
import { notification } from './lib/notifications';
import { importConflict, restoreExtractPaths } from './lib/extraction';
import { availableVersion, canDownloadInstaller, downloadInstaller, checkForUpdates, updateState, dismissUpdate, openUpdateDialog, updateDismissed } from './lib/updates';
import { loadWallpapers } from './lib/workshop';
import TitleBar from './components/TitleBar.vue';
import PackWorkbench from './components/PackWorkbench.vue';
import TaskCenter from './components/TaskCenter.vue';
import ManualExtract from './components/ManualExtract.vue';
import SettingsPage from './components/SettingsPage.vue';
import WallpaperLibrary from './components/WallpaperLibrary.vue';
import ResourceBrowser from './components/ResourceBrowser.vue';
import { resourceSource } from './lib/extraction';
import WallpaperBackgroundPicker from './components/WallpaperBackgroundPicker.vue';
import { success as backgroundSuccess } from './lib/wallpaper-background';
import WallpaperDetails from './components/WallpaperDetails.vue';
import UpdateDialog from './components/UpdateDialog.vue';
import ExtractionProgressCard from './components/ExtractionProgressCard.vue';

type Page = 'home' | 'manual' | 'pack' | 'tasks' | 'settings';
const page = ref<Page>('home');
const dialog = ref<HTMLDialogElement>();
const conflictDialog = ref<HTMLDialogElement>();
const closeUnsavedDialog = ref<HTMLDialogElement>();
const legacyMigrationDialog = ref<HTMLDialogElement>();

function bindChoiceDialog<T extends string>(
  source: Ref<{ choose: (choice: T) => void } | undefined>,
  dialogRef: Ref<HTMLDialogElement | undefined>,
  fallback: T,
  parse: (value: string | undefined) => T,
) {
  watch(source, prompt => {
    if (!prompt) return;
    const element = dialogRef.value;
    if (!element) return prompt.choose(fallback);
    element.returnValue = fallback;
    try {
      if (!element.open) element.showModal();
    } catch {
      prompt.choose(fallback);
      if (element.open) element.close();
    }
  }, { flush: 'post' });
  return () => {
    if (dialogRef.value?.open) return;
    source.value?.choose(parse(dialogRef.value?.returnValue));
  };
}

const finishLegacyMigration = bindChoiceDialog(
  legacyMigrationPrompt, legacyMigrationDialog, 'retry',
  value => value === 'new' ? 'new' : 'retry',
);
const finishCloseUnsaved = bindChoiceDialog(
  closeUnsavedPrompt, closeUnsavedDialog, 'return',
  value => value === 'discard' ? 'discard' : 'return',
);
const finishConflict = bindChoiceDialog(
  importConflict, conflictDialog, 'cancel',
  value => value === 'copy' || value === 'replace' ? value : 'cancel',
);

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

function runNotificationAction() {
  const action = notification.value?.action;
  dialog.value?.close();
  action?.run();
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
  if (settings['auto-check-updates']) void checkForUpdates(true);
  void loadWallpapers();
});
onUnmounted(() => {
  legacyMigrationPrompt.value?.choose('retry');
  closeUnsavedPrompt.value?.choose('return');
  importConflict.value?.choose('cancel');
  notification.value?.finish();
  window.removeEventListener('contextmenu', blockContextMenu);
  window.removeEventListener('dragstart', blockImageDrag);
});
</script>

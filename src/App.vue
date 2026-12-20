<template>
    <TitleBar />
    <div class="app-layout h-screen">
        <AppSidebar :page="page" :inert="drawerOpen" :has-update="!!availableVersion" @navigate="navigate" />
        <main class="overflow-clip relative" :inert="drawerOpen">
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
import AppSidebar, { type NavPage } from './components/AppSidebar.vue';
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

const page = ref<NavPage>('home');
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

function navigate(nextPage: NavPage) {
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

let resizeTimer: number | undefined;
function onWindowResize() {
  const root = document.documentElement;
  root.classList.add('window-resizing');
  window.clearTimeout(resizeTimer);
  resizeTimer = window.setTimeout(() => {
    root.classList.remove('window-resizing');
    window.dispatchEvent(new Event('window-resize-settled'));
  }, 160);
}

watch(() => settings.language, setLanguage, { immediate: true });

onMounted(async () => {
  window.addEventListener('contextmenu', blockContextMenu);
  window.addEventListener('dragstart', blockImageDrag);
  window.addEventListener('resize', onWindowResize);
  let loaded = false;
  try {
    loaded = await initializeSettings();
  } finally {
    await nextTick();
    requestAnimationFrame(() => {
      requestAnimationFrame(() => {
        document.documentElement.classList.remove('app-booting');
      });
    });
  }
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
  window.removeEventListener('resize', onWindowResize);
  window.clearTimeout(resizeTimer);
  document.documentElement.classList.remove('window-resizing');
});
</script>

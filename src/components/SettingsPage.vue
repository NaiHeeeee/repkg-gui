<template>
  <div id="settings" class="page">
      <div class="max-w-2xl xl:max-w-3xl mx-auto">
          <div class="flex flex-wrap items-center justify-between gap-3 mb-6">
              <h2 class="page-heading h-9 inline-flex items-center text-2xl font-bold leading-none"><span>{{ t('settings.title') }}</span></h2>
              <div class="ml-auto flex flex-wrap items-center justify-end gap-2">
                  <button v-if="isDesktop()" type="button" class="glass-effect rounded-md" @click="legacyFile?.click()">{{ t('buttons.import_settings') }}</button>
                  <input v-if="isDesktop()" ref="legacyFile" type="file" accept=".json" hidden @change="importSettings">
                  <button type="button" class="glass-effect rounded-md disabled:opacity-50" :disabled="resetting" @click="showResetDialog">
                      {{ t('buttons.reset_settings') }}
                  </button>
              </div>
          </div>
          <div class="space-y-7">
          <!-- 外观设置 -->
          <div>
              <h3 class="text-base font-semibold mb-3">{{ t('settings.appearance') }}</h3>
              <div class="space-y-2.5">
                  <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 px-4 py-3.5 settings-glass rounded-lg">
                      <span class="text-sm font-medium leading-5">{{ t('settings.theme') }}</span>
                      <div class="ml-auto grid min-w-0 max-w-full grid-cols-[repeat(2,minmax(0,auto))] sm:grid-cols-[repeat(3,minmax(0,auto))] gap-1 p-1 glass-effect rounded-md">
                          <button class="theme-btn rounded" data-theme="system" :aria-pressed="settings.theme === 'system'" @click="saveSetting('theme', 'system')"
                              >{{ t('settings.system') }}</button>

                          <button class="theme-btn rounded" data-theme="light" :aria-pressed="settings.theme === 'light'" @click="saveSetting('theme', 'light')"
                              >{{ t('settings.light') }}</button>
                          <button class="theme-btn rounded" data-theme="dark" :aria-pressed="settings.theme === 'dark'" @click="saveSetting('theme', 'dark')"
                              >{{ t('settings.dark') }}</button>
                      </div>
                  </div>
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex items-center justify-between">
                          <span class="text-sm font-medium leading-5">{{ t('settings.language') }}</span>
                          <button id="language-toggle-btn" :aria-expanded="languageOpen" @click.stop="languageOpen = !languageOpen"
                              class="glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                              >{{ languages.find(item => item.code === language)?.name }}</button>
                      </div>
                      <div v-show="languageOpen" id="language-options" class="mt-3 space-y-2.5" @click.stop>
                          <button v-for="item in languages" :key="item.code" type="button"
                              class="language-option w-full glass-effect transition-colors rounded-md text-left flex items-center justify-between"
                              :aria-pressed="item.code === language" :data-lang="item.code" @click="changeLanguage(item.code)">
                              <span>{{ item.name }}</span>
                              <span class="check-icon" aria-hidden="true">✓</span>
                          </button>
                      </div>
                  </div>
                  <GlassSettings :unsupported="backdropUnsupported" :wallpaper-visible="wallpaperVisible" />
                  <BackgroundSettings @state="wallpaperState = $event" />
              </div>
          </div>

          <!-- 创意工坊路径设置 -->
          <div>
              <h3 class="text-base font-semibold mb-3">{{ t('workshop.title') }}</h3>
              <div class="space-y-2.5">
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex flex-wrap items-center justify-between gap-2 mb-3">
                          <span class="text-sm font-medium leading-5">{{ t('workshop.custom_path') }}</span>
                          <div class="ml-auto flex flex-wrap justify-end gap-2">
                              <button id="add-workshop-path" type="button" @click="addWorkshopRow"
                                  class="glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  >{{ t('buttons.add_path') }}</button>
                              <button id="scan-workshop-paths" type="button" :disabled="scanning" @click="autoScanWorkshop"
                                  class="glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md disabled:opacity-50"
                                  >{{ t('buttons.auto_scan') }}</button>
                              <button id="save-workshop-path" type="button" :disabled="savingWorkshopPaths" @click="saveWorkshop" class="glass-effect text-[var(--accent-fg)] hover:bg-[var(--bg-tertiary)] transition-colors rounded-md disabled:opacity-50"
                                  >{{ t('buttons.save') }}</button>
                          </div>
                      </div>
                      <div class="space-y-2 mb-2">
                          <div v-for="(row, index) in workshopPaths" :key="row.id" class="flex items-center gap-2">
                              <input type="text" :id="index === 0 ? 'workshop-path' : `workshop-path-${index}`" v-model="row.value"
                                  class="workshop-path-input min-w-0 flex-1 rounded-md glass-effect border border-[var(--border-color)]"
                                  :aria-label="t('workshop.custom_path')" :placeholder="t('workshop.placeholder')">
                              <button type="button" @click="browseWorkshop(row.id)"
                                  class="workshop-browse-btn shrink-0 glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  >{{ t('buttons.browse') }}</button>
                              <button type="button" @click="removeWorkshopRow(row.id)"
                                  class="workshop-remove-btn shrink-0 glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  :aria-label="t('buttons.remove_path')" :title="t('buttons.remove_path')">×</button>
                          </div>
                      </div>
                      <p class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('workshop.hint') }}</p>
                      <div v-if="isDesktop()" class="mt-3 border-t border-[var(--border-subtle)] pt-3">
                        <p class="text-sm font-medium mb-2">{{ t('workshop.myprojects') }}</p>
                        <p v-if="!myProjectPaths.length" class="text-xs text-[var(--text-secondary)]">{{ t('workshop.myprojects_missing') }}</p>
                        <div v-for="path in myProjectPaths" :key="path" class="flex items-center gap-2 mb-1">
                          <input :value="path" readonly class="workshop-path-input min-w-0 flex-1 rounded-md glass-effect border border-[var(--border-color)] text-sm" :aria-label="t('workshop.myprojects')">
                          <button type="button" class="glass-effect rounded-md px-3 py-2 shrink-0" @click="openFolder(path)">{{ t('buttons.open_wallpaper_folder') }}</button>
                        </div>
                      </div>
                  </div>
              </div>
          </div>

          <!-- 系统设置 -->
          <div>
              <h3 class="text-base font-semibold mb-3">{{ t('settings.system_settings') }}</h3>
              <div class="space-y-2.5">
                  <div class="flex min-h-[3.5rem] items-center justify-between gap-4 px-4 py-3.5 settings-glass rounded-lg">
                      <p class="text-sm font-medium leading-5">{{ t('settings.open_after_extract') }}</p>
                      <label class="toggle-switch"><input type="checkbox" id="auto-open-extract-folder" :checked="settings['auto-open-extract-folder']" @change="saveSetting('auto-open-extract-folder', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
                  <div class="flex min-h-[3.5rem] items-center justify-between gap-4 px-4 py-3.5 settings-glass rounded-lg">
                      <p class="text-sm font-medium leading-5">{{ t('settings.open_after_import') }}</p>
                      <label class="toggle-switch"><input type="checkbox" id="auto-open-import-folder" :checked="settings['auto-open-import-folder']" @change="saveSetting('auto-open-import-folder', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
                  <div class="min-h-[3.5rem] px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex items-center justify-between gap-4">
                          <div>
                              <p class="text-sm font-medium leading-5">{{ t('settings.create_folder_per_wallpaper') }}</p>
                              <p class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed"
                                  >{{ t('settings.create_folder_per_wallpaper_desc') }}</p>
                          </div>
                          <label class="toggle-switch"><input type="checkbox"
                                  id="create-folder-per-wallpaper-checkbox" :checked="settings['create-folder-per-wallpaper']" @change="saveSetting('create-folder-per-wallpaper', ($event.target as HTMLInputElement).checked)"><span
                                  class="toggle-slider"></span></label>
                      </div>
                      <div v-if="settings['create-folder-per-wallpaper']" class="mt-3 flex items-center justify-between gap-4 border-t border-[var(--border-subtle)] pt-3">
                          <span id="use-project-name-label" class="text-sm font-medium leading-5">{{ t('settings.use_project_name') }}</span>
                          <label class="toggle-switch"><input type="checkbox" aria-labelledby="use-project-name-label"
                                  :checked="settings['use-project-name']" @change="saveSetting('use-project-name', ($event.target as HTMLInputElement).checked)"><span class="toggle-slider"></span></label>
                      </div>
                  </div>
              </div>
          </div>

          <!-- 解包设置 -->
          <div>
              <h3 class="text-base font-semibold mb-3">{{ t('settings.extract_settings') }}</h3>
              <div class="space-y-2.5">
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
                          <span id="extract-filter-label" class="text-sm font-medium leading-5">{{ t('settings.filter_mode') }}</span>
                          <div role="group" aria-labelledby="extract-filter-label" class="ml-auto grid min-w-0 max-w-full grid-cols-2 sm:grid-cols-4 gap-1 p-1 glass-effect rounded-md">
                              <button v-for="mode in extractFilterModes" :key="mode" type="button" class="theme-btn rounded"
                                  :aria-pressed="settings['extract-filter-mode'] === mode"
                                  @click="saveSetting('extract-filter-mode', mode)">{{ t(`settings.filter_${mode}`) }}</button>
                          </div>
                      </div>
                      <div v-if="settings['extract-filter-mode'] === 'only_exts' || settings['extract-filter-mode'] === 'ignore_exts'" class="mt-3">
                          <label for="extract-filter-exts" class="text-sm font-medium leading-5">{{ t('settings.filter_exts') }}</label>
                          <input id="extract-filter-exts" type="text" aria-describedby="extract-filter-hint"
                              class="mt-1 w-full rounded-md glass-effect border border-[var(--border-color)]"
                              placeholder="png, jpg, mp3" :value="settings['extract-filter-exts']"
                              @input="saveSetting('extract-filter-exts', ($event.target as HTMLInputElement).value)">
                          <p id="extract-filter-hint" class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('settings.filter_hint') }}</p>
                      </div>
                  </div>
                  <div class="min-h-[3.5rem] px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex items-center justify-between gap-4">
                          <div>
                              <p class="text-sm font-medium leading-5">{{ t('settings.no_convert') }}</p>
                              <p class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed"
                                  >{{ t('settings.no_convert_desc') }}</p>
                          </div>
                          <label class="toggle-switch"><input type="checkbox" id="no-tex-convert-checkbox" :checked="settings['no-tex-convert']" @change="saveSetting('no-tex-convert', ($event.target as HTMLInputElement).checked)"><span
                                  class="toggle-slider"></span></label>
                      </div>
                      <div v-if="!settings['no-tex-convert']" class="mt-3 space-y-2.5 border-t border-[var(--border-subtle)] pt-3">
                          <div class="flex items-center justify-between gap-4">
                              <span id="keep-raw-tex-label" class="text-sm font-medium leading-5">{{ t('settings.keep_raw_tex') }}</span>
                              <label class="toggle-switch"><input type="checkbox" aria-labelledby="keep-raw-tex-label"
                                      :checked="settings['keep-raw-tex']" @change="saveSetting('keep-raw-tex', ($event.target as HTMLInputElement).checked)"><span class="toggle-slider"></span></label>
                          </div>
                          <div class="flex items-center justify-between gap-4">
                              <span id="write-tex-json-label" class="text-sm font-medium leading-5">{{ t('settings.write_tex_json') }}</span>
                              <label class="toggle-switch"><input type="checkbox" aria-labelledby="write-tex-json-label"
                                      :checked="settings['write-tex-json']" @change="saveSetting('write-tex-json', ($event.target as HTMLInputElement).checked)"><span class="toggle-slider"></span></label>
                          </div>
                      </div>
                  </div>
                  <div class="flex min-h-[3.5rem] items-center justify-between gap-4 px-4 py-3.5 settings-glass rounded-lg">
                      <div>
                          <span id="copy-project-files-label" class="text-sm font-medium leading-5">{{ t('settings.copy_project_files') }}</span>
                          <p class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('settings.copy_project_files_desc') }}</p>
                      </div>
                      <label class="toggle-switch"><input type="checkbox" aria-labelledby="copy-project-files-label"
                              :checked="settings['copy-project-files']" @change="saveSetting('copy-project-files', ($event.target as HTMLInputElement).checked)"><span class="toggle-slider"></span></label>
                  </div>
                  <div class="flex min-h-[3.5rem] items-center justify-between gap-4 px-4 py-3.5 settings-glass rounded-lg">
                      <p class="text-sm font-medium leading-5">{{ t('settings.flatten_structure') }}</p>
                      <label class="toggle-switch"><input type="checkbox"
                              id="ignore-dir-structure-checkbox" :checked="settings['ignore-dir-structure']" @change="saveSetting('ignore-dir-structure', ($event.target as HTMLInputElement).checked)"><span class="toggle-slider"></span></label>
                  </div>
                  <div class="flex min-h-[3.5rem] items-center justify-between gap-4 px-4 py-3.5 settings-glass rounded-lg">
                      <p class="text-sm font-medium leading-5">{{ t('settings.overwrite_existing') }}</p>
                      <label class="toggle-switch"><input type="checkbox" id="overwrite-files-checkbox" :checked="settings['overwrite-files']" @change="saveSetting('overwrite-files', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>

              </div>
          </div>

          <!-- 关于 -->
          <div>
              <h3 class="text-base font-semibold mb-3">{{ t('about.title') }}</h3>
              <div class="space-y-2.5">
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex items-center justify-between">
                          <span class="text-sm font-medium leading-5">RePKG-GUI</span>
                          <a href="https://github.com/naiheeeee/repkg-gui" target="_blank"
                              class="text-sm text-[var(--text-secondary)] hover:text-[var(--accent-fg)] hover:underline flex items-center gap-1">
                              <img src="../assets/github.svg" alt="GitHub" class="w-4 h-4" v-show="!dark">
                              <img src="../assets/github-white.svg" alt="GitHub" class="w-4 h-4" v-show="dark">
                              naiheeeee/repkg-gui
                          </a>
                      </div>
                      <hr class="border-[var(--border-color)] my-3">
                      <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
                          <div class="flex flex-wrap items-baseline gap-x-2">
                              <span class="text-sm font-medium leading-5">{{ t('about.version') }}</span>
                              <a href="https://github.com/naiheeeee/repkg-gui/releases/latest" target="_blank"
                                  class="text-xs text-[var(--text-secondary)] hover:text-[var(--accent-fg)] hover:underline tabular-nums"
                                  id="app-version">{{ version }}</a>
                          </div>
                          <button id="check-for-updates" @click="updateRelease ? openUpdateDialog() : checkForUpdates()" :disabled="checking" type="button" aria-describedby="update-check-status"
                              class="ml-auto shrink-0 glass-effect rounded-md hover:bg-[var(--bg-tertiary)] disabled:opacity-50"
                              >{{ t(updateRelease ? 'update.details' : 'about.check_updates') }}</button>
                      </div>
                      <div class="flex flex-wrap items-baseline gap-x-3">
                          <p id="update-check-status" class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed empty:hidden" role="status">{{ updateStatus ? t(updateStatus.key, updateStatus.params) : '' }}</p>
                          <button v-if="canDownloadInstaller" type="button" class="btn-blue rounded-md px-3 text-sm"
                              @click="downloadInstaller">{{ t('update.download') }}</button>
                          <a v-else id="update-release-link" :href="releaseUrl" :hidden="!releaseUrl" @click="openRelease" target="_blank" rel="noopener noreferrer"
                              class="mt-0.5 text-xs text-[var(--accent-fg)] leading-relaxed hover:underline"
                              >{{ t('about.view_release') }}</a>
                      </div>
                      <hr class="border-[var(--border-color)] my-3">
                      <div class="flex items-center justify-between gap-4">
                          <p class="text-sm font-medium leading-5">{{ t('about.auto_check_updates') }}</p>
                          <label class="toggle-switch"><input type="checkbox" id="auto-check-updates-checkbox" :checked="settings['auto-check-updates']" @change="saveSetting('auto-check-updates', ($event.target as HTMLInputElement).checked)"><span
                                  class="toggle-slider"></span></label>
                      </div>
                  </div>
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex items-center justify-between">
                          <span class="text-sm font-medium leading-5">RePKG</span>
                          <a href="https://github.com/notscuffed/repkg" target="_blank"
                              class="text-sm text-[var(--text-secondary)] hover:text-[var(--accent-fg)] hover:underline flex items-center gap-1">
                              <img src="../assets/github.svg" alt="GitHub" class="w-4 h-4" v-show="!dark">
                              <img src="../assets/github-white.svg" alt="GitHub" class="w-4 h-4" v-show="dark">
                              notscuffed/repkg
                          </a>
                      </div>
                      <hr class="border-[var(--border-color)] my-3">
                      <p class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('about.repkg_native') }}</p>
                      <details class="mt-2 text-xs text-[var(--text-secondary)]">
                          <summary class="cursor-pointer hover:text-[var(--accent-fg)]">{{ t('about.repkg_license') }}</summary>
                          <pre class="mt-2 max-h-48 overflow-y-auto whitespace-pre-wrap p-3 rounded-md border border-[var(--border-subtle)] text-xs font-mono leading-relaxed">{{ repkgNotices }}</pre>
                      </details>
                  </div>
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex items-center justify-between">
                          <span class="text-sm font-medium leading-5">WebWallGL</span>
                          <a href="https://github.com/oneincase/webwallgl" target="_blank" rel="noopener noreferrer"
                              class="text-sm text-[var(--text-secondary)] hover:text-[var(--accent-fg)] hover:underline flex items-center gap-1">
                              <img src="../assets/github.svg" alt="GitHub" class="w-4 h-4" v-show="!dark">
                              <img src="../assets/github-white.svg" alt="GitHub" class="w-4 h-4" v-show="dark">
                              oneincase/webwallgl
                          </a>
                      </div>
                      <hr class="border-[var(--border-color)] my-3">
                      <p class="mt-0.5 text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('about.webwallgl_desc') }}</p>
                      <details class="mt-2 text-xs text-[var(--text-secondary)]" @toggle="loadWebWallGLLicense">
                          <summary class="cursor-pointer hover:text-[var(--accent-fg)]">{{ t('about.repkg_license') }}</summary>
                          <pre class="mt-2 max-h-48 overflow-y-auto whitespace-pre-wrap p-3 rounded-md border border-[var(--border-subtle)] text-xs font-mono leading-relaxed">{{ webwallglLicense || t('resources.loading') }}</pre>
                      </details>
                  </div>
              </div>
          </div>
          </div>
      </div>
      <Teleport to="#app">
          <dialog id="reset-settings-dialog" ref="resetDialog" class="rounded-xl p-5 shadow-2xl"
              aria-labelledby="reset-settings-title" aria-describedby="reset-settings-message" @close="confirmReset">
              <h2 id="reset-settings-title" class="text-lg font-semibold">{{ t('messages.reset_settings_title') }}</h2>
              <p id="reset-settings-message" class="mt-2 text-sm leading-relaxed text-[var(--text-secondary)]">{{ t('messages.reset_settings_confirm') }}</p>
              <form method="dialog" class="mt-5 flex flex-wrap justify-end gap-2">
                  <button value="cancel" autofocus class="h-9 rounded-md px-3 text-sm glass-effect">{{ t('buttons.cancel') }}</button>
                  <button value="reset" class="h-9 rounded-md px-3 text-sm btn-blue">{{ t('buttons.reset_confirm') }}</button>
              </form>
          </dialog>
      </Teleport>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch, watchEffect } from 'vue';
import { language, languages, t } from '../i18n';
import type { Language } from '../i18n';
import { isDesktop } from '../lib/desktop';
import { chooseFolder, openFolder } from '../lib/extraction';
import { notify } from '../lib/notifications';
import { extractFilterModes, getWorkshopPathRevision, importLegacySettings, resetSettingsToDefaults, saveSetting, settings, settingsInitialized } from '../lib/settings';
import { canDownloadInstaller, downloadInstaller, checkForUpdates, checking, openRelease, openUpdateDialog, releaseUrl, updateRelease, updateStatus, version } from '../lib/updates';
import { myProjectPaths, completeWorkshopPath, dedupePaths, discoverWorkshopPaths, loadWallpapers, saveWorkshopPaths, savingWorkshopPaths } from '../lib/workshop';
import { useSystemTheme, useWindowBackdrop } from '../lib/window-backdrop';
import GlassSettings from './GlassSettings.vue';
import BackgroundSettings from './BackgroundSettings.vue';
import repkgNotices from '../../src-tauri/crates/repkg-core/THIRD-PARTY-NOTICES.txt?raw';

const languageOpen = ref(false);
const legacyFile = ref<HTMLInputElement>();
const resetDialog = ref<HTMLDialogElement>();
const resetting = ref(false);
const webwallglLicense = ref('');

function loadWebWallGLLicense(event: Event) {
  if (webwallglLicense.value || !(event.target as HTMLDetailsElement).open) return;
  void fetch('./WebWallGL-LICENSE.txt')
    .then(res => res.ok ? res.text() : '')
    .then(text => {
      webwallglLicense.value = text || 'MIT License — Copyright (c) 2026 oneincase';
    })
    .catch(() => {
      webwallglLicense.value = 'MIT License — Copyright (c) 2026 oneincase';
    });
}

function showResetDialog() {
  const dialog = resetDialog.value;
  if (!dialog || dialog.open || resetting.value) return;
  dialog.returnValue = '';
  dialog.showModal();
}

async function confirmReset() {
  if (resetDialog.value?.returnValue !== 'reset' || resetting.value) return;
  resetting.value = true;
  try {
    if (await resetSettingsToDefaults()) {
      if (isDesktop()) void loadWallpapers();
      void notify(t('messages.reset_settings_success'));
    }
  } finally {
    resetting.value = false;
  }
}

async function importSettings() {
  const input = legacyFile.value;
  const file = input?.files?.[0];
  if (!input || !file) return;
  input.value = '';
  try {
    if (await importLegacySettings(file)) {
      void loadWallpapers();
      await notify(t('messages.import_success'));
    }
  } catch (error) {
    await notify(t('messages.import_failed') + '\n' + String(error));
  }
}
let nextWorkshopRowId = 1;
const makeWorkshopRow = (value = '') => ({ id: nextWorkshopRowId++, value });
const toWorkshopRows = (paths: readonly string[]) => (paths.length ? paths : ['']).map(makeWorkshopRow);
const workshopPaths = ref(toWorkshopRows(settings['workshop-paths']));
const scanning = ref(false);
const dark = useSystemTheme();

const { unsupported: backdropUnsupported, wallpaperState, wallpaperVisible } = useWindowBackdrop(dark);

watchEffect(() => {
  const root = document.documentElement;
  root.classList.toggle('wallpaper-visible', wallpaperVisible.value);
  if (!settingsInitialized.value) return;
  root.classList.toggle('dark', dark.value);
  root.dataset.glassStrength = settings['glass-strength'];
  root.classList.toggle('glass-disabled', !settings['glass-effect']);
  try {
    localStorage.setItem('repkg-ui-boot-v1', JSON.stringify({
      dark: dark.value,
      glass: settings['glass-effect'],
      strength: settings['glass-strength'],
    }));
  } catch {
    /* Boot visual cache is optional. */
  }
});
watch(() => settings['workshop-paths'], value => {
  workshopPaths.value = toWorkshopRows(value);
}, { deep: true });

function closeLanguage() {
  languageOpen.value = false;
}

function changeLanguage(value: Language) {
  void saveSetting('language', value);
  closeLanguage();
}

function addWorkshopRow() {
  workshopPaths.value.push(makeWorkshopRow());
}

function removeWorkshopRow(id: number) {
  const index = workshopPaths.value.findIndex(row => row.id === id);
  if (index === -1) return;
  if (workshopPaths.value.length <= 1) {
    workshopPaths.value = [makeWorkshopRow()];
    return;
  }
  workshopPaths.value.splice(index, 1);
}

async function browseWorkshop(id: number) {
  const path = await chooseFolder();
  if (!path) return;
  const completed = await completeWorkshopPath(path);
  const row = workshopPaths.value.find(item => item.id === id);
  if (row) row.value = completed;
}

async function autoScanWorkshop() {
  if (scanning.value) return;
  scanning.value = true;
  try {
    const revision = getWorkshopPathRevision();
    const current = workshopPaths.value.map(row => row.value);
    const discovered = await discoverWorkshopPaths(current);
    if (revision !== getWorkshopPathRevision()) return;
    if (!discovered.length) {
      await notify(t('messages.scan_no_paths'));
      return;
    }
    const merged = dedupePaths([...current, ...discovered]);
    workshopPaths.value = toWorkshopRows(merged);
    await notify(t('messages.scan_found_paths', { count: discovered.length }));
  } finally {
    scanning.value = false;
  }
}

async function saveWorkshop() {
  const raw = workshopPaths.value.map(row => row.value.trim()).filter(Boolean);
  if (!raw.length) return notify(t('messages.enter_valid_path'));
  if (await saveWorkshopPaths(raw)) await notify(t('messages.path_saved'));
}

onMounted(() => {
  document.addEventListener('click', closeLanguage);
});
onUnmounted(() => {
  document.removeEventListener('click', closeLanguage);
});
</script>

<template>
  <div id="settings" class="page p-8">
      <div class="max-w-2xl mx-auto space-y-8">
          <h2 class="text-2xl font-bold">{{ t('settings.title') }}</h2>
          <!-- 外观设置 -->
          <div>
              <h3 class="text-lg font-semibold mb-4">{{ t('settings.appearance') }}</h3>
              <div class="space-y-2">
                  <div class="flex flex-wrap items-center justify-between gap-2 p-4 settings-glass rounded-lg">
                      <span class="font-medium">{{ t('settings.theme') }}</span>
                      <div class="ml-auto grid max-w-full grid-cols-3 gap-1 p-1 glass-effect rounded-md">
                          <button class="theme-btn rounded" data-theme="system" :aria-pressed="settings.theme === 'system'" @click="saveSetting('theme', 'system')"
                              >{{ t('settings.system') }}</button>

                          <button class="theme-btn rounded" data-theme="light" :aria-pressed="settings.theme === 'light'" @click="saveSetting('theme', 'light')"
                              >{{ t('settings.light') }}</button>
                          <button class="theme-btn rounded" data-theme="dark" :aria-pressed="settings.theme === 'dark'" @click="saveSetting('theme', 'dark')"
                              >{{ t('settings.dark') }}</button>
                      </div>
                  </div>
                  <div class="p-4 settings-glass rounded-lg">
                      <div class="flex items-center justify-between">
                          <span class="font-medium">{{ t('settings.language') }}</span>
                          <button id="language-toggle-btn" :aria-expanded="languageOpen" @click.stop="languageOpen = !languageOpen"
                              class="glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                              >{{ languages.find(item => item.code === language)?.name }}</button>
                      </div>
                      <div v-show="languageOpen" id="language-options" class="mt-3 space-y-2" @click.stop>
                          <button v-for="item in languages" :key="item.code" type="button"
                              class="language-option w-full glass-effect transition-colors rounded-md text-left flex items-center justify-between"
                              :aria-pressed="item.code === language" :data-lang="item.code" @click="changeLanguage(item.code)">
                              <span>{{ item.name }}</span>
                              <span class="check-icon" aria-hidden="true">✓</span>
                          </button>
                      </div>
                  </div>
                  <BackgroundSettings />
              </div>
          </div>

          <!-- 创意工坊路径设置 -->
          <div>
              <h3 class="text-lg font-semibold mb-4">{{ t('workshop.title') }}</h3>
              <div class="space-y-2">
                  <div class="p-4 settings-glass rounded-lg">
                      <div class="flex flex-wrap items-center justify-between gap-2 mb-3">
                          <span class="font-medium">{{ t('workshop.custom_path') }}</span>
                          <div class="ml-auto flex flex-wrap justify-end gap-2">
                              <button id="add-workshop-path" type="button" @click="addWorkshopRow"
                                  class="glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  >{{ t('buttons.add_path') }}</button>
                              <button id="scan-workshop-paths" type="button" :disabled="scanning" @click="autoScanWorkshop"
                                  class="glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md disabled:opacity-50"
                                  >{{ t('buttons.auto_scan') }}</button>
                              <button id="save-workshop-path" type="button" @click="saveWorkshop" class="glass-effect text-[var(--accent-fg)] hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  >{{ t('buttons.save') }}</button>
                          </div>
                      </div>
                      <div class="space-y-2 mb-2">
                          <div v-for="(_, index) in workshopPaths" :key="index" class="flex items-center gap-2">
                              <input type="text" :id="index === 0 ? 'workshop-path' : `workshop-path-${index}`" v-model="workshopPaths[index]"
                                  class="workshop-path-input min-w-0 flex-1 p-2 rounded-md glass-effect border border-[var(--border-color)] text-sm"
                                  :aria-label="t('workshop.custom_path')" :placeholder="t('workshop.placeholder')">
                              <button type="button" @click="browseWorkshop(index)"
                                  class="workshop-browse-btn shrink-0 glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  >{{ t('buttons.browse') }}</button>
                              <button type="button" @click="removeWorkshopRow(index)"
                                  class="workshop-remove-btn shrink-0 glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  :aria-label="t('buttons.remove_path')" :title="t('buttons.remove_path')">×</button>
                          </div>
                      </div>
                      <p class="text-xs text-[var(--text-secondary)] mt-1">{{ t('workshop.hint') }}</p>
                  </div>
              </div>
          </div>

          <!-- 系统设置 -->
          <div>
              <h3 class="text-lg font-semibold mb-4">{{ t('settings.system_settings') }}</h3>
              <div class="space-y-2">
                  <div class="flex items-center justify-between p-4 settings-glass rounded-lg">
                      <div>
                          <p class="font-medium">{{ t('settings.open_after_extract') }}</p>
                          <p class="text-sm text-[var(--text-secondary)]"
                              >{{ t('settings.open_after_extract_desc') }}</p>
                      </div>
                      <label class="toggle-switch"><input type="checkbox" id="auto-open-extract-folder" :checked="settings['auto-open-extract-folder']" @change="saveSetting('auto-open-extract-folder', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
                  <div class="flex items-center justify-between p-4 settings-glass rounded-lg">
                      <div>
                          <p class="font-medium">{{ t('settings.open_after_import') }}</p>
                          <p class="text-sm text-[var(--text-secondary)]"
                              >{{ t('settings.open_after_import_desc') }}</p>
                      </div>
                      <label class="toggle-switch"><input type="checkbox" id="auto-open-import-folder" :checked="settings['auto-open-import-folder']" @change="saveSetting('auto-open-import-folder', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
                  <div class="flex items-center justify-between p-4 settings-glass rounded-lg">
                      <div>
                          <p class="font-medium">{{ t('settings.create_folder_per_wallpaper') }}</p>
                          <p class="text-sm text-[var(--text-secondary)]"
                              >{{ t('settings.create_folder_per_wallpaper_desc') }}</p>
                      </div>
                      <label class="toggle-switch"><input type="checkbox"
                              id="create-folder-per-wallpaper-checkbox" :checked="settings['create-folder-per-wallpaper']" @change="saveSetting('create-folder-per-wallpaper', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
              </div>
          </div>

          <!-- 解包设置 -->
          <div>
              <h3 class="text-lg font-semibold mb-4">{{ t('settings.extract_settings') }}</h3>
              <div class="space-y-2">
                  <div class="flex items-center justify-between p-4 settings-glass rounded-lg">
                      <div>
                          <p class="font-medium">{{ t('settings.image_only') }}</p>
                          <p class="text-sm text-[var(--text-secondary)]"
                              >{{ t('settings.image_only_desc') }}</p>
                      </div>
                      <label class="toggle-switch"><input type="checkbox" id="only-images-checkbox" :checked="settings['only-images']" @change="saveSetting('only-images', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
                  <div class="flex items-center justify-between p-4 settings-glass rounded-lg">
                      <div>
                          <p class="font-medium">{{ t('settings.no_convert') }}</p>
                          <p class="text-sm text-[var(--text-secondary)]"
                              >{{ t('settings.no_convert_desc') }}</p>
                      </div>
                      <label class="toggle-switch"><input type="checkbox" id="no-tex-convert-checkbox" :checked="settings['no-tex-convert']" @change="saveSetting('no-tex-convert', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
                  <div class="flex items-center justify-between p-4 settings-glass rounded-lg">
                      <div>
                          <p class="font-medium">{{ t('settings.flatten_structure') }}</p>
                          <p class="text-sm text-[var(--text-secondary)]"
                              >{{ t('settings.flatten_structure_desc') }}</p>
                      </div>
                      <label class="toggle-switch"><input type="checkbox"
                              id="ignore-dir-structure-checkbox" :checked="settings['ignore-dir-structure']" @change="saveSetting('ignore-dir-structure', ($event.target as HTMLInputElement).checked)"><span class="toggle-slider"></span></label>
                  </div>
                  <div class="flex items-center justify-between p-4 settings-glass rounded-lg">
                      <div>
                          <p class="font-medium">{{ t('settings.overwrite_existing') }}</p>
                          <p class="text-sm text-[var(--text-secondary)]"
                              >{{ t('settings.overwrite_existing_desc') }}</p>
                      </div>
                      <label class="toggle-switch"><input type="checkbox" id="overwrite-files-checkbox" :checked="settings['overwrite-files']" @change="saveSetting('overwrite-files', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>

              </div>
          </div>

          <!-- 关于 -->
          <div>
              <h3 class="text-lg font-semibold mb-4">{{ t('about.title') }}</h3>
              <div class="p-4 settings-glass rounded-lg">
                  <div class="flex items-center justify-between">
                      <span class="font-medium">RePKG-GUI</span>
                      <a href="https://github.com/naiheeeee/repkg-gui" target="_blank"
                          class="text-sm text-[var(--text-secondary)] hover:text-[var(--accent-fg)] hover:underline flex items-center gap-1">
                          <img src="../assets/github.svg" alt="GitHub" class="w-4 h-4 theme-icon-light" v-show="!dark">
                          <img src="../assets/github-white.svg" alt="GitHub"
                              class="w-4 h-4 theme-icon-dark" v-show="dark">
                          naiheeeee/repkg-gui
                      </a>
                  </div>
                  <hr class="border-[var(--border-color)] my-3">
                  <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
                      <div class="flex flex-wrap items-baseline gap-x-2">
                          <span class="font-medium">{{ t('about.version') }}</span>
                          <a href="https://github.com/naiheeeee/repkg-gui/releases/latest" target="_blank"
                              class="text-xs text-[var(--text-secondary)] hover:text-[var(--accent-fg)] hover:underline tabular-nums"
                              id="app-version">{{ version }}</a>
                      </div>
                      <button id="check-for-updates" @click="checkForUpdates" :disabled="checking" type="button" aria-describedby="update-check-status"
                          class="ml-auto shrink-0 glass-effect rounded-md hover:bg-[var(--bg-tertiary)] disabled:opacity-50"
                          >{{ t('about.check_updates') }}</button>
                  </div>
                  <div class="flex flex-wrap items-baseline gap-x-3">
                      <p id="update-check-status" class="mt-2 text-sm text-[var(--text-secondary)] empty:hidden" role="status">{{ updateStatus ? t(updateStatus.key, updateStatus.params) : '' }}</p>
                      <a id="update-release-link" :href="releaseUrl" :hidden="!releaseUrl" @click="openRelease" target="_blank" rel="noopener noreferrer"
                          class="mt-2 text-sm text-[var(--accent-fg)] hover:underline"
                          >{{ t('about.view_release') }}</a>
                  </div>
              </div>
              <div class="p-4 settings-glass rounded-lg mt-4">
                  <div class="flex items-center justify-between">
                      <span class="font-medium">RePKG</span>
                      <a href="https://github.com/notscuffed/repkg" target="_blank"
                          class="text-sm text-[var(--text-secondary)] hover:text-[var(--accent-fg)] hover:underline flex items-center gap-1">
                          <img src="../assets/github.svg" alt="GitHub" class="w-4 h-4 theme-icon-light" v-show="!dark">
                          <img src="../assets/github-white.svg" alt="GitHub"
                              class="w-4 h-4 theme-icon-dark" v-show="dark">
                          notscuffed/repkg
                      </a>
                  </div>
                  <hr class="border-[var(--border-color)] my-3">
                  <div class="flex flex-wrap items-baseline gap-x-2">
                      <span class="font-medium">{{ t('about.version') }}</span>
                      <a href="https://github.com/notscuffed/repkg/releases/tag/v0.4.0-alpha" target="_blank"
                          class="text-xs text-[var(--text-secondary)] hover:text-[var(--accent-fg)] hover:underline tabular-nums"
                          id="repkg-version">RePKG v0.4.0-alpha</a>
                  </div>
              </div>
          </div>
      </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, shallowRef, watch, watchEffect } from 'vue';
import { getVersion } from '@tauri-apps/api/app';
import { version as packageVersion } from '../../package.json';
import { language, languages, setLanguage, t } from '../i18n';
import type { Language, TranslationKey, TranslationParams } from '../i18n';
import { call, isDesktop } from '../lib/desktop';
import { chooseFolder } from '../lib/extraction';
import { notify } from '../lib/notifications';
import { saveSetting, settings } from '../lib/settings';
import { completeWorkshopPath, dedupePaths, discoverWorkshopPaths, loadWallpapers } from '../lib/workshop';
import BackgroundSettings from './BackgroundSettings.vue';

const languageOpen = ref(false);
const workshopPaths = ref<string[]>(settings['workshop-paths'].length ? [...settings['workshop-paths']] : ['']);
const scanning = ref(false);
const systemTheme = matchMedia('(prefers-color-scheme: dark)');
const systemDark = ref(systemTheme.matches);
const dark = computed(() => settings.theme === 'dark' || (settings.theme === 'system' && systemDark.value));
const version = ref('v' + packageVersion);
const checking = ref(false);
const updateStatus = shallowRef<{ key: TranslationKey; params?: TranslationParams }>();
const releaseUrl = ref('');
const releasePage = 'https://github.com/naiheeeee/repkg-gui/releases';

watchEffect(() => {
  const root = document.documentElement;
  root.classList.toggle('dark', dark.value);
  root.classList.toggle('light', !dark.value);
  root.classList.toggle('system', settings.theme === 'system');
  root.classList.toggle('glass-disabled', !settings['glass-effect']);
});
watch(() => settings['workshop-paths'], value => {
  workshopPaths.value = value.length ? [...value] : [''];
}, { deep: true });

function updateSystemTheme(event: MediaQueryListEvent) {
  systemDark.value = event.matches;
}

function closeLanguage() {
  languageOpen.value = false;
}

function changeLanguage(value: Language) {
  setLanguage(value);
  void saveSetting('language', value);
  closeLanguage();
}

function addWorkshopRow() {
  workshopPaths.value.push('');
}

function removeWorkshopRow(index: number) {
  if (workshopPaths.value.length <= 1) {
    workshopPaths.value = [''];
    return;
  }
  workshopPaths.value.splice(index, 1);
}

async function browseWorkshop(index: number) {
  const path = await chooseFolder();
  if (!path) return;
  workshopPaths.value[index] = await completeWorkshopPath(path);
}

async function autoScanWorkshop() {
  if (scanning.value) return;
  scanning.value = true;
  try {
    const discovered = await discoverWorkshopPaths(workshopPaths.value);
    if (!discovered.length) {
      await notify(t('messages.scan_no_paths'));
      return;
    }
    const merged = dedupePaths([...workshopPaths.value, ...discovered]);
    workshopPaths.value = merged;
    await notify(t('messages.scan_found_paths', { count: discovered.length }));
  } finally {
    scanning.value = false;
  }
}

async function saveWorkshop() {
  const raw = workshopPaths.value.map(item => item.trim()).filter(Boolean);
  if (!raw.length) return notify(t('messages.enter_valid_path'));
  const completed = dedupePaths(await Promise.all(raw.map(completeWorkshopPath)));
  workshopPaths.value = completed;
  if (!await saveSetting('workshop-paths', completed)) return;
  await notify(t('messages.path_saved'));
  void loadWallpapers();
}

const installedVersion = isDesktop() ? getVersion().then(value => {
  if (value) version.value = 'v' + value;
}).catch(() => undefined) : Promise.resolve();

async function fetchReleaseTag() {
  if (isDesktop()) {
    const tag = await call('get_latest_release_tag').catch(() => '');
    if (tag) return tag;
  }
  const response = await fetch('https://api.github.com/repos/naiheeeee/repkg-gui/releases/latest', {
    headers: { Accept: 'application/vnd.github+json' },
    credentials: 'omit', cache: 'no-store', signal: AbortSignal.timeout(10000)
  });
  if (!response.ok) throw new Error('GitHub Releases returned ' + response.status);
  const payload: { tag_name?: unknown } = await response.json();
  if (typeof payload.tag_name !== 'string') throw new Error('Invalid release tag');
  return payload.tag_name;
}

function isNewer(tag: string, installed: string) {
  const pattern = /^v?(\d+)\.(\d+)\.(\d+)$/i;
  const latest = pattern.exec(tag);
  const current = pattern.exec(installed);
  if (!latest || !current) throw new Error('Invalid release or installed version');
  for (let part = 1; part <= 3; part++) {
    const difference = Number(latest[part]) - Number(current[part]);
    if (difference) return difference > 0;
  }
  return false;
}

async function checkForUpdates() {
  checking.value = true;
  releaseUrl.value = '';
  updateStatus.value = { key: 'about.checking_updates' };
  try {
    const [tag] = await Promise.all([fetchReleaseTag(), installedVersion]);
    const current = version.value;
    if (isNewer(tag, current)) {
      releaseUrl.value = releasePage + '/tag/' + encodeURIComponent(tag);
      updateStatus.value = { key: 'about.update_available', params: { current, latest: 'v' + tag.replace(/^v/i, '') } };
    } else {
      updateStatus.value = { key: 'about.no_update', params: { current } };
    }
  } catch {
    releaseUrl.value = releasePage + '/latest';
    updateStatus.value = { key: 'about.update_failed' };
  } finally {
    checking.value = false;
  }
}

async function openRelease(event: MouseEvent) {
  if (!isDesktop()) return;
  event.preventDefault();
  const path = releaseUrl.value;
  try {
    await call('open_shell', { path });
  } catch {
    if (releaseUrl.value === path) updateStatus.value = { key: 'about.release_open_failed' };
  }
}

onMounted(() => {
  systemTheme.addEventListener('change', updateSystemTheme);
  document.addEventListener('click', closeLanguage);
});
onUnmounted(() => {
  systemTheme.removeEventListener('change', updateSystemTheme);
  document.removeEventListener('click', closeLanguage);
});
</script>

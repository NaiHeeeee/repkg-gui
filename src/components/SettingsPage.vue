<template>
  <div id="settings" ref="settingsPage" class="page">
      <div class="workspace-shell max-w-6xl">
          <div class="flex flex-wrap items-center justify-between gap-3 mb-4">
              <h2 class="page-heading h-9 inline-flex items-center text-2xl font-bold leading-none"><span>{{ t('settings.title') }}</span></h2>
              <div class="ml-auto flex flex-wrap items-center justify-end gap-2">
                  <button v-if="isDesktop()" type="button" class="glass-effect rounded-md" :disabled="resetting || workshopBusy" @click="legacyFile?.click()">{{ t('buttons.import_settings') }}</button>
                  <input v-if="isDesktop()" ref="legacyFile" type="file" accept=".json" hidden @change="importSettings">
                  <button type="button" class="glass-effect rounded-md disabled:opacity-50" :disabled="resetting || workshopBusy" @click="showResetDialog">
                      {{ t('buttons.reset_settings') }}
                  </button>
              </div>
          </div>
          <div class="settings-layout">
          <nav class="settings-categories settings-glass" :aria-label="t('settings.title')">
              <button v-for="category in categories" :key="category.id" type="button"
                  class="settings-category theme-btn" :aria-pressed="selectedCategory === category.id"
                  :aria-controls="'settings-section-' + category.id" @click="selectCategory(category.id)">
                  <svg class="settings-category-icon" width="20" height="20" viewBox="0 0 24 24" fill="none"
                      stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path :d="category.icon" />
                  </svg>
                  <span>{{ t(category.label) }}</span>
                  <span v-if="category.id === 'workshop' && (workshopDirty || workshopSaveFailed)" class="settings-category-dot" :title="t('settings.unsaved_changes')" />
                  <svg class="settings-category-chevron" width="15" height="15" viewBox="0 0 24 24" fill="none"
                      stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path d="m9 18 6-6-6-6" />
                  </svg>
              </button>
          </nav>
          <div class="settings-content min-w-0">
          <!-- 外观设置 -->
          <section v-show="selectedCategory === 'appearance'" id="settings-section-appearance" aria-labelledby="settings-heading-appearance">
              <h3 id="settings-heading-appearance" class="settings-section-heading">{{ t('settings.appearance') }}</h3>
              <div class="settings-section-rows flex flex-col gap-0.5">
                  <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 px-4 py-3.5 settings-glass rounded-lg">
                      <span id="settings-theme-label" class="text-sm font-medium leading-5">{{ t('settings.theme') }}</span>
                      <div role="group" aria-labelledby="settings-theme-label" class="settings-segmented glass-effect rounded-lg p-1 grid grid-cols-3 gap-1">
                          <button class="theme-btn rounded" data-theme="system" :aria-pressed="settings.theme === 'system'" @click="saveSetting('theme', 'system')"
                              >{{ t('settings.system') }}</button>

                          <button class="theme-btn rounded" data-theme="light" :aria-pressed="settings.theme === 'light'" @click="saveSetting('theme', 'light')"
                              >{{ t('settings.light') }}</button>
                          <button class="theme-btn rounded" data-theme="dark" :aria-pressed="settings.theme === 'dark'" @click="saveSetting('theme', 'dark')"
                              >{{ t('settings.dark') }}</button>
                      </div>
                  </div>
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <span id="settings-language-label" class="text-sm font-medium leading-5">{{ t('settings.language') }}</span>
                      <div role="group" aria-labelledby="settings-language-label" class="settings-language-grid mt-3">
                          <button v-for="item in languages" :key="item.code" type="button"
                              class="language-option glass-effect rounded-md text-left flex items-center justify-between gap-2"
                              :aria-pressed="item.code === language" :data-lang="item.code" @click="changeLanguage(item.code)">
                              <span>{{ item.name }}</span>
                              <span class="check-icon" aria-hidden="true">✓</span>
                          </button>
                      </div>
                  </div>
                  <GlassSettings :unsupported="backdropUnsupported" :wallpaper-visible="wallpaperVisible" />
              </div>
          </section>

          <section v-show="selectedCategory === 'background'" id="settings-section-background" aria-labelledby="settings-heading-background">
              <h3 id="settings-heading-background" class="settings-section-heading">{{ t('background.title') }}</h3>
              <BackgroundSettings @state="wallpaperState = $event" />
          </section>

          <!-- 创意工坊路径设置 -->
          <section v-show="selectedCategory === 'workshop'" id="settings-section-workshop" aria-labelledby="settings-heading-workshop">
              <h3 id="settings-heading-workshop" class="settings-section-heading">{{ t('workshop.settings_title') }}</h3>
              <div class="settings-section-rows flex flex-col gap-2">
                  <div class="settings-glass rounded-xl px-4 py-4">
                      <div class="flex flex-wrap items-start justify-between gap-3 mb-3">
                          <div class="min-w-0">
                              <h4 class="text-sm font-semibold">{{ t('workshop.custom_path') }}</h4>
                              <p id="workshop-path-hint" class="mt-1 text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('workshop.hint') }}</p>
                          </div>
                          <div class="flex flex-wrap items-center gap-2">
                              <button id="add-workshop-path" type="button" :disabled="workshopBusy" @click="addWorkshopRow"
                                  class="glass-effect rounded-md">{{ t('workshop.add_folder') }}</button>
                              <button id="scan-workshop-paths" type="button" :disabled="workshopBusy" @click="autoScanWorkshop"
                                  class="glass-effect rounded-md disabled:opacity-50">{{ t(scanning ? 'settings.scanning_paths' : 'buttons.auto_scan') }}</button>
                          </div>
                      </div>
                      <div class="workshop-path-list">
                          <div v-for="(row, index) in workshopPaths" :key="row.id" class="workshop-path-row">
                              <div class="min-w-0">
                                  <label :for="index === 0 ? 'workshop-path' : `workshop-path-${index}`" class="workshop-path-label">
                                      {{ t(workshopPathLabel(row.value)) }}
                                  </label>
                                  <textarea :id="index === 0 ? 'workshop-path' : `workshop-path-${index}`" :value="row.value" :disabled="workshopBusy"
                                      rows="2" wrap="soft" spellcheck="false" aria-describedby="workshop-path-hint"
                                      class="workshop-path-input glass-effect border border-[var(--border-color)]"
                                      :placeholder="t('workshop.placeholder')" @input="editWorkshopPath(row, $event)" @keydown.enter.prevent />
                              </div>
                              <div class="workshop-path-actions">
                                  <button type="button" :disabled="workshopBusy" @click="browseWorkshop(row.id)"
                                      class="workshop-browse-btn glass-effect rounded-md">{{ t('buttons.browse') }}</button>
                                  <button v-if="isDesktop()" type="button" :disabled="workshopBusy || !row.value.trim()" @click="openFolder(row.value.trim())"
                                      class="glass-effect rounded-md">{{ t('workshop.open_folder') }}</button>
                                  <button type="button" :disabled="workshopBusy" @click="removeWorkshopRow(row.id)"
                                      class="workshop-remove-btn glass-effect rounded-md"
                                      :aria-label="t('buttons.remove_path')" :title="t('buttons.remove_path')">×</button>
                              </div>
                          </div>
                      </div>
                      <div class="workshop-save-row mt-3 flex flex-wrap items-center justify-between gap-3 border-t border-[var(--border-subtle)] pt-3">
                          <p class="text-xs leading-relaxed text-[var(--text-secondary)]" role="status">
                              {{ workshopSaveFailed ? t('settings.paths_save_failed') : workshopDirty ? t('settings.unsaved_changes') : t('settings.paths_saved') }}
                              <span v-if="workshopFeedback" class="block mt-1">{{ t(workshopFeedback.key, workshopFeedback.params) }}</span>
                          </p>
                          <div class="ml-auto flex flex-wrap items-center gap-2">
                              <button type="button" class="glass-effect rounded-md" :disabled="workshopBusy || !workshopDirty" @click="discardWorkshopDraft">
                                  {{ t('workshop.discard_changes') }}
                              </button>
                              <button id="save-workshop-path" type="button" class="btn-blue rounded-md"
                                  :disabled="workshopBusy || (!workshopDirty && !workshopSaveFailed) || !workshopDraft.length" @click="saveWorkshop">
                                  {{ t(savingWorkshopPaths ? 'settings.saving_paths' : 'buttons.save') }}
                              </button>
                          </div>
                      </div>
                  </div>
                  <div v-if="isDesktop() && automaticProjectPaths.length" class="settings-glass rounded-xl px-4 py-4">
                      <h4 class="text-sm font-semibold">{{ t('workshop.myprojects') }}</h4>
                      <p class="mt-1 text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('workshop.myprojects_hint') }}</p>
                      <div class="workshop-path-list mt-3">
                          <div v-for="path in automaticProjectPaths" :key="path" class="workshop-path-row">
                              <p class="workshop-detected-path select-text">{{ path }}</p>
                              <div class="workshop-path-actions">
                                  <button type="button" class="glass-effect rounded-md" @click="openFolder(path)">{{ t('workshop.open_folder') }}</button>
                              </div>
                          </div>
                      </div>
                  </div>
              </div>
          </section>

          <!-- 系统设置 -->
          <section v-show="selectedCategory === 'system'" id="settings-section-system" aria-labelledby="settings-heading-system">
              <h3 id="settings-heading-system" class="settings-section-heading">{{ t('settings.system_settings') }}</h3>
              <div class="settings-section-rows flex flex-col gap-0.5">
                  <div class="flex min-h-[3.5rem] items-center justify-between gap-4 px-4 py-3.5 settings-glass rounded-lg">
                      <label for="auto-open-extract-folder" class="text-sm font-medium leading-5 cursor-pointer">{{ t('settings.open_after_extract') }}</label>
                      <label class="toggle-switch"><input type="checkbox" id="auto-open-extract-folder" :checked="settings['auto-open-extract-folder']" @change="saveSetting('auto-open-extract-folder', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
                  <div class="flex min-h-[3.5rem] items-center justify-between gap-4 px-4 py-3.5 settings-glass rounded-lg">
                      <label for="auto-open-import-folder" class="text-sm font-medium leading-5 cursor-pointer">{{ t('settings.open_after_import') }}</label>
                      <label class="toggle-switch"><input type="checkbox" id="auto-open-import-folder" :checked="settings['auto-open-import-folder']" @change="saveSetting('auto-open-import-folder', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>
                  <div class="min-h-[3.5rem] px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex items-center justify-between gap-4">
                          <div>
                              <label for="create-folder-per-wallpaper-checkbox" class="text-sm font-medium leading-5 cursor-pointer">{{ t('settings.create_folder_per_wallpaper') }}</label>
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
          </section>

          <!-- 解包设置 -->
          <section v-show="selectedCategory === 'extract'" id="settings-section-extract" aria-labelledby="settings-heading-extract">
              <h3 id="settings-heading-extract" class="settings-section-heading">{{ t('settings.extract_settings') }}</h3>
              <div class="settings-section-rows flex flex-col gap-0.5">
                  <div class="settings-glass rounded-lg px-4 py-3.5">
                      <h4 class="text-sm font-medium mb-3">{{ t('extract.select_output') }}</h4>
                      <div v-for="output in outputPaths" :key="output.key" class="settings-output-row">
                          <label :for="'settings-' + output.key" class="text-xs text-[var(--text-secondary)]">{{ t(output.label) }}</label>
                          <div class="flex flex-wrap items-center gap-2">
                              <input :id="'settings-' + output.key" type="text" :value="settings[output.key]"
                                  class="min-w-0 flex-[1_1_12rem] rounded-md glass-effect border border-[var(--border-color)]"
                                  :placeholder="t('messages.enter_extract_path')"
                                  @input="saveSetting(output.key, ($event.target as HTMLInputElement).value)">
                              <button type="button" class="glass-effect rounded-md" @click="chooseExtractPath(output.key)">{{ t('buttons.browse') }}</button>
                              <button type="button" class="glass-effect rounded-md" @click="restoreExtractPaths([output.key])">{{ t('buttons.restore_default') }}</button>
                              <button v-if="isDesktop()" type="button" class="glass-effect rounded-md" :disabled="!settings[output.key].trim()" @click="openExtractPath(settings[output.key])">{{ t('buttons.open_extract_folder') }}</button>
                          </div>
                      </div>
                  </div>
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
                          <span id="extract-filter-label" class="text-sm font-medium leading-5">{{ t('settings.filter_mode') }}</span>
                          <div role="group" aria-labelledby="extract-filter-label" class="settings-filter-grid glass-effect rounded-lg p-1 grid gap-1">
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
                              <label for="no-tex-convert-checkbox" class="text-sm font-medium leading-5 cursor-pointer">{{ t('settings.no_convert') }}</label>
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
                      <label for="ignore-dir-structure-checkbox" class="text-sm font-medium leading-5 cursor-pointer">{{ t('settings.flatten_structure') }}</label>
                      <label class="toggle-switch"><input type="checkbox"
                              id="ignore-dir-structure-checkbox" :checked="settings['ignore-dir-structure']" @change="saveSetting('ignore-dir-structure', ($event.target as HTMLInputElement).checked)"><span class="toggle-slider"></span></label>
                  </div>
                  <div class="flex min-h-[3.5rem] items-center justify-between gap-4 px-4 py-3.5 settings-glass rounded-lg">
                      <label for="overwrite-files-checkbox" class="text-sm font-medium leading-5 cursor-pointer">{{ t('settings.overwrite_existing') }}</label>
                      <label class="toggle-switch"><input type="checkbox" id="overwrite-files-checkbox" :checked="settings['overwrite-files']" @change="saveSetting('overwrite-files', ($event.target as HTMLInputElement).checked)"><span
                              class="toggle-slider"></span></label>
                  </div>

              </div>
          </section>

          <!-- 关于 -->
          <section v-show="selectedCategory === 'about'" id="settings-section-about" aria-labelledby="settings-heading-about">
              <h3 id="settings-heading-about" class="settings-section-heading">{{ t('about.title') }}</h3>
              <div class="settings-section-rows flex flex-col gap-0.5">
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex flex-wrap items-center justify-between gap-2">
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
                          <label for="auto-check-updates-checkbox" class="text-sm font-medium leading-5 cursor-pointer">{{ t('about.auto_check_updates') }}</label>
                          <label class="toggle-switch"><input type="checkbox" id="auto-check-updates-checkbox" :checked="settings['auto-check-updates']" @change="saveSetting('auto-check-updates', ($event.target as HTMLInputElement).checked)"><span
                                  class="toggle-slider"></span></label>
                      </div>
                  </div>
                  <div class="px-4 py-3.5 settings-glass rounded-lg">
                      <div class="flex flex-wrap items-center justify-between gap-2">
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
                      <div class="flex flex-wrap items-center justify-between gap-2">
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
          </section>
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
import { computed, ref, watch, watchEffect } from 'vue';
import { language, languages, t } from '../i18n';
import type { Language, TranslationKey, TranslationParams } from '../i18n';
import { isDesktop } from '../lib/desktop';
import { chooseExtractPath, chooseFolder, openExtractPath, openFolder, restoreExtractPaths } from '../lib/extraction';
import { notify } from '../lib/notifications';
import { extractFilterModes, getWorkshopPathRevision, importLegacySettings, resetSettingsToDefaults, saveSetting, settings, settingsInitialized } from '../lib/settings';
import { canDownloadInstaller, downloadInstaller, checkForUpdates, checking, openRelease, openUpdateDialog, releaseUrl, updateRelease, updateStatus, version } from '../lib/updates';
import { myProjectPaths, completeWorkshopPath, dedupePaths, discoverWorkshopPaths, normalizePath, loadWallpapers, saveWorkshopPaths, savingWorkshopPaths } from '../lib/workshop';
import { useSystemTheme, useWindowBackdrop } from '../lib/window-backdrop';
import GlassSettings from './GlassSettings.vue';
import BackgroundSettings from './BackgroundSettings.vue';
import repkgNotices from '../../src-tauri/crates/repkg-core/THIRD-PARTY-NOTICES.txt?raw';

const categories = [
  { id: 'appearance', label: 'settings.appearance', icon: 'M12 3a9 9 0 1 0 0 18 2 2 0 0 0 1.5-3.3 1.5 1.5 0 0 1 1.1-2.5h2.1A4.3 4.3 0 0 0 21 10.9C21 6.8 17 3 12 3ZM7.5 10h.01M11 6.5h.01M16 8h.01M7.5 15h.01' },
  { id: 'background', label: 'background.title', icon: 'M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Zm-2 13 5-5 4 4 3-3 6 6M15.5 8a1.5 1.5 0 1 0 3 0 1.5 1.5 0 0 0-3 0Z' },
  { id: 'workshop', label: 'workshop.settings_title', icon: 'M3 7V5a1 1 0 0 1 1-1h5l2 3h9a1 1 0 0 1 1 1v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7Z' },
  { id: 'extract', label: 'settings.extract_settings', icon: 'M4 9h16v10a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V9Zm8-7v12m-4-4 4 4 4-4' },
  { id: 'system', label: 'settings.system_settings', icon: 'M4 6h16M8 3v6m-4 3h16m-4-3v6m-12 3h16m-10-3v6' },
  { id: 'about', label: 'about.title', icon: 'M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18Zm0 8v5m0-8h.01' },
] as const satisfies readonly { id: string; label: TranslationKey; icon: string }[];
type Category = typeof categories[number]['id'];
const selectedCategory = ref<Category>('appearance');
const settingsPage = ref<HTMLElement>();
const outputPaths = [
  { key: 'extract-path', label: 'library.batch_extract' },
  { key: 'extract-path-manual', label: 'extract.manual_extract' },
] as const;

function selectCategory(category: Category) {
  if (selectedCategory.value === category) return;
  selectedCategory.value = category;
  settingsPage.value?.scrollTo({ top: 0, behavior: 'instant' });
}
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
      discardWorkshopDraft();
      workshopSaveFailed.value = false;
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
      discardWorkshopDraft();
      workshopSaveFailed.value = false;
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
const workshopBusy = computed(() => scanning.value || savingWorkshopPaths.value);
const workshopDraft = computed(() => dedupePaths(workshopPaths.value.map(row => row.value)));
const automaticProjectPaths = computed(() =>
  dedupePaths([...workshopDraft.value, ...myProjectPaths.value]).slice(workshopDraft.value.length),
);
const workshopDirty = computed(() => JSON.stringify(workshopDraft.value) !== JSON.stringify(dedupePaths(settings['workshop-paths'])));
const workshopSaveFailed = ref(false);
const workshopFeedback = ref<{ key: TranslationKey; params?: TranslationParams }>();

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
watch(() => settings['workshop-paths'], (value, previous) => {
  if (JSON.stringify(workshopDraft.value) === JSON.stringify(dedupePaths(previous)) || savingWorkshopPaths.value) {
    workshopPaths.value = toWorkshopRows(value);
  }
  workshopFeedback.value = undefined;
});

function changeLanguage(value: Language) {
  void saveSetting('language', value);
}

watch(workshopDraft, () => { workshopFeedback.value = undefined; }, { flush: 'sync' });

function workshopPathLabel(path: string): TranslationKey {
  const normalized = normalizePath(path);
  if (!normalized) return 'workshop.new_folder';
  if (/(?:^|\\)myprojects$/i.test(normalized)) return 'workshop.local_project';
  if (/(?:^|\\)workshop\\content\\431960$/i.test(normalized)) return 'workshop.workshop_folder';
  return 'workshop.custom_folder';
}

function editWorkshopPath(row: { value: string }, event: Event) {
  const field = event.target as HTMLTextAreaElement;
  const value = field.value.replace(/[\r\n]/g, '');
  if (field.value !== value) field.value = value;
  row.value = value;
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
    const current = workshopDraft.value;
    const discovered = await discoverWorkshopPaths(current);
    if (revision !== getWorkshopPathRevision()) return;
    const merged = dedupePaths([...current, ...discovered]);
    const added = merged.length - current.length;
    if (!added) {
      workshopFeedback.value = { key: discovered.length ? 'workshop.scan_no_new' : 'messages.scan_no_paths' };
      return;
    }
    workshopPaths.value = toWorkshopRows(merged);
    workshopFeedback.value = { key: 'messages.scan_found_paths', params: { count: added } };
  } finally {
    scanning.value = false;
  }
}

function discardWorkshopDraft() {
  workshopPaths.value = toWorkshopRows(settings['workshop-paths']);
  workshopFeedback.value = undefined;
}

async function saveWorkshop() {
  if (workshopBusy.value || !workshopDraft.value.length || (!workshopDirty.value && !workshopSaveFailed.value)) return;
  const saved = await saveWorkshopPaths(workshopDraft.value);
  workshopSaveFailed.value = !saved;
  if (saved) discardWorkshopDraft();
}
</script>

<style scoped>
.settings-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 1rem;
  align-items: start;
}

.settings-categories {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 0.375rem;
  padding: 0.375rem;
  border-radius: 0.875rem;
}

#settings .settings-category {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  min-width: 0;
  height: auto;
  min-height: 2.75rem;
  padding: 0.5rem 0.625rem;
  border: 1px solid transparent;
  border-radius: 0.625rem;
  font-size: 0.875rem;
  line-height: 1.25;
  text-align: left;
  white-space: normal;
  overflow: visible;
}

.settings-category:focus-visible {
  outline: 2px solid var(--accent-fg);
  outline-offset: 2px;
}

.settings-category-icon {
  flex-shrink: 0;
}

.settings-category > span:first-of-type {
  min-width: 0;
  overflow-wrap: anywhere;
}

.settings-category-chevron {
  display: none;
  margin-inline-start: auto;
  flex-shrink: 0;
  opacity: 0.55;
}

.settings-category-dot {
  width: 0.5rem;
  height: 0.5rem;
  flex-shrink: 0;
  border-radius: 50%;
  background: var(--accent-fg);
}

.settings-section-heading {
  margin-bottom: 0.875rem;
  padding-inline: 0.25rem;
  font-size: 1.125rem;
  font-weight: 600;
  line-height: 1.5;
}

.settings-language-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0.5rem;
}

.settings-segmented,
.settings-filter-grid {
  min-width: 0;
  max-width: 100%;
}

.settings-filter-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.workshop-path-list {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
}

.workshop-path-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: end;
  gap: 0.75rem;
  padding: 0.625rem;
  border: 1px solid var(--border-subtle);
  border-radius: 0.625rem;
}

.workshop-path-label {
  display: block;
  margin-bottom: 0.375rem;
  font-size: 0.75rem;
  font-weight: 500;
  line-height: 1.25;
  color: var(--text-secondary);
}

#settings .workshop-path-input {
  display: block;
  width: 100%;
  min-width: 0;
  min-height: 2.25rem;
  max-height: 7rem;
  field-sizing: content;
  padding: 0.5rem 0.625rem;
  border-radius: 0.375rem;
  font-size: 0.8125rem;
  font-weight: 400;
  line-height: 1.5;
  overflow-wrap: anywhere;
  resize: vertical;
}

.workshop-path-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 0.375rem;
}

.workshop-detected-path {
  min-width: 0;
  margin: 0;
  padding: 0.375rem 0;
  font-family: var(--font-mono);
  font-size: 0.8125rem;
  font-weight: 400;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

@container (max-width: 47rem) {
  .workshop-path-row {
    grid-template-columns: minmax(0, 1fr);
    gap: 0.5rem;
  }
}

.settings-output-row + .settings-output-row {
  margin-top: 0.75rem;
  padding-top: 0.75rem;
  border-top: 1px solid var(--border-subtle);
}

.settings-output-row > label {
  display: block;
  margin-bottom: 0.375rem;
}

@container (min-width: 47rem) {
  .settings-layout {
    grid-template-columns: 11.5rem minmax(0, 1fr);
    gap: 1.25rem;
  }

  .settings-categories {
    position: sticky;
    top: 0;
    grid-template-columns: minmax(0, 1fr);
  }

  .settings-category-chevron {
    display: block;
  }
}

@container (min-width: 58rem) {
  .settings-layout {
    grid-template-columns: 13rem minmax(0, 1fr);
    gap: 1.5rem;
  }

  .settings-language-grid,
  .settings-filter-grid {
    grid-template-columns: repeat(4, minmax(0, 1fr));
  }
}

@container (max-width: 34rem) {
  .settings-categories {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}


.settings-section-rows > :deep(.settings-glass) {
  border-radius: 0.375rem;
}

.settings-section-rows > :deep(.settings-glass:first-child) {
  border-start-start-radius: 0.875rem;
  border-start-end-radius: 0.875rem;
}

.settings-section-rows > :deep(.settings-glass:last-child) {
  border-end-start-radius: 0.875rem;
  border-end-end-radius: 0.875rem;
}

.settings-section-rows > :deep(.settings-glass) :is(input[type="text"], input[type="url"]) {
  min-width: 0;
}
</style>

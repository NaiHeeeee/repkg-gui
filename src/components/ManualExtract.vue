<template>
  <div id="manual" class="page">
      <div class="workspace-shell max-w-6xl">
          <h2 class="page-heading h-9 flex items-center text-2xl font-bold leading-none mb-4"><span>{{ t('extract.manual_extract') }}</span></h2>
          <div class="manual-grid workbench-surface settings-glass rounded-xl">
              <div class="manual-input p-3 min-w-0 flex flex-col">
                  <div id="dropzone" ref="dropzone" :class="{ 'is-drag-over': dragging }" @click="choose" @keydown.enter.prevent="choose" @keydown.space.prevent="choose" @dragover="dragOver" @dragleave="dragLeave" @drop="drop" role="button" tabindex="0"
                      class="border-2 border-dashed border-[var(--border-color)] rounded-lg px-5 py-10 text-center cursor-pointer glass-effect flex-1 flex flex-col justify-center">
                      <svg class="mx-auto h-12 w-12 text-[var(--text-secondary)]" xmlns="http://www.w3.org/2000/svg"
                          fill="none" viewBox="0 0 24 24" stroke-width="1.5" stroke="currentColor" aria-hidden="true">
                          <path stroke-linecap="round" stroke-linejoin="round"
                              d="M3.5 9.5L12 14.25L20.5 9.5M3.5 9.5V16.75C3.5 17.3 3.8 17.8 4.28 18.07L11.22 21.93C11.7 22.2 12.3 22.2 12.78 21.93L19.72 18.07C20.2 17.8 20.5 17.3 20.5 16.75V9.5M12 14.25V22" />
                          <path stroke-linecap="round" stroke-linejoin="round"
                              d="M3.5 9.5L7 7.55M20.5 9.5L17 7.55" />
                          <path stroke-linecap="round" stroke-linejoin="round" stroke="var(--accent-fg)" stroke-width="1.8"
                              d="M12 2.25V10M9.25 7.25L12 10L14.75 7.25" />
                      </svg>
                      <p class="mt-4 text-base font-medium text-[var(--text-primary)]">{{ t('extract.drag_drop') }}</p>
                      <p class="mt-2 text-xs text-[var(--text-secondary)] font-mono">PKG · MPKG · TEX</p>
                      <input type="file" id="file-input" ref="fileInput" @click.stop @change="pickBrowserFiles" class="hidden" multiple accept=".pkg,.mpkg,.tex">
                  </div>
                  <div v-if="files.length" id="file-list" class="mt-3 max-h-72 overflow-y-auto space-y-2">
                      <p class="px-1 text-xs font-medium text-[var(--text-secondary)] tabular-nums">{{ t('pack.queue_summary', { count: files.length, size: formatSize(totalBytes) }) }}</p>
                      <div v-for="file in files" :key="file.path" class="file-row flex flex-wrap items-center gap-2 p-2 glass-effect rounded-lg text-sm">
                          <div class="flex-1 min-w-0 flex items-center gap-2">
                              <button type="button" class="shrink-0 px-2 hover:text-[var(--danger-text)]"
                                  :aria-label="t('buttons.remove_file')" @click="files = files.filter(item => item.path !== file.path)">×</button>
                              <ExtractFilePreview v-if="desktop" :path="file.path" />
                              <span class="truncate" :title="file.path">{{ file.name }}</span>
                          </div>
                          <button v-if="desktop && /\.m?pkg$/i.test(file.name)" class="shrink-0 rounded-lg px-3 py-2 glass-effect" @click.stop="resourceSource = file">{{ t('resources.browse') }}</button>
                          <span class="shrink-0 text-[var(--text-secondary)]">{{ formatSize(file.size) }}</span>
                      </div>
                  </div>
              </div>

              <div class="workbench-controls min-w-0 flex flex-col">
                  <div class="p-4">
                      <div class="flex flex-wrap items-center justify-between gap-2 mb-3">
                          <p class="font-medium">{{ t('extract.select_output') }}</p>
                          <div class="flex flex-wrap gap-2">
                              <button id="change-extract-path-manual" @click="chooseExtractPath('extract-path-manual')"
                                  class="px-3 py-1 text-sm glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  >{{ t('buttons.change') }}</button>
                              <button id="restore-default-extract-path-manual" @click="restoreExtractPaths(['extract-path-manual'])"
                                  class="px-3 py-1 text-sm glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                                  >{{ t('buttons.restore_default') }}</button>
                          </div>
                      </div>
                      <input type="text" id="extract-path-manual" :value="settings['extract-path-manual']" @input="saveSetting('extract-path-manual', ($event.target as HTMLInputElement).value)"
                          class="w-full p-2 rounded-md glass-effect border border-[var(--border-color)] text-sm" :aria-label="t('extract.select_output')"
                          :placeholder="t('messages.enter_extract_path')">
                  </div>

                  <div class="p-4 mt-auto border-t border-[var(--border-subtle)] flex flex-col gap-2">
                      <button id="manual-extract-btn" @click="extractPackages([...files])" :disabled="extractionBusy" class="w-full py-3 rounded-lg btn-blue">{{ t(manualExtracting ? 'messages.extracting' : 'buttons.extract_start') }}</button>
                      <button id="open-manual-extract-folder-btn" @click="openExtractPath(settings['extract-path-manual'])" class="w-full py-3 rounded-lg glass-effect"
                          >{{ t('buttons.open_extract_folder') }}</button>
                  </div>
              </div>
          </div>
      </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { getCurrentWebview } from '@tauri-apps/api/webview';
import { t } from '../i18n';
import { call, isDesktop, selectFiles } from '../lib/desktop';
import { resourceSource, chooseExtractPath, extractionBusy, extractPackages, manualExtracting, openExtractPath, restoreExtractPaths } from '../lib/extraction';
import type { PackageFile } from '../lib/extraction';
import { notify } from '../lib/notifications';
import { saveSetting, settings } from '../lib/settings';
import { formatSize } from '../lib/format-size';
import ExtractFilePreview from './ExtractFilePreview.vue';

const dropzone = ref<HTMLElement>();
const fileInput = ref<HTMLInputElement>();
const files = ref<PackageFile[]>([]);
const totalBytes = computed(() => files.value.reduce((sum, file) => sum + file.size, 0));
const dragging = ref(false);
const desktop = isDesktop();
const windowsDesktop = desktop && /windows/i.test(navigator.userAgent);
const isSupportedFile = (name: string) => /\.(pkg|mpkg|tex)$/i.test(name);
let stopListening: (() => void) | undefined;
let disposed = false;

function pathKey(path: string) {
  const normalized = path.replaceAll('\\', '/');
  return windowsDesktop ? normalized.toLowerCase() : normalized;
}

function add(entries: PackageFile[]) {
  const known = new Set(files.value.map(file => pathKey(file.path)));
  for (const file of entries) {
    const key = pathKey(file.path);
    if (known.has(key)) continue;
    known.add(key);
    files.value.push(file);
  }
}

async function addPaths(paths: string[], notifyWhenEmpty = false) {
  if (disposed || !paths.length) return;
  try {
    const entries = await call('collect_extract_files', { paths });
    if (disposed) return;
    if (entries.length) {
      add(entries);
    } else if (notifyWhenEmpty) {
      void notify(t('messages.no_supported_files_found'), { duration: 3000 });
    }
  } catch (error) {
    if (disposed) return;
    void notify(t('messages.select_file_error', { error: String(error) }));
  }
}

function addBrowserFiles(entries: FileList | null | undefined) {
  add(Array.from(entries ?? []).filter(file => isSupportedFile(file.name))
    .map(file => ({ name: file.name, path: file.name, size: file.size })));
}

function pickBrowserFiles() {
  addBrowserFiles(fileInput.value?.files);
  if (fileInput.value) fileInput.value.value = '';
}

async function choose() {
  if (!desktop) {
    fileInput.value?.click();
    return;
  }
  try {
    const paths = await selectFiles(['pkg', 'mpkg', 'tex'], true);
    if (paths) await addPaths(Array.isArray(paths) ? paths : [paths]);
  } catch (error) {
    void notify(t('messages.select_file_error', { error: String(error) }));
  }
}

function dragOver(event: DragEvent) {
  if (desktop || !event.dataTransfer?.types.includes('Files')) return;
  event.preventDefault();
  dragging.value = true;
}

function dragLeave(event: DragEvent) {
  if (!desktop && !(event.relatedTarget instanceof Node && dropzone.value?.contains(event.relatedTarget))) {
    dragging.value = false;
  }
}

function drop(event: DragEvent) {
  if (desktop) return;
  event.preventDefault();
  dragging.value = false;
  addBrowserFiles(event.dataTransfer?.files);
}

onMounted(async () => {
  if (!desktop) return;
  let draggingPackages = false;
  let overDropzone = false;
  let dragToken = 0;
  stopListening = await getCurrentWebview().onDragDropEvent(({ payload }) => {
    if (disposed) return;
    if (payload.type === 'leave') {
      dragToken++;
      draggingPackages = overDropzone = dragging.value = false;
      return;
    }
    const { x, y } = payload.position;
    const target = document.elementFromPoint(x / devicePixelRatio, y / devicePixelRatio);
    const over = !!dropzone.value?.contains(target);
    overDropzone = over;
    if (payload.type === 'enter') {
      const token = ++dragToken;
      draggingPackages = payload.paths.some(isSupportedFile);
      if (!draggingPackages && payload.paths.length) {
        void (async () => {
          for (const path of payload.paths.slice(0, 32)) {
            if (disposed || token !== dragToken) return;
            const info = await call('get_file_info', { path }).catch(() => null);
            if (disposed || token !== dragToken) return;
            if (info?.is_dir) {
              draggingPackages = true;
              dragging.value = overDropzone;
              return;
            }
          }
        })();
      }
    }
    dragging.value = payload.type !== 'drop' && over && draggingPackages;
    if (payload.type === 'drop') {
      dragToken++;
      draggingPackages = overDropzone = false;
      if (over) void addPaths(payload.paths, true);
    }
  }).catch(() => undefined);
  if (disposed) stopListening?.();
});

onUnmounted(() => {
  disposed = true;
  stopListening?.();
});
</script>

<style scoped>
.manual-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
}

@container (min-width: 48rem) {
  .manual-grid {
    grid-template-columns: minmax(0, 1.25fr) minmax(18rem, 1fr);
  }

  .manual-input {
    min-height: 19rem;
  }
}
</style>

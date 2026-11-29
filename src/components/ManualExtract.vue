<template>
  <div id="manual" class="page p-8">
      <div class="max-w-xl mx-auto">
          <h2 class="text-2xl font-bold mb-10">{{ t('extract.manual_extract') }}</h2>
          <div id="dropzone" ref="dropzone" :class="{ 'is-drag-over': dragging }" @click="choose" @keydown.enter.prevent="choose" @keydown.space.prevent="choose" @dragover="dragOver" @dragleave="dragLeave" @drop="drop" role="button" tabindex="0"
              class="border-2 border-dashed border-[var(--border-color)] rounded-xl p-12 text-center cursor-pointer settings-glass hover:border-[var(--accent-fg)] hover:bg-[var(--bg-tertiary)] transition-colors">
              <svg class="mx-auto h-12 w-12 text-[var(--text-secondary)]" xmlns="http://www.w3.org/2000/svg"
                  fill="none" viewBox="0 0 24 24" stroke-width="1.5" stroke="currentColor" aria-hidden="true">
                  <path stroke-linecap="round" stroke-linejoin="round"
                      d="M3.5 9.5L12 14.25L20.5 9.5M3.5 9.5V16.75C3.5 17.3 3.8 17.8 4.28 18.07L11.22 21.93C11.7 22.2 12.3 22.2 12.78 21.93L19.72 18.07C20.2 17.8 20.5 17.3 20.5 16.75V9.5M12 14.25V22" />
                  <path stroke-linecap="round" stroke-linejoin="round"
                      d="M3.5 9.5L7 7.55M20.5 9.5L17 7.55" />
                  <path stroke-linecap="round" stroke-linejoin="round" stroke="var(--accent-fg)" stroke-width="1.8"
                      d="M12 2.25V10M9.25 7.25L12 10L14.75 7.25" />
              </svg>
              <p class="mt-4 text-lg font-medium text-[var(--text-primary)]">{{ t('extract.drag_drop') }}</p>
              <input type="file" id="file-input" ref="fileInput" @click.stop @change="pickBrowserFiles" class="hidden" multiple accept=".pkg">
          </div>
          <div id="file-list" class="mt-4 space-y-2">
              <div v-for="file in files" :key="file.path" class="flex items-center justify-between gap-3 p-2 glass-effect rounded-lg text-sm">
                  <div class="min-w-0 flex items-center gap-2">
                      <button type="button" class="shrink-0 px-2 hover:text-[var(--danger-text)]"
                          :aria-label="t('buttons.remove_file')" @click="files = files.filter(item => item.path !== file.path)">×</button>
                      <span class="truncate" :title="file.path">{{ file.name }}</span>
                  </div>
                  <span class="shrink-0 text-[var(--text-secondary)]">{{ (file.size / (1024 * 1024)).toFixed(2) }} MB</span>
              </div>
          </div>

          <!-- 提取目录选择组件 -->
          <div class="mt-6 p-4 settings-glass rounded-lg">
              <div class="flex items-center justify-between mb-2">
                  <p class="font-medium">{{ t('extract.select_output') }}</p>
                  <div class="flex gap-2">
                      <button id="change-extract-path-manual" @click="chooseExtractPath('extract-path-manual')"
                          class="px-3 py-1 text-sm glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                          >{{ t('buttons.change') }}</button>
                      <button id="restore-default-extract-path-manual" @click="restoreExtractPaths(['extract-path-manual'])"
                          class="px-3 py-1 text-sm glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                          >{{ t('buttons.restore_default') }}</button>
                  </div>
              </div>
              <input type="text" id="extract-path-manual" :value="settings['extract-path-manual']" @input="saveSetting('extract-path-manual', ($event.target as HTMLInputElement).value)"
                  class="w-full p-2 rounded-md glass-effect border border-[var(--border-color)] text-sm mb-2"
                  :placeholder="t('messages.enter_extract_path')">
          </div>

          <!-- 手动提取按钮 -->
          <button id="manual-extract-btn" @click="extract" :disabled="busy" class="mt-4 w-full py-3 rounded-lg btn-blue">{{ t(busy ? 'messages.extracting' : 'buttons.extract_start') }}</button>
          <button id="open-manual-extract-folder-btn" @click="openExtractPath(settings['extract-path-manual'])" class="mt-2 w-full py-3 rounded-lg btn-green"
              >{{ t('buttons.open_extract_folder') }}</button>
      </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue';
import { getCurrentWebview } from '@tauri-apps/api/webview';
import { t } from '../i18n';
import { call, isDesktop, selectFiles } from '../lib/desktop';
import { chooseExtractPath, extractPackages, openExtractPath, restoreExtractPaths } from '../lib/extraction';
import type { PackageFile } from '../lib/extraction';
import { notify } from '../lib/notifications';
import { saveSetting, settings } from '../lib/settings';

const dropzone = ref<HTMLElement>();
const fileInput = ref<HTMLInputElement>();
const files = ref<PackageFile[]>([]);
const dragging = ref(false);
const busy = ref(false);
const desktop = isDesktop();
const isPackage = (name: string) => /\.pkg$/i.test(name);
let stopListening: (() => void) | undefined;
let disposed = false;

function add(entries: PackageFile[]) {
  const known = new Set(files.value.map(file => file.path.replaceAll('\\', '/')));
  for (const file of entries) {
    const key = file.path.replaceAll('\\', '/');
    if (known.has(key)) continue;
    known.add(key);
    files.value.push(file);
  }
}

async function addPaths(paths: string[]) {
  const entries = [];
  for (const path of paths.filter(isPackage)) {
    const info = await call('get_file_info', { path }).catch(() => null);
    if (info?.is_dir) continue;
    entries.push({ name: path.split(/[/\\]/).pop() ?? path, path, size: info?.size ?? 0 });
  }
  add(entries);
}

function addBrowserFiles(entries: FileList | null | undefined) {
  add(Array.from(entries ?? []).filter(file => isPackage(file.name))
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
    const paths = await selectFiles(['pkg'], true);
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

async function extract() {
  if (busy.value) return;
  busy.value = true;
  try {
    await extractPackages([...files.value]);
  } finally {
    busy.value = false;
  }
}

onMounted(async () => {
  if (!desktop) return;
  let draggingPackages = false;
  stopListening = await getCurrentWebview().onDragDropEvent(({ payload }) => {
    if (payload.type === 'leave') {
      draggingPackages = dragging.value = false;
      return;
    }
    if (payload.type === 'enter') draggingPackages = payload.paths.some(isPackage);
    const { x, y } = payload.position;
    const target = document.elementFromPoint(x / devicePixelRatio, y / devicePixelRatio);
    const over = !!dropzone.value?.contains(target);
    dragging.value = payload.type !== 'drop' && over && draggingPackages;
    if (payload.type === 'drop') {
      draggingPackages = false;
      if (over) void addPaths(payload.paths);
    }
  }).catch(() => undefined);
  if (disposed) stopListening?.();
});

onUnmounted(() => {
  disposed = true;
  stopListening?.();
});
</script>

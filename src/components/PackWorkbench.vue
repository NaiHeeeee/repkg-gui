<template>
  <section class="page" id="packing-workbench">
    <div class="pack-shell max-w-5xl xl:max-w-6xl mx-auto flex flex-col gap-4">
      <!-- 单行顶栏：标题 + 模式切换 + 校验包 -->
      <div data-sidebar-flip="position" class="flex flex-wrap items-center justify-between gap-3">
        <h2 class="page-heading h-9 inline-flex shrink-0 items-center text-2xl font-bold leading-none">
          <span>{{ t('pack.title') }}</span>
        </h2>
        <div class="ml-auto flex flex-wrap items-center justify-end gap-2">
          <div class="glass-effect inline-grid grid-cols-2 gap-1 rounded-lg p-1" role="group" :aria-label="t('pack.title')">
            <button
              v-for="mode in ['tex', 'package'] as const"
              :key="mode"
              type="button"
              class="theme-btn pack-tab h-8 rounded-md px-3 flex items-center justify-center gap-1.5 text-sm whitespace-nowrap"
              :aria-pressed="tab === mode"
              :disabled="!!packJob"
              @click="tab = mode"
            >
              <svg v-if="mode === 'tex'" class="w-4 h-4 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <rect x="3" y="3" width="18" height="18" rx="3" />
                <circle cx="9" cy="9" r="2" />
                <path d="m3 17 5-5 4 4 4-4 5 5" />
              </svg>
              <svg v-else class="w-4 h-4 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M3 7 12 2l9 5v10l-9 5-9-5zM3 7l9 5 9-5M12 12v10" />
              </svg>
              <span>{{ t(mode === 'tex' ? 'pack.media' : 'pack.directory') }}</span>
            </button>
          </div>
          <button
            type="button"
            class="glass-effect h-10 rounded-lg px-3.5 text-sm inline-flex items-center gap-1.5 shrink-0"
            :disabled="!!packJob || verifying"
            @click="verifyPackage"
          >
            <svg class="w-4 h-4 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M12 3 4 7v6c0 5 3.5 7.5 8 9 4.5-1.5 8-4 8-9V7l-8-4Z" />
              <path d="m9 12 2 2 4-4" />
            </svg>
            <span>{{ t('pack.verify') }}</span>
          </button>
        </div>
      </div>

      <!-- 独立可关闭的校验结果条 -->
      <div
        v-if="verifyReport || verifyError"
        data-sidebar-flip="position"
        role="status"
        class="settings-glass pack-verify-banner rounded-xl px-4 py-3 flex items-start justify-between gap-3 text-sm"
      >
        <div class="min-w-0 space-y-1">
          <div class="flex flex-wrap items-center gap-2">
            <span
              class="w-2 h-2 rounded-full shrink-0"
              :class="verifyError ? 'bg-[var(--danger-bg)]' : 'bg-[var(--accent-color)]'"
              aria-hidden="true"
            />
            <span class="font-medium" :class="verifyError ? 'text-[var(--danger-text)]' : ''">
              {{ verifyError ? verifyError : t('pack.verified') }}
            </span>
            <span v-if="verifyReport" class="text-xs text-[var(--text-secondary)] font-mono tabular-nums">
              {{ verifyReport.magic }} · {{ verifyReport.entries }} {{ t('resources.files') }} · {{ formatSize(verifyReport.bytes) }}
            </span>
          </div>
          <p v-if="verifyReport" class="text-xs text-[var(--text-secondary)] font-mono break-all">
            SHA-256 {{ verifyReport.sha256 }}
          </p>
        </div>
        <button
          type="button"
          class="w-7 h-7 -mr-1 -mt-0.5 shrink-0 grid place-items-center rounded-md text-[var(--text-secondary)] hover:bg-[var(--bg-tertiary)] hover:text-[var(--text-primary)]"
          :aria-label="t('window.close')"
          @click="dismissVerify"
        >×</button>
      </div>

      <!-- 双栏主工作台（宽屏左右分栏，窄屏自动单栏） -->
      <div data-sidebar-flip="items" class="pack-workbench-grid">
        <!-- 左栏：自适应拖放输入与队列 / 目录体检 -->
        <div
          ref="dropzone"
          class="pack-input-panel settings-glass rounded-xl flex flex-col min-w-0"
          :class="{ 'is-drag-over': dragging, 'is-package-mode': tab === 'package' }"
        >
          <template v-if="tab === 'tex'">
            <!-- 空态：大拖放区 -->
            <div v-if="!inputs.length" class="pack-dropzone-empty flex-1 flex flex-col items-center justify-center p-6 text-center">
              <button
                type="button"
                class="pack-drop-target w-full flex flex-col items-center gap-3"
                :disabled="!!packJob"
                @click="chooseMedia"
              >
                <span class="pack-drop-icon grid place-items-center w-14 h-14 rounded-2xl">
                  <svg class="w-8 h-8 text-[var(--accent-fg)]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <rect x="3" y="5" width="15" height="15" rx="3" />
                    <path d="m3 16 5-5 3 3 3-3 4 4M18 2v6m-3-3h6" />
                    <circle cx="8" cy="9" r="1" />
                  </svg>
                </span>
                <span class="text-base font-medium">{{ t('pack.drop_media') }}</span>
                <span class="text-xs text-[var(--text-secondary)] font-mono">PNG · JPG · WebP · BMP · GIF · MP4</span>
              </button>
              <div class="mt-5 flex flex-wrap items-center justify-center gap-2">
                <button type="button" class="glass-effect rounded-md px-3.5 py-2 text-sm" :disabled="!!packJob" @click="chooseMedia">
                  {{ t('pack.add_files') }}
                </button>
                <button type="button" class="glass-effect rounded-md px-3.5 py-2 text-sm" :disabled="!!packJob" @click="addMediaFolder">
                  {{ t('pack.add_folder') }}
                </button>
              </div>
            </div>

            <!-- 已添入文件：自适应收窄顶部操作条 + 宽敞队列列表 -->
            <template v-else>
              <div class="px-4 py-3 border-b border-[var(--border-subtle)] flex flex-wrap items-center justify-between gap-2">
                <span class="text-sm font-medium tabular-nums">
                  {{ t('pack.queue_summary', { count: inputs.length, size: formatSize(totalInputBytes) }) }}
                </span>
                <div class="flex flex-wrap items-center gap-1.5">
                  <button type="button" class="glass-effect rounded-md px-2.5 py-1 text-xs" :disabled="!!packJob" @click="chooseMedia">
                    {{ t('pack.add_files') }}
                  </button>
                  <button type="button" class="glass-effect rounded-md px-2.5 py-1 text-xs" :disabled="!!packJob" @click="addMediaFolder">
                    {{ t('pack.add_folder') }}
                  </button>
                  <button
                    type="button"
                    class="glass-effect pack-clear-btn rounded-md px-2.5 py-1 text-xs"
                    :disabled="!!packJob"
                    @click="clearInputs"
                  >
                    {{ t('library.clear') }}
                  </button>
                </div>
              </div>
              <ul class="pack-queue-list flex-1 min-h-0 overflow-y-auto p-3 space-y-1.5">
                <li v-for="path in inputs" :key="path" class="file-row flex items-center gap-2.5 p-2 glass-effect rounded-lg text-sm">
                  <ExtractFilePreview :path="path" />
                  <span class="grow min-w-0 truncate" :title="path">{{ fileName(path) }}</span>
                  <span class="pack-ext-tag text-[11px] uppercase font-mono px-1.5 py-0.5 rounded shrink-0">{{ fileExt(path) }}</span>
                  <span class="text-xs tabular-nums text-[var(--text-secondary)] shrink-0">{{ formatSize(sizes[path]) }}</span>
                  <button
                    type="button"
                    class="w-7 h-7 shrink-0 grid place-items-center rounded-md text-[var(--text-secondary)] hover:text-[var(--danger-text)]"
                    :disabled="!!packJob"
                    :aria-label="t('buttons.remove_file')"
                    @click="removeInput(path)"
                  >×</button>
                </li>
              </ul>
              <div class="px-4 py-2 border-t border-[var(--border-subtle)] text-xs text-[var(--text-secondary)] text-center">
                {{ t('pack.drop_more_hint') }}
              </div>
            </template>
          </template>

          <!-- 目录打包左栏 -->
          <template v-else>
            <div v-if="!inputDir" class="pack-dropzone-empty flex-1 flex flex-col items-center justify-center p-6 text-center">
              <button
                type="button"
                class="pack-drop-target w-full flex flex-col items-center gap-3"
                :disabled="!!packJob"
                @click="chooseDirectory"
              >
                <span class="pack-drop-icon grid place-items-center w-14 h-14 rounded-2xl">
                  <svg class="w-8 h-8 text-[var(--accent-fg)]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                    <path d="M3 7h7l2 3h9v9H3zM3 7V5h7l2 2h9v3" />
                  </svg>
                </span>
                <span class="text-base font-medium">{{ t('pack.drop_directory') }}</span>
              </button>
              <button type="button" class="glass-effect rounded-md px-3.5 py-2 mt-5 text-sm" :disabled="!!packJob" @click="chooseDirectory">
                {{ t('pack.choose_directory') }}
              </button>
            </div>

            <!-- 选定目录后：路径头 + 4 格目录体检卡 -->
            <template v-else>
              <div class="px-4 py-3 border-b border-[var(--border-subtle)] flex items-center justify-between gap-3">
                <div class="min-w-0 flex items-center gap-2.5">
                  <span class="pack-dir-badge grid place-items-center w-9 h-9 rounded-lg shrink-0">
                    <svg class="w-5 h-5 text-[var(--accent-fg)]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path d="M3 7h7l2 3h9v9H3zM3 7V5h7l2 2h9v3" />
                    </svg>
                  </span>
                  <div class="min-w-0">
                    <p class="text-sm font-medium truncate" :title="inputDir">{{ fileName(inputDir) }}</p>
                    <p class="text-xs font-mono text-[var(--text-secondary)] truncate" :title="inputDir">{{ inputDir }}</p>
                  </div>
                </div>
                <div class="flex items-center gap-1.5 shrink-0">
                  <button type="button" class="glass-effect rounded-md px-2.5 py-1 text-xs" :disabled="!!packJob" @click="chooseDirectory">
                    {{ t('buttons.change') }}
                  </button>
                  <button type="button" class="glass-effect pack-clear-btn rounded-md px-2.5 py-1 text-xs" :disabled="!!packJob" @click="clearDirectory">
                    {{ t('library.clear') }}
                  </button>
                </div>
              </div>

              <div class="p-4 flex-1 flex flex-col gap-3">
                <div v-if="!info && !inspectError" class="grid grid-cols-2 gap-2.5">
                  <div v-for="n in 4" :key="'dir-skel-' + n" class="wallpaper-skeleton h-20 rounded-lg" aria-hidden="true" />
                </div>
                <div v-else-if="info" class="grid grid-cols-2 gap-2.5">
                  <div class="pack-stat-tile rounded-lg p-3">
                    <span class="text-xs text-[var(--text-secondary)]">{{ t('resources.files') }}</span>
                    <p class="mt-1.5 text-lg font-semibold tabular-nums leading-none">{{ info.fileCount }}</p>
                  </div>
                  <div class="pack-stat-tile rounded-lg p-3">
                    <span class="text-xs text-[var(--text-secondary)]">{{ t('resources.size') }}</span>
                    <p class="mt-1.5 text-lg font-semibold tabular-nums leading-none">{{ formatSize(info.totalBytes) }}</p>
                  </div>
                  <div class="pack-stat-tile rounded-lg p-3 flex flex-col justify-between gap-2">
                    <span class="text-xs font-mono text-[var(--text-secondary)]">scene.json</span>
                    <span class="pack-status-pill self-start" :class="info.hasSceneJson ? 'is-ok' : 'is-muted'">
                      {{ info.hasSceneJson ? '✓ ' + t('pack.detected') : t('pack.not_found') }}
                    </span>
                  </div>
                  <div class="pack-stat-tile rounded-lg p-3 flex flex-col justify-between gap-2">
                    <span class="text-xs font-mono text-[var(--text-secondary)]">project.json</span>
                    <span class="pack-status-pill self-start" :class="info.hasProjectJson ? 'is-ok' : 'is-muted'">
                      {{ info.hasProjectJson ? '✓ ' + t('pack.detected') : t('pack.not_found') }}
                    </span>
                  </div>
                </div>
                <p
                  v-if="inspectError || (info && (!info.fileCount || info.totalBytes > 2147483647))"
                  role="alert"
                  class="pack-alert-box rounded-lg px-3 py-2 text-xs text-[var(--danger-text)] break-all"
                >
                  {{ inspectError || t('pack.invalid_directory') }}
                </p>
              </div>
              <div class="px-4 py-2 border-t border-[var(--border-subtle)] text-xs text-[var(--text-secondary)] text-center">
                {{ t('pack.drop_directory') }}
              </div>
            </template>
          </template>
        </div>

        <!-- 右栏：一体化配置与执行主控卡 -->
        <div class="pack-control-panel settings-glass rounded-xl flex flex-col min-w-0">
          <!-- 参数区 -->
          <div class="p-4 space-y-3" :inert="!!packJob">
            <template v-if="tab === 'tex'">
              <div class="flex items-center justify-between gap-3 text-sm font-medium">
                <span>{{ t('pack.preset') }}</span>
                <GlassDropdown v-model="preset" :label="t('pack.preset')" :options="presets" />
              </div>
              <div class="pack-setting-row">
                <span>{{ t('pack.pixel_format') }}</span>
                <GlassDropdown v-model="format" :label="t('pack.pixel_format')" :options="formats" />
              </div>
              <div class="pack-setting-row">
                <span>{{ t('pack.lz4') }}</span>
                <label class="toggle-switch">
                  <input type="checkbox" v-model="lz4" :disabled="!!packJob" :aria-label="t('pack.lz4')">
                  <span class="toggle-slider"></span>
                </label>
              </div>
              <div v-if="hasGifInput" class="pack-setting-row">
                <span>{{ t('pack.first_frame') }}</span>
                <label class="toggle-switch">
                  <input type="checkbox" v-model="noGif" :disabled="!!packJob" :aria-label="t('pack.first_frame')">
                  <span class="toggle-slider"></span>
                </label>
              </div>
              <div class="pack-setting-row">
                <span>{{ t('pack.conflicts') }}</span>
                <GlassDropdown v-model="conflict" :label="t('pack.conflicts')" :options="conflicts" />
              </div>
              <p class="text-xs text-[var(--text-secondary)] leading-relaxed pt-0.5">
                {{ t('pack.limitations') }}
              </p>
            </template>
            <template v-else>
              <div class="flex items-center justify-between gap-3 text-sm font-medium">
                <span>{{ t('pack.format') }}</span>
                <GlassDropdown v-model="packageFormat" :label="t('pack.format')" :options="packageFormats" />
              </div>
            </template>
          </div>

          <!-- 紧凑输出路径区 -->
          <div class="px-4 py-3.5 border-t border-[var(--border-subtle)] space-y-2">
            <div class="flex items-center justify-between gap-2">
              <span class="text-sm font-medium">{{ t(tab === 'tex' ? 'pack.output' : 'pack.save_as') }}</span>
              <button
                type="button"
                class="glass-effect rounded-md px-2.5 py-1 text-xs"
                :disabled="!!packJob || (tab === 'package' && !inputDir)"
                @click="tab === 'tex' ? chooseOutputDir() : choosePackageOutput()"
              >
                {{ t('buttons.change') }}
              </button>
            </div>
            <button
              type="button"
              class="glass-effect rounded-lg px-3 py-2 w-full text-left text-xs font-mono truncate"
              :title="activeOutputPath"
              :disabled="!!packJob || (tab === 'package' && !inputDir)"
              @click="tab === 'tex' ? chooseOutputDir() : choosePackageOutput()"
            >
              {{ activeOutputPath || t(tab === 'tex' ? 'pack.output' : 'pack.save_as') }}
            </button>
          </div>

          <!-- 执行、自定义进度条与结果反馈区 -->
          <div class="p-4 border-t border-[var(--border-subtle)] space-y-3 mt-auto">
            <div v-if="packJob" class="space-y-2.5">
              <div class="flex items-center justify-between gap-2 text-xs">
                <span class="font-medium truncate">
                  {{ packProgress ? t('pack.packing_progress', { current: packProgress.current, total: packProgress.total }) : t('pack.preparing') }}
                </span>
                <span v-if="progressPercent != null" class="font-mono tabular-nums text-[var(--accent-fg)] shrink-0">
                  {{ progressPercent }}%
                </span>
              </div>
              <div class="extract-progress-track" role="progressbar" :aria-valuenow="progressPercent ?? undefined" aria-valuemin="0" aria-valuemax="100">
                <div v-if="progressPercent != null" class="extract-progress-fill" :style="{ width: progressPercent + '%' }" />
                <div v-else class="extract-progress-indeterminate" />
              </div>
              <p v-if="packProgress?.entryPath" class="text-xs font-mono text-[var(--text-secondary)] truncate" :title="packProgress.entryPath">
                {{ packProgress.entryPath }}
              </p>
              <button type="button" class="glass-effect w-full rounded-lg py-2 text-sm" @click="cancelPack">
                {{ t('buttons.cancel') }}
              </button>
            </div>

            <button
              v-else
              type="button"
              class="btn-blue w-full rounded-lg py-2.5 text-sm"
              :disabled="!canPack"
              @click="start"
            >
              {{ t('pack.start') }}
            </button>

            <p v-if="!packJob && result" role="status" class="pack-result-box rounded-lg px-3 py-2.5 text-xs leading-relaxed whitespace-pre-wrap break-all">
              {{ result }}
            </p>
            <button
              v-if="!packJob && lastOutput"
              type="button"
              class="btn-green w-full rounded-lg px-4 py-2.5 text-sm"
              @click="openFolder(lastOutput)"
            >
              {{ t('buttons.open_extract_folder') }}
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch, onMounted, onUnmounted } from 'vue';
import { getCurrentWebview } from '@tauri-apps/api/webview';
import ExtractFilePreview from './ExtractFilePreview.vue';
import { t } from '../i18n';
import { call, selectFiles, isDesktop } from '../lib/desktop';
import { notify } from '../lib/notifications';
import { openFolder } from '../lib/extraction';
import { formatSize } from '../lib/format-size';
import { settings } from '../lib/settings';
import { cancelPack, formatPackBatchResult, formatSizeReport, mediaExtensions, packJob, packProgress, runPack, selectPackOutput } from '../lib/packing';
import GlassDropdown from './GlassDropdown.vue';

interface VerifyReport {
  magic: string;
  entries: number;
  bytes: number;
  sha256: string;
}

const tab = ref<'tex' | 'package'>('tex');
const inputs = ref<string[]>([]);
const sizes = ref<Record<string, number>>({});
const dropzone = ref<HTMLElement>();
const dragging = ref(false);
let stopDrag: (() => void) | undefined;
let disposed = false;
let directoryRevision = 0;

const outputDir = ref('');
const outputDirTouched = ref(false);
const inputDir = ref('');
const outputPath = ref('');
const lastOutput = ref('');
const result = ref('');
const inspectError = ref('');
const verifying = ref(false);
const verifyReport = ref<VerifyReport | null>(null);
const verifyError = ref('');

const format = ref('0');
const formats = ['RGBA8888', 'RGB888', 'RG88', 'R8'].map((label, i) => ({ label, value: ['0', '1', '8', '9'][i] }));
const lz4 = ref(true);
const noGif = ref(false);
const conflict = ref<'skip' | 'overwrite' | 'rename'>('skip');
const conflicts = computed(() => [
  { value: 'skip' as const, label: t('pack.skip') },
  { value: 'overwrite' as const, label: t('pack.overwrite') },
  { value: 'rename' as const, label: t('pack.rename') },
]);
const preset = computed({
  get: () => (noGif.value ? 'custom' : format.value === '0' ? (lz4.value ? 'lossless' : 'raw') : format.value === '1' && lz4.value ? 'rgb' : 'custom'),
  set: value => {
    if (value === 'custom') return;
    format.value = value === 'rgb' ? '1' : '0';
    lz4.value = value !== 'raw';
    noGif.value = false;
  },
});
const presets = computed(() => [
  { value: 'lossless', label: t('pack.preset_lossless') },
  { value: 'raw', label: t('pack.preset_raw') },
  { value: 'rgb', label: t('pack.preset_rgb') },
  { value: 'custom', label: t('pack.preset_custom') },
]);
const packageFormat = ref<'pkg' | 'mpkg'>('pkg');
const packageFormats = [
  { value: 'pkg' as const, label: 'PKG · PKGV0005' },
  { value: 'mpkg' as const, label: 'MPKG · PKGM0019' },
];
const info = ref<Awaited<ReturnType<typeof inspect>>>();
const inspect = (path: string) => call('inspect_pack_directory', { path });

const hasGifInput = computed(() => inputs.value.some(path => /\.gif$/i.test(path)));
const totalInputBytes = computed(() => inputs.value.reduce((sum, path) => sum + (sizes.value[path] ?? 0), 0));
const activeOutputPath = computed(() => (tab.value === 'tex' ? outputDir.value : outputPath.value));
const progressPercent = computed(() => {
  const progress = packProgress.value;
  if (!progress || !progress.total || progress.total <= 0) return null;
  return Math.min(100, Math.max(0, Math.round((progress.current / progress.total) * 100)));
});
const canPack = computed(() =>
  isDesktop()
  && (tab.value === 'tex'
    ? !!inputs.value.length && !!outputDir.value
    : !!info.value?.fileCount && info.value.totalBytes <= 2147483647 && !!outputPath.value),
);

watch(
  () => settings['extract-path-manual'] || settings['extract-path'],
  fallback => {
    if (!outputDirTouched.value && fallback) {
      outputDir.value = fallback;
    }
  },
  { immediate: true },
);

function fileName(path: string) {
  return path.replace(/[\\/]+$/, '').split(/[\\/]/).pop() || path;
}

function fileExt(path: string) {
  const name = fileName(path);
  const dot = name.lastIndexOf('.');
  return dot > 0 ? name.slice(dot + 1) : '';
}

function removeInput(path: string) {
  inputs.value = inputs.value.filter(item => item !== path);
  delete sizes.value[path];
}

function clearInputs() {
  inputs.value = [];
  sizes.value = {};
}

function clearDirectory() {
  directoryRevision++;
  inputDir.value = '';
  info.value = undefined;
  inspectError.value = '';
  outputPath.value = '';
}

function dismissVerify() {
  verifyReport.value = null;
  verifyError.value = '';
}

async function addMedia(paths: string[]) {
  if (disposed || packJob.value || !paths.length) return;
  try {
    const entries = await call('collect_pack_media', { paths });
    if (disposed || packJob.value) return;
    if (!entries.length) {
      void notify(t('pack.no_media'), { duration: 3000 });
      return;
    }
    for (const entry of entries) sizes.value[entry.path] = entry.size;
    inputs.value = [...new Set([...inputs.value, ...entries.map(entry => entry.path)])];
  } catch (error) {
    if (!disposed) void notify(t('messages.select_file_error', { error: String(error) }));
  }
}

async function addMediaFolder() {
  const folder = await call('select_folder');
  if (folder) await addMedia([folder]);
}

async function chooseMedia() {
  const files = await selectFiles(mediaExtensions, true);
  if (files) await addMedia(Array.isArray(files) ? files : [files]);
}

async function chooseOutputDir() {
  const selected = await call('select_folder');
  if (selected) {
    outputDirTouched.value = true;
    outputDir.value = selected;
  }
}

async function chooseDirectory() {
  const path = await call('select_folder');
  if (!path) return;
  await loadDirectory(path);
}

async function loadDirectory(path: string) {
  if (disposed || packJob.value) return;
  const revision = ++directoryRevision;
  inputDir.value = path;
  info.value = undefined;
  inspectError.value = '';
  result.value = '';
  try {
    const inspected = await inspect(path);
    if (!disposed && revision === directoryRevision) info.value = inspected;
  } catch (error) {
    if (!disposed && revision === directoryRevision) inspectError.value = String(error);
  }
}

onMounted(async () => {
  if (!isDesktop()) return;
  let overDropzone = false;
  let supported = false;
  let dragToken = 0;
  const resetDrag = () => {
    dragToken++;
    overDropzone = supported = dragging.value = false;
  };
  watch([tab, packJob], resetDrag);
  stopDrag = await getCurrentWebview().onDragDropEvent(({ payload }) => {
    if (disposed) return;
    if (payload.type === 'leave' || packJob.value || !dropzone.value) {
      resetDrag();
      return;
    }
    const { x, y } = payload.position;
    const target = document.elementFromPoint(x / devicePixelRatio, y / devicePixelRatio);
    overDropzone = dropzone.value.contains(target);
    if (payload.type === 'enter') {
      const token = ++dragToken;
      const mode = tab.value;
      const paths = payload.paths;
      supported = mode === 'tex' && paths.some(path => mediaExtensions.includes(path.split('.').pop()?.toLowerCase() ?? ''));
      if (!supported && paths.length && (mode === 'tex' || paths.length === 1)) {
        void (async () => {
          for (const path of paths.slice(0, 32)) {
            if (disposed || token !== dragToken || mode !== tab.value || packJob.value) return;
            const file = await call('get_file_info', { path }).catch(() => null);
            if (disposed || token !== dragToken || mode !== tab.value || packJob.value) return;
            if (file?.is_dir) {
              supported = true;
              dragging.value = overDropzone;
              return;
            }
          }
        })();
      }
    }
    dragging.value = payload.type !== 'drop' && overDropzone && supported;
    if (payload.type !== 'drop') return;
    const inside = overDropzone;
    resetDrag();
    if (!inside) return;
    if (tab.value === 'tex') {
      void addMedia(payload.paths);
    } else {
      const paths = payload.paths;
      const token = dragToken;
      void (async () => {
        const file = paths.length === 1 ? await call('get_file_info', { path: paths[0] }).catch(() => null) : null;
        if (disposed || token !== dragToken || packJob.value || tab.value !== 'package') return;
        if (file?.is_dir) await loadDirectory(paths[0]);
        else void notify(t('pack.one_directory'), { duration: 3000 });
      })();
    }
  }).catch(() => undefined);
  if (disposed) stopDrag?.();
});

onUnmounted(() => {
  disposed = true;
  stopDrag?.();
});

watch([inputDir, packageFormat], () => {
  outputPath.value = inputDir.value ? inputDir.value.replace(/[\\/]$/, '') + '.' + packageFormat.value : '';
});

async function choosePackageOutput() {
  outputPath.value = (await selectPackOutput(packageFormat.value, outputPath.value)) || outputPath.value;
}

async function verifyPackage() {
  if (verifying.value) return;
  verifying.value = true;
  try {
    const path = await selectFiles(['pkg', 'mpkg'], false);
    if (typeof path !== 'string') return;
    verifyError.value = '';
    const report = await call('verify_package', { path });
    verifyReport.value = report;
  } catch (error) {
    verifyReport.value = null;
    verifyError.value = String(error);
  } finally {
    verifying.value = false;
  }
}

async function start() {
  result.value = '';
  lastOutput.value = '';
  try {
    if (tab.value === 'tex') {
      const options = {
        inputs: [...inputs.value],
        outputDir: outputDir.value,
        options: { format: Number(format.value), lz4: lz4.value, noGif: noGif.value },
        overwrite: conflict.value === 'overwrite',
        conflict: conflict.value,
      };
      const response = await runPack(jobId => call('pack_tex_files', { ...options, jobId }), options.inputs.join(', '), options.outputDir);
      result.value = formatPackBatchResult(
        t('pack.batch_result', { completed: response.completed, skipped: response.skipped, failed: response.errors.length }),
        response,
        t('buttons.cancel'),
      );
      lastOutput.value = response.completed > 0 || response.skipped > 0 ? outputDir.value : '';
    } else {
      const output = await selectPackOutput(packageFormat.value, outputPath.value);
      if (!output) return;
      outputPath.value = output;
      const options = { inputDir: inputDir.value, outputPath: output, format: packageFormat.value };
      const response = await runPack(
        jobId => call('pack_package_directory', { ...options, jobId }),
        options.inputDir,
        output.replace(/[\\/][^\\/]+$/, ''),
      );
      result.value = response.magic + ' · ' + response.entries + ' ' + t('resources.files')
        + '\n' + formatSizeReport(response.payload_bytes, response.output_bytes)
        + '\n' + t('pack.verified');
      lastOutput.value = output.replace(/[\\/][^\\/]+$/, '');
    }
  } catch (error) {
    result.value = String(error);
  }
}
</script>

<style scoped>
.pack-workbench-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 1rem;
  align-items: start;
}

.pack-input-panel {
  min-height: 18rem;
  max-height: calc(100vh - 8.5rem);
  transition:
    border-color var(--motion-interaction) var(--motion-ease),
    background-color var(--motion-interaction) var(--motion-ease),
    box-shadow var(--motion-interaction) var(--motion-ease);
}

@media (min-width: 1000px) {
  .pack-workbench-grid {
    grid-template-columns: minmax(0, 1.25fr) minmax(20rem, 23.5rem);
    align-items: start;
  }

  .pack-control-panel {
    position: sticky;
    top: 0;
  }

  .pack-input-panel {
    min-height: 28.5rem;
  }

  .pack-input-panel.is-package-mode {
    min-height: 18.5rem;
  }
}

.pack-input-panel.is-drag-over {
  border-color: var(--accent-fg);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--accent-color) 45%, transparent);
}

.pack-dropzone-empty {
  margin: 0.75rem;
  border-radius: 0.625rem;
  border: 1.5px dashed color-mix(in srgb, var(--border-color) 90%, transparent);
  transition:
    border-color var(--motion-interaction) var(--motion-ease),
    background-color var(--motion-interaction) var(--motion-ease);
}

.pack-input-panel:hover .pack-dropzone-empty,
.pack-input-panel.is-drag-over .pack-dropzone-empty {
  border-color: color-mix(in srgb, var(--accent-fg) 75%, transparent);
  background-color: color-mix(in srgb, var(--accent-wash) 45%, transparent);
}

.pack-drop-icon,
.pack-dir-badge {
  background-color: var(--accent-wash);
  border: 1px solid color-mix(in srgb, var(--accent-color) 28%, transparent);
}

.pack-drop-target {
  cursor: pointer;
}

.pack-drop-target:hover,
.pack-input-panel.is-drag-over .pack-drop-target {
  color: var(--accent-fg);
}

.pack-queue-list {
  max-height: calc(100vh - 15.5rem);
}

.pack-ext-tag {
  background-color: color-mix(in srgb, var(--bg-tertiary) 75%, transparent);
  color: var(--text-secondary);
}

.pack-clear-btn:hover:not(:disabled) {
  color: var(--danger-text);
}

.pack-stat-tile {
  background-color: color-mix(in srgb, var(--bg-tertiary) 42%, transparent);
  border: 1px solid var(--border-subtle);
}

.pack-status-pill {
  display: inline-flex;
  align-items: center;
  padding: 0.175rem 0.55rem;
  border-radius: 999px;
  font-size: 0.75rem;
  font-weight: 500;
  line-height: 1.3;
}

.pack-status-pill.is-ok {
  color: var(--green-button-text);
  background-color: color-mix(in srgb, var(--green-button-text) 16%, transparent);
  border: 1px solid color-mix(in srgb, var(--green-button-text) 32%, transparent);
}

.pack-status-pill.is-muted {
  color: var(--text-secondary);
  background-color: color-mix(in srgb, var(--text-secondary) 14%, transparent);
}

.pack-alert-box {
  background-color: color-mix(in srgb, var(--danger-bg) 14%, transparent);
  border: 1px solid color-mix(in srgb, var(--danger-text) 35%, transparent);
}

.pack-result-box {
  background-color: color-mix(in srgb, var(--bg-tertiary) 48%, transparent);
  border: 1px solid var(--border-subtle);
}

.pack-setting-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
  padding-top: 0.75rem;
  border-top: 1px solid var(--border-subtle);
  font-size: 0.875rem;
}
</style>

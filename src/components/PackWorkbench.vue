<template>
  <section class="page" id="packing-workbench">
    <div class="max-w-2xl xl:max-w-3xl mx-auto space-y-4">
      <div class="flex items-center justify-between gap-2 mb-6">
        <h2 class="page-heading h-9 flex items-center text-2xl font-bold leading-none"><span>{{ t('pack.title') }}</span></h2>
        <button type="button" class="glass-effect rounded-md px-3 py-2 text-sm" :disabled="!!packJob || verifying" @click="verifyPackage">{{ t('pack.verify') }}</button>
      </div>
      <div class="glass-effect grid grid-cols-2 gap-1 rounded-lg p-1" role="group" :aria-label="t('pack.title')">
        <button v-for="mode in ['tex','package'] as const" :key="mode" type="button" class="theme-btn pack-tab rounded-md py-2.5 flex items-center justify-center gap-2" :aria-pressed="tab === mode" :disabled="!!packJob" @click="tab=mode">
          <svg v-if="mode === 'tex'" class="w-5 h-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true"><rect x="3" y="3" width="18" height="18" rx="3"/><circle cx="9" cy="9" r="2"/><path d="m3 17 5-5 4 4 4-4 5 5"/></svg>
          <svg v-else class="w-5 h-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true"><path d="M3 7 12 2l9 5v10l-9 5-9-5zM3 7l9 5 9-5M12 12v10"/></svg>
          {{ t(mode === 'tex' ? 'pack.media' : 'pack.directory') }}
        </button>
      </div>
      <div class="space-y-4">
        <template v-if="tab === 'tex'">
          <div ref="dropzone" class="settings-glass pack-dropzone rounded-xl border-2 border-dashed border-[var(--border-color)] px-5 py-6 text-center" :class="{ 'is-drag-over': dragging }">
            <button type="button" class="pack-drop-target w-full flex flex-col items-center gap-3" :disabled="!!packJob" @click="chooseMedia">
              <svg class="w-10 h-10 text-[var(--accent-fg)]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="3" y="5" width="15" height="15" rx="3"/><path d="m3 16 5-5 3 3 3-3 4 4M18 2v6m-3-3h6"/><circle cx="8" cy="9" r="1"/></svg>
              <span class="text-base font-medium">{{ t('pack.drop_media') }}</span>
              <span class="text-xs text-[var(--text-secondary)]">PNG · JPG · WebP · BMP · GIF · MP4</span>
            </button>
            <button type="button" class="glass-effect rounded-md px-4 py-2 mt-4 text-sm" :disabled="!!packJob" @click="addMediaFolder">{{ t('pack.choose_directory') }}</button>
          </div>
          <ul v-if="inputs.length" class="max-h-52 overflow-y-auto space-y-2">
            <li v-for="path in inputs" :key="path" class="flex items-center gap-2 text-sm glass-effect p-2 rounded-lg">
              <ExtractFilePreview :path="path" />
              <span class="grow min-w-0 truncate" :title="path">{{ path.split(/[\\/]/).pop() }}</span>
              <span class="text-xs uppercase text-[var(--text-secondary)]">{{ path.split('.').pop() }}</span>
              <span class="text-xs tabular-nums">{{ formatSize(sizes[path]) }}</span>
              <button class="px-2" :disabled="!!packJob" aria-label="Remove" @click="inputs=inputs.filter(item=>item!==path)">×</button>
            </li>
          </ul>
          <div class="settings-glass rounded-xl px-4 py-3 space-y-3" :inert="!!packJob">
          <div class="flex flex-wrap items-center justify-between gap-3 text-sm font-medium"><span>{{ t('pack.preset') }}</span><GlassDropdown v-model="preset" :label="t('pack.preset')" :options="presets" /></div>
          <div class="flex flex-wrap items-center justify-between gap-3 text-sm font-medium">
            <span>{{ t('pack.pixel_format') }}</span>
            <GlassDropdown v-model="format" :label="t('pack.pixel_format')" :options="formats" />
          </div>
          <div class="pack-setting-row"><span>{{ t('pack.lz4') }}</span><label class="toggle-switch"><input type="checkbox" v-model="lz4" :disabled="!!packJob" :aria-label="t('pack.lz4')"><span class="toggle-slider"></span></label></div>
          <div v-if="inputs.some(path=>/\.gif$/i.test(path))" class="pack-setting-row"><span>{{ t('pack.first_frame') }}</span><label class="toggle-switch"><input type="checkbox" v-model="noGif" :disabled="!!packJob" :aria-label="t('pack.first_frame')"><span class="toggle-slider"></span></label></div>
          <div class="pack-setting-row"><span>{{ t('pack.conflicts') }}</span><GlassDropdown v-model="conflict" :label="t('pack.conflicts')" :options="conflicts" /></div>
          <p class="text-xs text-[var(--text-secondary)] leading-relaxed">{{ t('pack.limitations') }}</p>
          </div>
          <div class="settings-glass rounded-xl p-4 space-y-2">
            <div class="flex items-center justify-between gap-2"><span class="text-sm font-medium">{{ t('pack.output') }}</span><button class="glass-effect rounded-md px-3 py-1.5 text-sm" :disabled="!!packJob" @click="chooseOutputDir">{{ t('buttons.change') }}</button></div>
            <button class="glass-effect rounded-md px-3 py-2 w-full text-left break-all text-sm" :disabled="!!packJob" @click="chooseOutputDir">{{ outputDir || t('pack.output') }}</button>
          </div>
        </template>
        <template v-else>
          <button ref="dropzone" type="button" class="settings-glass pack-dropzone w-full rounded-xl px-5 py-8 border-2 border-dashed border-[var(--border-color)] flex flex-col items-center gap-3" :class="{ 'is-drag-over': dragging }" :disabled="!!packJob" @click="chooseDirectory">
            <svg class="w-10 h-10 text-[var(--accent-fg)]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 7h7l2 3h9v9H3zM3 7V5h7l2 2h9v3"/></svg>
            <span class="text-base font-medium">{{ t('pack.drop_directory') }}</span><span v-if="inputDir" class="break-all text-xs text-[var(--text-secondary)]">{{ inputDir }}</span>
          </button>
          <div class="settings-glass rounded-xl p-4 space-y-3" :inert="!!packJob">
          <dl v-if="info" class="wallpaper-metadata grid gap-2 text-sm">
            <div><dt>{{ t('resources.files') }}</dt><dd>{{ info.fileCount }}</dd></div>
            <div><dt>{{ t('resources.size') }}</dt><dd>{{ formatSize(info.totalBytes) }}</dd></div>
            <div><dt>scene.json</dt><dd>{{ info.hasSceneJson ? '✓' : '—' }}</dd></div>
            <div><dt>project.json</dt><dd>{{ info.hasProjectJson ? '✓' : '—' }}</dd></div>
          </dl>
          <p v-if="info && (!info.fileCount || info.totalBytes > 2147483647)" class="text-[var(--danger-text)] text-sm">{{ t('pack.invalid_directory') }}</p>
          <div class="flex flex-wrap items-center justify-between gap-3 text-sm font-medium"><span>{{ t('pack.format') }}</span><GlassDropdown v-model="packageFormat" :label="t('pack.format')" :options="packageFormats" /></div>
          </div>
          <div class="settings-glass rounded-xl p-4 space-y-2">
            <div class="flex items-center justify-between gap-2"><span class="text-sm font-medium">{{ t('pack.save_as') }}</span><button class="glass-effect rounded-md px-3 py-1.5 text-sm" :disabled="!!packJob || !inputDir" @click="choosePackageOutput">{{ t('buttons.change') }}</button></div>
            <button class="glass-effect rounded-md px-3 py-2 w-full text-left break-all text-sm" :disabled="!!packJob || !inputDir" @click="choosePackageOutput">{{ outputPath || t('pack.save_as') }}</button>
          </div>
        </template>
        <div v-if="packJob" class="settings-glass rounded-xl p-4 space-y-2">
          <progress v-if="packProgress" class="w-full" :value="packProgress.current" :max="packProgress.total" />
          <p class="text-xs break-all">{{ packProgress?.entryPath }}</p>
          <button class="glass-effect rounded-md px-4 py-2" @click="cancelPack">{{ t('buttons.cancel') }}</button>
        </div>
        <button v-else class="btn-blue w-full rounded-lg py-3" :disabled="!canPack" @click="start">{{ t('pack.start') }}</button>
        <p v-if="result" role="status" class="settings-glass rounded-lg p-3 text-sm whitespace-pre-wrap break-all">{{ result }}</p>
        <button v-if="lastOutput" class="btn-green w-full rounded-lg px-4 py-3" @click="openFolder(lastOutput)">{{ t('buttons.open_extract_folder') }}</button>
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
import { cancelPack, formatPackBatchResult, formatSizeReport, mediaExtensions, packJob, packProgress, runPack, selectPackOutput } from '../lib/packing';
import GlassDropdown from './GlassDropdown.vue';
const tab = ref<'tex'|'package'>('tex');
const inputs = ref<string[]>([]);
const sizes = ref<Record<string,number>>({});
const dropzone = ref<HTMLElement>();
const dragging = ref(false);
let stopDrag: (() => void) | undefined;
let disposed = false;
let directoryRevision = 0;
const outputDir = ref('');
const inputDir = ref('');
const outputPath = ref('');
const lastOutput = ref('');
const result = ref('');
const verifying = ref(false);
const format = ref('0');
const formats = ['RGBA8888','RGB888','RG88','R8'].map((label,i)=>({label,value:['0','1','8','9'][i]}));
const lz4 = ref(true), noGif = ref(false);
const conflict = ref<'skip'|'overwrite'|'rename'>('skip');
const conflicts = computed(() => [
  { value: 'skip' as const, label: t('pack.skip') }, { value: 'overwrite' as const, label: t('pack.overwrite') }, { value: 'rename' as const, label: t('pack.rename') }
]);
const preset = computed({
  get: () => noGif.value ? 'custom' : format.value === '0' ? lz4.value ? 'lossless' : 'raw' : format.value === '1' && lz4.value ? 'rgb' : 'custom',
  set: value => {
    if (value === 'custom') return;
    format.value = value === 'rgb' ? '1' : '0';
    lz4.value = value !== 'raw';
    noGif.value = false;
  }
});
const presets = computed(() => [
  { value: 'lossless', label: t('pack.preset_lossless') }, { value: 'raw', label: t('pack.preset_raw') },
  { value: 'rgb', label: t('pack.preset_rgb') }, { value: 'custom', label: t('pack.preset_custom') }
]);
const packageFormat = ref<'pkg'|'mpkg'>('pkg');
const packageFormats = [{value:'pkg' as const,label:'PKG · PKGV0005'}, {value:'mpkg' as const,label:'MPKG · PKGM0019'}];
const info = ref<Awaited<ReturnType<typeof inspect>>>();
const inspect = (path: string) => call('inspect_pack_directory',{path});
const canPack = computed(()=>isDesktop() && (tab.value==='tex' ? !!inputs.value.length && !!outputDir.value : !!info.value?.fileCount && info.value.totalBytes<=2147483647 && !!outputPath.value));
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
  const folder=await call('select_folder');
  if (folder) await addMedia([folder]);
}
async function chooseMedia() {
  const files = await selectFiles(mediaExtensions,true);
  if (files) await addMedia(Array.isArray(files)?files:[files]);
}
async function chooseOutputDir() { outputDir.value = await call('select_folder') || outputDir.value; }
async function chooseDirectory() {
  const path = await call('select_folder');
  if (!path) return;
  await loadDirectory(path);
}
async function loadDirectory(path: string) {
  if (disposed || packJob.value) return;
  const revision = ++directoryRevision;
  inputDir.value=path;info.value=undefined;result.value='';
  try {
    const inspected = await inspect(path);
    if (!disposed && revision === directoryRevision) info.value = inspected;
  } catch (error) {
    if (!disposed && revision === directoryRevision) result.value = String(error);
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
  }).catch(()=>undefined);
  if (disposed) stopDrag?.();
});
onUnmounted(()=>{ disposed=true; stopDrag?.(); });
watch([inputDir,packageFormat],()=>{ outputPath.value=inputDir.value ? inputDir.value.replace(/[\\/]$/,'')+'.'+packageFormat.value : ''; });
async function choosePackageOutput() { outputPath.value=await selectPackOutput(packageFormat.value,outputPath.value) || outputPath.value; }
async function verifyPackage() {
  if (verifying.value) return;
  verifying.value = true;
  try {
    const path = await selectFiles(['pkg', 'mpkg'], false);
    if (typeof path !== 'string') return;
    const report = await call('verify_package', { path });
    result.value = `${t('pack.verified')} · ${report.magic} · ${report.entries} ${t('resources.files')} · ${formatSize(report.bytes)}\nSHA-256 ${report.sha256}`;
  } catch (error) { result.value = String(error); }
  finally { verifying.value = false; }
}
async function start() {
  result.value='';lastOutput.value='';
  try {
    if (tab.value==='tex') {
      const options = { inputs: [...inputs.value], outputDir: outputDir.value, options: { format: Number(format.value), lz4: lz4.value, noGif: noGif.value }, overwrite: conflict.value === 'overwrite', conflict: conflict.value };
      const response=await runPack(jobId=>call('pack_tex_files',{...options,jobId}), options.inputs.join(', '), options.outputDir);
      result.value=formatPackBatchResult(
        t('pack.batch_result',{completed:response.completed,skipped:response.skipped,failed:response.errors.length}),
        response,
        t('buttons.cancel'),
      );
      lastOutput.value=response.completed > 0 || response.skipped > 0 ? outputDir.value : '';
    } else {
      const output=await selectPackOutput(packageFormat.value,outputPath.value);
      if (!output) return;
      outputPath.value=output;
      const options = { inputDir: inputDir.value, outputPath: output, format: packageFormat.value };
      const response=await runPack(jobId=>call('pack_package_directory',{...options,jobId}), options.inputDir, output.replace(/[\\/][^\\/]+$/,''));
      result.value=response.magic+' · '+response.entries+' '+t('resources.files') + '\n' + formatSizeReport(response.payload_bytes, response.output_bytes) + '\n' + t('pack.verified');lastOutput.value=output.replace(/[\\/][^\\/]+$/,'');
    }
  } catch(error) { result.value=String(error); }
}
</script>

<style scoped>
.pack-tab[aria-pressed="true"] {
  background: var(--accent-color);
  color: var(--accent-text);
}
.pack-setting-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
  padding-top: .75rem;
  border-top: 1px solid var(--border-subtle);
  font-size: .875rem;
}
.pack-dropzone {
  transition: color var(--motion-interaction) var(--motion-ease),
    background-color var(--motion-interaction) var(--motion-ease),
    border-color var(--motion-interaction) var(--motion-ease);
}
.pack-dropzone:hover, .pack-dropzone.is-drag-over, .pack-dropzone:focus-within {
  border-color: var(--accent-fg);
}
.pack-dropzone.is-drag-over {
  color: var(--glass-hover-text, var(--accent-fg)) !important;
  background-color: var(--glass-hover-surface, var(--bg-tertiary)) !important;
}
.pack-drop-target:hover, .pack-dropzone.is-drag-over .pack-drop-target {
  color: var(--accent-fg);
}
</style>

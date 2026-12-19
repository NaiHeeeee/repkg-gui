<template>
  <dialog ref="dialog" class="browser m-auto w-[94vw] max-w-7xl rounded-2xl shadow-2xl" :class="{ loaded: version }" aria-labelledby="resource-title" @close="resourceSource = undefined">
    <div class="flex items-center gap-3">
      <h2 id="resource-title" class="truncate grow font-semibold" :title="source.name">{{ t('resources.browse') }} · {{ source.name }}</h2>
      <button type="button" class="btn-close grid h-9 w-9 shrink-0 place-items-center rounded-lg text-[var(--text-secondary)] hover:bg-[var(--bg-tertiary)]" :aria-label="t('resources.close')" :title="t('resources.close')" @click="dialog?.close()">
        <svg class="w-4 h-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
      </button>
    </div>
    <p v-if="error || !version" class="py-8">{{ error || t('resources.loading') }}</p>
    <template v-else>
      <div class="filters my-3 text-sm">
        <div class="flex items-center gap-2">
          <label class="relative flex items-center grow min-w-0">
            <svg class="absolute left-2.5 z-10 pointer-events-none" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>
            </svg>
            <input ref="search" v-model="query" type="search" class="block h-9 w-full min-w-0 pl-8 pr-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm focus:outline-none focus:ring-2 focus:ring-[var(--accent-fg)]" :placeholder="t('resources.search')" :aria-label="t('resources.search')">
          </label>
          <button class="sort-btn h-9 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm inline-flex items-center gap-1.5" :aria-pressed="onlyChecked" @click="onlyChecked = !onlyChecked">{{ t('resources.selected') }} <small>{{ checked.size }}</small></button>
          <button class="h-9 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm transition-colors" :disabled="!query && kind === 'all' && !onlyChecked" @click="reset">{{ t('resources.reset') }}</button>
        </div>
        <div class="flex flex-wrap gap-1.5 mt-2">
          <button v-for="type in types" :key="type" class="sort-btn h-9 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm inline-flex items-center gap-1.5" :aria-pressed="kind === type"
            :disabled="type !== 'all' && !counts[type] && kind !== type" @click="kind = kind === type ? 'all' : type">
            {{ t(('resources.' + type) as TranslationKey) }} <small>{{ counts[type] || 0 }}</small>
          </button>
        </div>
      </div>
      <div class="workspace text-sm">
        <nav class="pane">
          <h3>{{ t('resources.folders') }}</h3>
          <div class="scroll">
            <button v-for="dir in folders" :key="dir.path" :title="dir.path || t('resources.root')" :aria-pressed="folder === dir.path"
              class="row flex items-center gap-2" :style="{ paddingInlineStart: 10 + dir.depth * 11 + 'px' }" @click="folder = dir.path">
              <svg class="shrink-0" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" aria-hidden="true"><path d="M2 6a2 2 0 0 1 2-2h6l3 3h7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2z"/></svg>
              <span class="truncate">{{ dir.name || t('resources.root') }}</span>
            </button>
          </div>
        </nav>
        <section class="pane">
          <h3>
            <input type="checkbox" :checked="!!results.length && selectedCount === results.length"
              :indeterminate="selectedCount > 0 && selectedCount < results.length" :disabled="!results.length"
              :aria-label="t('resources.select')" :title="t('resources.select')" @change="toggleResults">
            <span class="grow truncate" :title="folder">{{ t('resources.files') }} · {{ results.length }}</span>
            <span>{{ t('resources.size') }}</span>
          </h3>
          <div ref="list" class="scroll">
            <p v-if="!results.length" class="muted p-4 text-center">{{ t('resources.empty') }}</p>
            <div v-for="item in results.slice(page*100, page*100+100)" :key="item.index" class="file-line flex items-center">
              <input v-model="checked" type="checkbox" :value="item.index" :aria-label="item.path">
              <button class="row flex items-center gap-2" :aria-pressed="current === item.index" :title="item.path" @click="current = item.index">
                <span class="min-w-0 grow">
                  <span class="block truncate">{{ item.name }}</span>
                  <small v-if="item.parent !== folder" class="block truncate muted">{{ item.parent.slice(folder.length) }}</small>
                </span>
                <small class="shrink-0 muted tabular-nums">{{ sizeLabel(item.size) }}</small>
              </button>
            </div>
          </div>
          <div v-if="results.length > 100" class="flex items-center justify-center gap-4 py-1">
            <button class="wallpaper-page-button glass-effect rounded-md" :disabled="!page" @click="page--" :aria-label="t('wallpapers.previous')">
              <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M15 6l-6 6 6 6"/></svg>
            </button>{{ page+1 }} / {{ Math.ceil(results.length/100) }}
            <button class="wallpaper-page-button glass-effect rounded-md" :disabled="(page+1)*100 >= results.length" @click="page++" :aria-label="t('wallpapers.next')">
              <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 6l6 6-6 6"/></svg>
            </button>
          </div>
        </section>
        <aside class="pane">
          <h3>{{ t('resources.panel') }} <span v-if="active" class="ml-auto">#{{ active.index+1 }} · {{ sizeLabel(active.size) }}</span></h3>
          <div v-if="!active" class="empty muted">
            <svg width="36" height="36" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true"><rect x="3" y="4" width="18" height="16" rx="3"/><path d="M3 16l5-5 5 5 3-3 5 5"/><circle cx="15" cy="9" r="1.5"/></svg>
            {{ t('resources.preview') }}
          </div>
          <div v-else class="scroll preview">
          <p class="break-all font-medium" :title="active.path">{{ active.name }}</p>
          <p class="muted break-all text-xs mt-1 mb-3">{{ active.parent || '/' }}</p>
          <video v-if="url && player === 'video'" :key="url" :src="url" class="w-full max-h-[35vh] rounded-lg bg-black" controls playsinline preload="metadata" @error="mediaFailed" />
          <audio v-else-if="url && player === 'audio'" :key="url" :src="url" class="w-full" controls preload="metadata" @error="mediaFailed" />
          <img v-else-if="url" :src="url" :alt="active?.path" class="w-full object-contain">
          <pre v-else class="whitespace-pre-wrap break-all text-xs">{{ message }}</pre>
          </div>
          <button v-if="active?.kind === 'tex'" class="btn-blue h-9 px-4 rounded-lg self-center my-2" :disabled="extractionBusy" @click="extract([active.index])">{{ t('resources.convert') }}</button>
        </aside>
      </div>
      <footer class="flex flex-wrap items-center gap-2 text-sm">
        <button class="h-9 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm transition-colors" :disabled="!results.length || selectedCount === results.length" @click="toggleResults">{{ t('resources.select') }} ({{ results.length }})</button>
        <button class="h-9 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm transition-colors" :disabled="!checked.size" @click="checked.clear()">{{ t('resources.clear') }}</button>
        <button v-if="lastOutput" class="h-9 px-3 rounded-lg btn-green" @click="openExtractPath(lastOutput)">{{ t('buttons.open_extract_folder') }}</button>
        <div class="ml-auto flex gap-2">
          <button v-if="textures.length" class="btn-purple h-9 px-3 rounded-lg" :disabled="extractionBusy" @click="extract(textures)">{{ t('resources.batch') }} ({{ textures.length }})</button>
          <button class="btn-blue rounded-lg px-4 h-9" :disabled="!checked.size || extractionBusy" @click="extract()">{{ t('resources.export') }} ({{ checked.size }})</button>
        </div>
      </footer>
    </template>
  </dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, ref, shallowRef, watch } from 'vue';
import { t, type TranslationKey } from '../i18n';
import { call, convertFileSrc } from '../lib/desktop';
import { previewMime } from '../lib/extract-preview';
import { openExtractPath, resourceSource, extractionBusy, extractWallpaper, extractPackages, type PackageFile } from '../lib/extraction';
import { joinPath, type Wallpaper } from '../lib/workshop';

const { source } = defineProps<{ source: Wallpaper | PackageFile }>();
const path = 'id' in source ? joinPath(source.path ?? '', 'scene.pkg') : source.path;
const dialog = ref<HTMLDialogElement>();
const search = ref<HTMLInputElement>();
const list = ref<HTMLDivElement>();
function sizeLabel(bytes: number) {
  if (bytes < 1024) return bytes + ' B';
  return bytes < 1048576 ? (bytes/1024).toFixed(1) + ' KiB' : (bytes/1048576).toFixed(1) + ' MiB';
}
const types = ['all','image','tex','audio','video','text','other'];
const entries = shallowRef<{ index: number; name: string; parent: string; path: string; kind: string; size: number }[]>([]);
const version = ref('');
const lastOutput = ref('');
const error = ref('');
const query = ref('');
const folder = ref('');
const kind = ref('all');
const page = ref(0);
const current = ref(-1);
const active = computed(() => entries.value[current.value]);
const checked = ref(new Set<number>());
const textures = computed(() => [...checked.value].filter(i => entries.value[i]?.kind === 'tex'));
const onlyChecked = ref(false);
const player = ref('');
const url = ref('');
const message = ref(t('resources.preview'));
const folders = computed(() => {
  const dirs = new Set(['']);
  for (const entry of entries.value) {
    for (let i = entry.path.lastIndexOf('/'); i > 0; i = entry.path.lastIndexOf('/', i-1)) {
      const dir = entry.path.slice(0, i+1);
      if (dirs.has(dir)) break;
      dirs.add(dir);
    }
  }
  return [...dirs].sort().map(path => {
    const parts = path.split('/').filter(Boolean);
    return { path, name: parts.at(-1), depth: Math.min(5, Math.max(0, parts.length - 1)) };
  });
});
const filtered = computed(() => {
  const term = query.value.trim().toLowerCase();
  return entries.value.filter(e => e.path.startsWith(folder.value) && (!onlyChecked.value || checked.value.has(e.index))
    && e.path.toLowerCase().includes(term));
});
const counts = computed(() => {
  const totals: Record<string, number> = { all: filtered.value.length };
  for (const item of filtered.value) totals[item.kind] = (totals[item.kind] || 0) + 1;
  return totals;
});
const results = computed(() => kind.value === 'all' ? filtered.value : filtered.value.filter(e => e.kind === kind.value));
const selectedCount = computed(() => results.value.filter(e => checked.value.has(e.index)).length);
function toggleResults() {
  const next = new Set(checked.value);
  const remove = selectedCount.value === results.value.length;
  for (const item of results.value) {
    if (remove) next.delete(item.index);
    else next.add(item.index);
  }
  checked.value = next;
}
watch([results, page], () => { if (list.value) list.value.scrollTop = 0; });
watch(results, () => {
  page.value = 0;
  if (!results.value.some(e => e.index === current.value)) current.value = -1;
});
function reset() {
  kind.value = 'all';
  query.value = '';
  onlyChecked.value = false;
}
function mediaFailed(event: Event) {
  if ((event.target as HTMLMediaElement).src !== url.value) return;
  message.value = t('resources.unsupported');
  if (url.value.startsWith('blob:')) URL.revokeObjectURL(url.value);
  url.value = '';
}
onMounted(async () => {
  dialog.value?.showModal();
  try {
    const data = await call('list_resources', { path });
    entries.value = data.entries.map((e,index) => {
      const offset = e.path.lastIndexOf('/') + 1;
      return { ...e, index, name: e.path.slice(offset), parent: e.path.slice(0, offset) };
    });
    version.value = data.version;
    await nextTick();
    search.value?.focus({ preventScroll: true });
    try { lastOutput.value = localStorage.getItem('resource-export:' + data.version) ?? ''; }
    catch { lastOutput.value = ''; }
  } catch (e) { error.value = String(e); }
});

let pending = Promise.resolve();
watch(active, (entry, _, cleanup) => {
  if (!entry) return;
  const token = crypto.randomUUID();
  let opened = false;
  const release = () => call('close_resource_media', { token }).catch(() => {});
  const controller = new AbortController();
  const signal = controller.signal;
  cleanup(() => {
    controller.abort();
    if (opened) void release();
    if (url.value.startsWith('blob:')) URL.revokeObjectURL(url.value);
    player.value = '';
    url.value = '';
  });
  message.value = t('resources.loading');
  pending = pending.then(async () => {
    if (signal.aborted) return;
    const args = { path, version: version.value, index: entry.index };
    if (['tex', 'video', 'audio'].includes(entry.kind)) {
      opened = await call('open_resource_media', { ...args, token });
      if (opened) {
        if (signal.aborted) return release();
        player.value = entry.kind === 'audio' ? 'audio' : 'video';
        url.value = convertFileSrc('resource-' + token, 'workshop-preview');
        return;
      }
    }
    const response = await call('preview_resource', args);
    if (signal.aborted) return;
    const bytes = new Uint8Array(response);
    if (entry.kind === 'text') {
      message.value = new TextDecoder().decode(bytes) + (entry.size > bytes.length ? '\n… ' + t('resources.truncated') : '');
      return;
    }
    const type = previewMime(bytes);
    if (!type) throw Error();
    const blob = new Blob([bytes], { type });
    if (type === 'video/mp4') player.value = 'video';
    url.value = URL.createObjectURL(blob);
  }).catch(() => { if (!signal.aborted) message.value = t('resources.unavailable'); });
});

function extract(media?: number[]) {
  const selection = { version: version.value, indices: media ?? [...checked.value], mediaOnly: !!media };
  dialog.value?.close();
  if ('id' in source) void extractWallpaper(source, selection);
  else void extractPackages([source], selection);
}
</script>

<style scoped>
.browser { padding:16px 20px; }
.browser.loaded[open] { display:flex; flex-direction:column; height:min(90vh, 940px); }
.workspace { display:grid; flex:1; min-height:170px; grid-template-columns:minmax(0,20fr) minmax(0,42fr) minmax(0,38fr); grid-template-rows:minmax(0,1fr); gap:10px; }
.pane { display:flex; flex-direction:column; min-width:0; overflow:hidden; border-radius:12px; border:1px solid var(--border-color); background:color-mix(in srgb,var(--bg-tertiary) 52%,transparent); }
.pane h3 { display:flex; align-items:center; gap:12px; font-size:13px; color:var(--text-secondary); padding:0 12px; flex:none; height:38px; font-weight:600; border-bottom:1px solid var(--border-color); }
.scroll { flex:1; overflow:auto; padding:4px; }
.file-line { gap:4px; padding-left:8px; }
.pane input { width:15px; height:15px; flex:none; cursor:pointer; }
.muted { color:var(--text-secondary); }
.preview { padding:14px; }
.empty { flex:1; display:flex; align-items:center; justify-content:center; gap:12px; flex-direction:column; text-align:center; }
.row[aria-pressed=true] { color:var(--accent-fg); background:var(--accent-wash); }
footer { margin-top:12px; }
@media (max-width:950px), (max-height:680px) {
  .browser { padding:10px 12px; }
  .browser.loaded[open] { height:94vh; }
  .workspace { gap:6px; }
  .filters { margin:6px 0 8px; }
  .filters button, footer button { padding-inline:8px; }
  footer { margin-top:8px; }
}
.row { width:100%; padding: .55rem; text-align:left; border-radius:.5rem; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; }
.row:hover:not([aria-pressed=true]) { background:color-mix(in srgb, currentColor 10%, transparent); }
.sort-btn small { font-variant-numeric:tabular-nums; opacity:.8; }
.glass-effect:disabled { opacity:.5; cursor:not-allowed; }
section .row { min-width:0; }
dialog { overflow-y:auto; }
</style>

<template>
  <div id="home" ref="home" class="page">
      <div class="flex flex-wrap justify-between items-start gap-x-4 gap-y-2 mb-6">
          <h2 class="page-heading h-9 inline-flex shrink-0 items-center text-2xl font-bold leading-none"><span>{{ t('extract.local_wallpapers') }}</span></h2>
          <div class="ml-auto grid min-w-0 max-w-full grid-cols-[auto_minmax(0,auto)_auto] items-center gap-2">
            <button id="refresh-wallpapers" @click="refresh" :disabled="refreshing" :title="t('buttons.reload')" :aria-label="t('buttons.reload')"
                class="inline-grid size-9 shrink-0 place-items-center glass-effect hover:bg-[var(--bg-tertiary)] rounded-md transition-colors">
                <svg :class="{ 'refresh-icon-spinning': refreshing }" class="w-4 h-4 text-[var(--text-primary)]" xmlns="http://www.w3.org/2000/svg"
                    fill="none" viewBox="0 0 24 24" stroke-width="1.5" stroke="currentColor">
                    <path stroke-linecap="round" stroke-linejoin="round"
                        d="M16.023 9.348h4.992v-.001M2.985 19.644v-4.992m0 0h4.992m-4.993 0l3.181 3.183a8.25 8.25 0 0013.803-3.7M4.031 9.865a8.25 8.25 0 0113.803-3.7l3.181 3.182m0-4.991v4.99" />
                </svg>
            </button>
            <div class="relative min-w-0 w-full">
                <svg class="search-icon absolute left-2 top-1/2 transform -translate-y-1/2 w-4 h-4 text-[var(--text-secondary)]"
                    xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="1.5"
                    stroke="currentColor">
                    <path stroke-linecap="round" stroke-linejoin="round"
                        d="M21 21l-5.197-5.197m0 0A7.5 7.5 0 105.196 5.196a7.5 7.5 0 0010.607 10.607z" />
                </svg>
                <input type="text" id="search-wallpapers" size="1" v-model="search"
                    class="block h-9 w-full pl-8 pr-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm focus:outline-none focus:ring-2 focus:ring-[var(--accent-fg)]"
                    :placeholder="t('search.placeholder')" :aria-label="t('search.placeholder')">
            </div>
            <div class="flex items-center gap-2">
              <div class="relative flex-auto">
                  <button id="content-rating-filter-btn" @click.stop="filterOpen = !filterOpen" :aria-expanded="filterOpen"
                      class="h-9 w-full px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm flex items-center justify-center space-x-1 whitespace-nowrap">
                      <svg class="w-4 h-4 text-[var(--text-primary)]" xmlns="http://www.w3.org/2000/svg"
                          fill="none" viewBox="0 0 24 24" stroke-width="1.5" stroke="currentColor">
                          <path stroke-linecap="round" stroke-linejoin="round"
                              d="M10.5 6h9.75M10.5 6a1.5 1.5 0 11-3 0m3 0a1.5 1.5 0 10-3 0M3.75 6H7.5m3 12h9.75m-9.75 0a1.5 1.5 0 11-3 0m3 0a1.5 1.5 0 10-3 0m-3.75 0H7.5m9-6h3.75m-3.75 0a1.5 1.5 0 11-3 0m3 0a1.5 1.5 0 10-3 0m-9.75 0h9.75" />
                      </svg>
                      <span >{{ t('content_rating.label') }}</span>
                      <svg id="content-rating-arrow" :class="{ 'rotate-180': filterOpen }"
                          class="w-3 h-3 text-[var(--text-secondary)] transition-transform duration-200"
                          xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24"
                          stroke-width="1.5" stroke="currentColor">
                          <path stroke-linecap="round" stroke-linejoin="round"
                              d="M19.5 8.25l-7.5 7.5-7.5-7.5" />
                      </svg>
                  </button>
                  <div id="content-rating-dropdown" v-show="filterOpen" @click.stop
                      class="glass-dropdown-menu absolute right-0 top-full mt-1 min-w-full rounded-lg shadow-xl z-30">
                      <div class="p-2 space-y-1">
                          <label
                              class="flex items-center space-x-2 p-2 hover:bg-[var(--bg-tertiary)] rounded cursor-pointer">
                              <input type="checkbox" class="content-rating-checkbox" v-model="ratings" value="everyone">
                              <span class="text-sm">{{ t('content_rating.everyone') }}</span>
                          </label>
                          <label
                              class="flex items-center space-x-2 p-2 hover:bg-[var(--bg-tertiary)] rounded cursor-pointer">
                              <input type="checkbox" class="content-rating-checkbox" v-model="ratings" value="questionable">
                              <span class="text-sm">{{ t('content_rating.questionable') }}</span>
                          </label>
                          <label
                              class="flex items-center space-x-2 p-2 hover:bg-[var(--bg-tertiary)] rounded cursor-pointer">
                              <input type="checkbox" class="content-rating-checkbox" v-model="ratings" value="mature">
                              <span class="text-sm">{{ t('content_rating.mature') }}</span>
                          </label>
                      </div>
                  </div>
              </div>
              <GlassDropdown v-model="typeFilter" :label="t('library.type')" :options="typeOptions" class="flex-auto [&>button]:w-full [&>button]:justify-center" />
            </div>
            <div class="col-start-2 flex min-w-0 flex-wrap items-center justify-end gap-2">
              <GlassDropdown v-model="collectionFilter" :label="t('collections.title')" :options="collectionOptions" />
              <GlassDropdown v-model="tagFilter" :label="t('collections.tags')" :options="tagOptions" />
              <button type="button" @click="toggleSelectionMode" :aria-pressed="multiSelect" class="sort-btn h-9 shrink-0 px-3 glass-effect rounded-md text-sm whitespace-nowrap">
                  {{ t('library.multi_select') }}
              </button>
            </div>
              <div class="flex items-center gap-2">
                  <button id="sort-by-name" type="button" @click="sort('name')"
                      :aria-pressed="sortKey === 'name'"
                      class="sort-btn h-9 flex-auto px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm inline-flex items-center justify-center gap-1.5 whitespace-nowrap">
                      <span>{{ t('buttons.sort_by_name') }}</span>
                      <span v-if="sortKey === 'name'" id="name-sort-arrow" aria-hidden="true" class="sort-arrow text-sm leading-none">{{ sortOrder === 'asc' ? '↑' : '↓' }}</span>
                  </button>
                  <button id="sort-by-date" type="button" @click="sort('date')"
                      :aria-pressed="sortKey === 'date'"
                      class="sort-btn h-9 flex-auto px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm inline-flex items-center justify-center gap-1.5 whitespace-nowrap">
                      <span>{{ t('buttons.sort_by_date') }}</span>
                      <span v-if="sortKey === 'date'" id="date-sort-arrow" aria-hidden="true" class="sort-arrow text-sm leading-none">{{ sortOrder === 'asc' ? '↑' : '↓' }}</span>
                  </button>
                  <button type="button" @click="sort('size')" :aria-pressed="sortKey === 'size'"
                      class="sort-btn h-9 flex-auto px-3 glass-effect rounded-md text-sm inline-flex items-center justify-center gap-1.5 whitespace-nowrap">
                      {{ t('library.sort_size') }}
                      <span v-if="sortKey === 'size'" aria-hidden="true">{{ sortOrder === 'asc' ? '↑' : '↓' }}</span>
                  </button>
              </div>
          </div>
      </div>

      <div v-if="status !== 'loading' && scanErrors.length" class="glass-panel mb-4 rounded-lg bg-[var(--bg-secondary)] p-3 text-sm" role="status">
          <h3 class="font-medium">{{ t('wallpapers.unreadable_folders') }}</h3>
          <ul class="mt-1 list-disc space-y-1 pl-5 text-[var(--text-secondary)]">
              <li v-for="error in scanErrors" :key="error.path">
                  <span class="break-all">{{ error.path }}</span>
                  <span class="block">{{ error.message }}</span>
              </li>
          </ul>
      </div>
      <div id="wallpaper-grid" :aria-busy="status === 'loading'" class="grid grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6 gap-4">
          <template v-if="status === 'loading'">
              <div v-for="n in 12" :key="'skeleton-' + n" class="wallpaper-skeleton aspect-square rounded-lg" aria-hidden="true" />
          </template>
          <div v-else-if="status === 'error'" class="col-span-full flex flex-col items-center py-16">
              <h3 class="text-lg font-semibold text-[var(--danger-text)] mb-2">{{ t('extract.load_failed') }}</h3>
              <p v-if="loadError" class="text-sm text-[var(--text-secondary)] mb-4">{{ loadError }}</p>
              <button id="retry-wallpapers" type="button" class="btn-blue rounded-lg px-4 py-2" @click="load">{{ t('buttons.reload') }}</button>
          </div>
          <div v-else-if="!matching.length" class="col-span-full text-center py-12">
              <h3 class="text-sm font-medium">{{ t(wallpapers.length ? 'wallpapers.no_matches' : 'extract.no_wallpapers') }}</h3>
              <p v-if="!wallpapers.length" class="mt-1 text-sm text-[var(--text-secondary)]">{{ t('extract.ensure_path') }}</p>
          </div>
          <WallpaperCard v-for="wallpaper in visibleWallpapers" v-else :key="wallpaper.key" :wallpaper="wallpaper"
              @select="selectCard" @menu="showMenu" :show-size="sortKey === 'size'" :multi-select="multiSelect" :selected="selectedKeys.has(wallpaper.key)" />
      </div>
      <div id="wallpaper-pagination" :hidden="status !== 'ready' || pageCount < 2" class="mt-6">
          <div class="flex items-center justify-center gap-2 text-sm">
              <button id="wallpaper-first-page" @click="page = 1" :disabled="page === 1" type="button"
                  class="wallpaper-page-button glass-effect rounded-md" :title="t('wallpapers.first')">
                  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                      stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path d="M6 5v14M18 6l-6 6 6 6"></path>
                  </svg>
                  <span class="sr-only">{{ t('wallpapers.first') }}</span>
              </button>
              <button id="wallpaper-prev-page" @click="page--" :disabled="page === 1" type="button"
                  class="wallpaper-page-button glass-effect rounded-md" :title="t('wallpapers.previous')">
                  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                      stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path d="M15 6l-6 6 6 6"></path>
                  </svg>
                  <span class="sr-only">{{ t('wallpapers.previous') }}</span>
              </button>
              <span id="wallpaper-page-indicator" class="px-2 text-[var(--text-secondary)] tabular-nums" aria-hidden="true">{{ page }} / {{ pageCount }}</span>
              <span id="wallpaper-page-status" class="sr-only" role="status">{{ t('wallpapers.page', { page, pages: pageCount }) }}</span>
              <button id="wallpaper-next-page" @click="page++" :disabled="page >= pageCount" type="button"
                  class="wallpaper-page-button glass-effect rounded-md" :title="t('wallpapers.next')">
                  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                      stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path d="M9 6l6 6-6 6"></path>
                  </svg>
                  <span class="sr-only">{{ t('wallpapers.next') }}</span>
              </button>
              <button id="wallpaper-last-page" @click="page = pageCount" :disabled="page >= pageCount" type="button"
                  class="wallpaper-page-button glass-effect rounded-md" :title="t('wallpapers.last')">
                  <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                      stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                      <path d="M18 5v14M6 6l6 6-6 6"></path>
                  </svg>
                  <span class="sr-only">{{ t('wallpapers.last') }}</span>
              </button>
          </div>
      </div>
      <div v-if="multiSelect" class="library-selection-bar settings-glass rounded-xl shadow-lg" role="group" :aria-label="t('library.multi_select')">
          <span role="status" class="text-sm">{{ t('library.selected_count', { count: selectedKeys.size }) }}</span>
          <span v-if="selectedWallpapers.length>1 && !settings['create-folder-per-wallpaper'] && !settings['overwrite-files']" class="text-xs text-[var(--text-secondary)]">{{ t('library.batch_shared_folder') }}</span>
          <button type="button" class="glass-effect rounded-md px-3 py-2 text-sm" @click="selectAll">{{ t('library.select_all') }}</button>
          <button type="button" class="glass-effect rounded-md px-3 py-2 text-sm" @click="clearSelection">{{ t('library.clear') }}</button>
          <button type="button" class="btn-blue rounded-md px-3 py-2 text-sm" :disabled="extractionBusy || !selectedWallpapers.length"
              @click="extractWallpapers(selectedWallpapers)">{{ t('library.batch_extract') }}</button>
      </div>
      <WallpaperMenu v-if="menu" :selection="menu" @close="menu = null" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { language, t } from '../i18n';
import { drawerOpen, showDetails } from '../lib/details';
import type { CardSelection } from '../lib/details';
import { nextSortState, sortWallpapers, type LibrarySortKey } from '../lib/library-sort';
import { filterWallpapers, wallpaperTypes, type WallpaperType } from '../lib/library-filter';
import { extractionBusy, extractWallpapers } from '../lib/extraction';
import { refreshExtractedIndex } from '../lib/extracted-index';
import { saveSetting, settings } from '../lib/settings';
import { loadWallpapers as load, status, loadError, scanErrors, wallpapers } from '../lib/workshop';
import GlassDropdown from './GlassDropdown.vue';
import WallpaperCard from './WallpaperCard.vue';
import WallpaperMenu from './WallpaperMenu.vue';
import { collections, matchesCollection, recordRecent } from '../lib/library-collections';

const home = ref<HTMLElement>();
const search = ref('');
const typeFilter = ref<WallpaperType>('scene');
const collectionFilter = ref('all');
const tagFilter = ref('');
const collectionOptions = computed(() => [
  { value: 'all', label: t('collections.all') }, { value: 'favorite', label: t('collections.favorite') }, { value: 'recent', label: t('collections.recent') },
  ...[...new Set(Object.values(collections.value).flatMap(entry => entry.group ? [entry.group] : []))].sort().map(group => ({ value: 'group:' + group, label: group }))
]);
const tagOptions = computed(() => [{ value: '', label: t('collections.all_tags') }, ...[...new Set(wallpapers.value.flatMap(wallpaper => wallpaper.tags ?? []))].sort().map(tag => ({ value: tag, label: tag }))]);
const typeOptions = computed(() => wallpaperTypes.map(value => ({ value, label: t(`library.type_${value}`) })));
const multiSelect = ref(false);
const selectedKeys = ref(new Set<string>());
let anchorKey: string | undefined;
let pendingRecent: string | undefined;
function flushRecent() {
  if (pendingRecent) recordRecent(pendingRecent);
  pendingRecent = undefined;
}
watch(drawerOpen, open => { if (!open) flushRecent(); });
watch(collectionFilter, flushRecent);
const allRatings = ['everyone', 'questionable', 'mature'];
const ratings = ref([...allRatings]);
const filterOpen = ref(false);
const refreshing = ref(false);
const menu = ref<(CardSelection & { x: number; y: number }) | null>(null);
const sortKey = computed(() => settings['library-sort-by']);
const sortOrder = computed(() => settings['library-sort-order']);
const page = ref(1);
const perPage = 24;
let refreshTimer: number | undefined;

const matching = computed(() => {
  const items = filterWallpapers(wallpapers.value, search.value, typeFilter.value, ratings.value)
    .filter(wallpaper => matchesCollection(wallpaper.key, collectionFilter.value) && (!tagFilter.value || wallpaper.tags?.includes(tagFilter.value)));
  const sorted = sortWallpapers(items, sortKey.value, sortOrder.value, language.value);
  return collectionFilter.value === 'recent' ? sorted.sort((a, b) => (collections.value[b.key]?.recent ?? 0) - (collections.value[a.key]?.recent ?? 0)) : sorted;
});
const selectedWallpapers = computed(() => wallpapers.value.filter(wallpaper => selectedKeys.value.has(wallpaper.key)));

function clearSelection() {
  selectedKeys.value.clear();
  anchorKey = undefined;
}

function toggleSelectionMode() {
  multiSelect.value = !multiSelect.value;
  if (!multiSelect.value) clearSelection();
}

function selectAll() {
  selectedKeys.value = new Set([...selectedKeys.value, ...matching.value.map(wallpaper => wallpaper.key)]);
}

function selectCard(selection: CardSelection, event: MouseEvent) {
  if (!multiSelect.value && !event.ctrlKey && !event.shiftKey) {
    anchorKey = selection.wallpaper.key;
    if (collectionFilter.value === 'recent') pendingRecent = selection.wallpaper.key;
    else recordRecent(selection.wallpaper.key);
    showDetails(selection);
    return;
  }
  multiSelect.value = true;
  const key = selection.wallpaper.key;
  const keys = matching.value.map(wallpaper => wallpaper.key);
  const start = anchorKey ? keys.indexOf(anchorKey) : -1;
  const end = keys.indexOf(key);
  if (event.shiftKey && start !== -1 && end !== -1) {
    for (const rangeKey of keys.slice(Math.min(start, end), Math.max(start, end) + 1)) {
      selectedKeys.value.add(rangeKey);
    }
  } else {
    if (selectedKeys.value.has(key)) selectedKeys.value.delete(key);
    else selectedKeys.value.add(key);
    anchorKey = key;
  }
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && multiSelect.value && home.value?.classList.contains('active') &&
      !document.querySelector('dialog:modal')) {
    toggleSelectionMode();
  }
}

const pageCount = computed(() => Math.ceil(matching.value.length / perPage));
const visibleWallpapers = computed(() => matching.value.slice((page.value - 1) * perPage, page.value * perPage));

function resetPage() {
  page.value = 1;
  if (home.value) home.value.scrollTop = 0;
}

function sort(key: LibrarySortKey) {
  const next = nextSortState(sortKey.value, sortOrder.value, key);
  void saveSetting('library-sort-by', next.key);
  void saveSetting('library-sort-order', next.order);
  resetPage();
}

async function refresh() {
  if (refreshing.value) return;
  refreshing.value = true;
  await Promise.all([load(), refreshExtractedIndex()]);
  refreshTimer = window.setTimeout(() => { refreshing.value = false; }, 1000);
}

function showMenu(selection: CardSelection, event: MouseEvent | KeyboardEvent) {
  const rectangle = selection.anchor.getBoundingClientRect();
  const mouse = event instanceof MouseEvent;
  menu.value = { ...selection, x: mouse ? event.clientX : rectangle.left, y: mouse ? event.clientY : rectangle.bottom };
}

function closeFilter() {
  filterOpen.value = false;
}

watch([search, ratings, typeFilter, collectionFilter, tagFilter, wallpapers], resetPage);
watch(collectionOptions, options => { if (!options.some(item => item.value === collectionFilter.value)) collectionFilter.value = 'all'; });
watch(tagOptions, options => { if (!options.some(item => item.value === tagFilter.value)) tagFilter.value = ''; });
watch(wallpapers, items => {
  const keys = new Set(items.map(wallpaper => wallpaper.key));
  selectedKeys.value = new Set([...selectedKeys.value].filter(key => keys.has(key)));
  if (anchorKey && !keys.has(anchorKey)) anchorKey = undefined;
});
watch(page, () => {
  if (home.value) home.value.scrollTop = 0;
});
onMounted(() => {
  document.addEventListener('click', closeFilter);
  document.addEventListener('keydown', onKeydown);
  window.addEventListener('focus', refreshExtractedIndex);
  void refreshExtractedIndex();
});
onUnmounted(() => {
  flushRecent();
  document.removeEventListener('click', closeFilter);
  document.removeEventListener('keydown', onKeydown);
  window.removeEventListener('focus', refreshExtractedIndex);
  window.clearTimeout(refreshTimer);
});
</script>


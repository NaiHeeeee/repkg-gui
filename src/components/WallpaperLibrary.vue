<template>
  <div id="home" ref="home" class="page">
      <div class="flex flex-wrap justify-between items-center gap-3 mb-6">
          <h2 class="page-heading h-9 inline-flex items-center text-2xl font-bold leading-none"><span>{{ t('extract.local_wallpapers') }}</span></h2>
          <div class="ml-auto flex min-w-0 max-w-full flex-wrap items-center justify-end gap-2 min-[800px]:flex-nowrap">
              <button id="refresh-wallpapers" @click="refresh" :disabled="refreshing" :title="t('buttons.reload')" :aria-label="t('buttons.reload')"
                  class="inline-grid size-9 shrink-0 place-items-center glass-effect hover:bg-[var(--bg-tertiary)] rounded-md transition-colors">
                  <svg :class="{ 'refresh-icon-spinning': refreshing }" class="w-4 h-4 text-[var(--text-primary)]" xmlns="http://www.w3.org/2000/svg"
                      fill="none" viewBox="0 0 24 24" stroke-width="1.5" stroke="currentColor">
                      <path stroke-linecap="round" stroke-linejoin="round"
                          d="M16.023 9.348h4.992v-.001M2.985 19.644v-4.992m0 0h4.992m-4.993 0l3.181 3.183a8.25 8.25 0 0013.803-3.7M4.031 9.865a8.25 8.25 0 0113.803-3.7l3.181 3.182m0-4.991v4.99" />
                  </svg>
              </button>
              <div class="relative w-40 min-w-24 lg:w-56">
                  <svg class="search-icon absolute left-2 top-1/2 transform -translate-y-1/2 w-4 h-4 text-[var(--text-secondary)]"
                      xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24" stroke-width="1.5"
                      stroke="currentColor">
                      <path stroke-linecap="round" stroke-linejoin="round"
                          d="M21 21l-5.197-5.197m0 0A7.5 7.5 0 105.196 5.196a7.5 7.5 0 0010.607 10.607z" />
                  </svg>
                  <input type="text" id="search-wallpapers" v-model="search"
                      class="block h-9 w-full pl-8 pr-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm focus:outline-none focus:ring-2 focus:ring-[var(--accent-fg)]"
                      :placeholder="t('search.placeholder')">
              </div>
              <div class="relative shrink-0">
                  <button id="content-rating-filter-btn" @click.stop="filterOpen = !filterOpen" :aria-expanded="filterOpen"
                      class="h-9 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm flex items-center space-x-1">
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
                      class="absolute right-0 top-full mt-1 min-w-full rounded-md shadow-lg z-10">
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
              <div class="flex shrink-0 items-center gap-2">
                  <button id="sort-by-name" type="button" @click="sort('name')"
                      :aria-pressed="sortKey === 'name'"
                      class="sort-btn h-9 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm inline-flex items-center gap-1.5">
                      <span>{{ t('buttons.sort_by_name') }}</span>
                      <span v-if="sortKey === 'name'" id="name-sort-arrow" aria-hidden="true" class="sort-arrow text-sm leading-none">{{ sortOrder === 'asc' ? '↑' : '↓' }}</span>
                  </button>
                  <button id="sort-by-date" type="button" @click="sort('date')"
                      :aria-pressed="sortKey === 'date'"
                      class="sort-btn h-9 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-sm inline-flex items-center gap-1.5">
                      <span>{{ t('buttons.sort_by_date') }}</span>
                      <span v-if="sortKey === 'date'" id="date-sort-arrow" aria-hidden="true" class="sort-arrow text-sm leading-none">{{ sortOrder === 'asc' ? '↑' : '↓' }}</span>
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
          <div v-if="status === 'loading'" class="pointer-events-none fixed inset-0 grid place-items-center">
              <SpinnerIcon class="w-20 h-20 text-[var(--accent-fg)]" />
          </div>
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
              @select="showDetails" @menu="showMenu" />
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
      <WallpaperMenu v-if="menu" :selection="menu" @close="menu = null" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { language, t } from '../i18n';
import { showDetails } from '../lib/details';
import type { CardSelection } from '../lib/details';
import { nextSortState, sortWallpapers, type LibrarySortKey } from '../lib/library-sort';
import { saveSetting, settings } from '../lib/settings';
import { loadWallpapers as load, status, loadError, scanErrors, wallpapers } from '../lib/workshop';
import SpinnerIcon from './SpinnerIcon.vue';
import WallpaperCard from './WallpaperCard.vue';
import WallpaperMenu from './WallpaperMenu.vue';

const home = ref<HTMLElement>();
const search = ref('');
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
  const term = search.value.trim().toLowerCase();
  const filterRating = ratings.value.length > 0 && ratings.value.length < allRatings.length;
  const filtered = wallpapers.value.filter(wallpaper => {
    const matchesSearch = wallpaper.name.toLowerCase().includes(term) ||
      wallpaper.id.toLowerCase().includes(term) ||
      wallpaper.workshopId?.includes(term);
    const matchesRating = !filterRating || ratings.value.includes(wallpaper.contentRating?.toLowerCase() ?? '');
    return matchesSearch && matchesRating;
  });
  return sortWallpapers(filtered, sortKey.value, sortOrder.value, language.value);
});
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
  await load();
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

watch([search, ratings, wallpapers], resetPage);
watch(page, () => {
  if (home.value) home.value.scrollTop = 0;
});
onMounted(() => document.addEventListener('click', closeFilter));
onUnmounted(() => {
  document.removeEventListener('click', closeFilter);
  window.clearTimeout(refreshTimer);
});
</script>


<template>
  <div id="details-backdrop" :class="{ open: drawerOpen }" class="fixed inset-0 top-[var(--titlebar-height)] z-10" aria-hidden="true"
      @click="closeDetails"></div>
  <div id="details-drawer" ref="drawer" :class="{ open: drawerOpen }" :inert="!drawerOpen" class="fixed z-20 rounded-lg shadow-2xl p-5 settings-glass"
      role="dialog" aria-modal="true" aria-labelledby="details-name">
      <button id="close-details-drawer" ref="closeButton" type="button" @click="closeDetails"
          class="absolute top-3 right-3 grid h-9 w-9 place-items-center rounded-lg text-[var(--text-secondary)] hover:bg-[var(--bg-tertiary)]"
          :title="t('wallpapers.close_details')">
          <span class="sr-only">{{ t('wallpapers.close_details') }}</span>
          <svg aria-hidden="true" class="w-4 h-4" viewBox="0 0 24 24" fill="none"
              stroke="currentColor" stroke-width="2" stroke-linecap="round">
              <path d="m6 6 12 12M18 6 6 18"/>
          </svg>
      </button>
      <div class="flex shrink-0 items-start gap-4 pb-3 border-b border-[var(--border-subtle)]">
          <video v-if="preview?.video" ref="previewVideo" id="details-video" :src="preview.url" class="w-24 h-24 shrink-0 object-cover rounded-xl" muted loop playsinline />
          <img v-else-if="preview" id="details-img" :src="preview.url" alt="" decoding="async"
              class="w-24 h-24 shrink-0 object-cover rounded-xl bg-[var(--bg-tertiary)]">
          <div v-else aria-hidden="true" class="w-24 h-24 shrink-0 rounded-xl bg-[var(--bg-tertiary)]"></div>
          <div class="min-w-0 flex-1">
              <h3 id="details-name" class="text-lg font-semibold leading-snug break-words pr-8 mb-2">{{ selected?.name }}</h3>
              <button id="copy-workshop-id" :disabled="!selected?.workshopId" @click="copyId" type="button"
                  class="glass-control flex max-w-full flex-wrap items-center gap-x-2 gap-y-0.5 px-2.5 py-1.5 rounded-lg text-sm">
                  <span >{{ t('wallpapers.workshop_id') }}</span>
                  <span id="details-workshop-id" class="font-mono text-[var(--text-primary)]">{{ selected?.workshopId || '—' }}</span>
                  <svg aria-hidden="true" class="w-3.5 h-3.5 shrink-0" viewBox="0 0 24 24" fill="none"
                      stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <rect x="8" y="8" width="13" height="13" rx="2"/>
                      <path d="M16 8V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h3"/>
                  </svg>
              </button>
              <p v-if="copyStatus" id="details-copy-status" :data-error="copyStatus === 'failed' ? '' : undefined" class="text-xs mt-1" role="status">{{ t(copyStatus === 'failed' ? 'wallpapers.id_copy_failed' : 'wallpapers.id_copied') }}</p>
              <div id="details-contentrating" :hidden="!ratingText"
                  class="mt-2 text-xs text-[var(--text-secondary)] settings-glass rounded-xl px-2 py-0.5 inline-block">{{ ratingText }}
              </div>
          </div>
      </div>
      <div ref="drawerContent" class="details-content flex-1 min-h-0 overflow-y-auto overscroll-contain pt-3 pr-1">
      <dl v-if="selected" class="wallpaper-metadata mb-3 grid gap-2 rounded-lg settings-glass p-3 text-sm">
          <div><dt>{{ t('library.type') }}</dt><dd>{{ typeText }}</dd></div>
          <div><dt>{{ t('library.sort_size') }}</dt><dd>{{ formatSize(selected.sizeBytes ?? selected.pkgSize) }}</dd></div>
          <div><dt>{{ t('library.author') }}</dt><dd>{{ authorName || (authorLoading ? t('resources.loading') : '—') }}</dd></div>
          <div><dt>{{ t('library.category') }}</dt><dd>{{ [selected.category, ...(selected.tags ?? [])].filter(Boolean).join(' · ') || '—' }}</dd></div>
          <div><dt>{{ t('library.entry_file') }}</dt><dd>{{ selected.file || '—' }}</dd></div>
          <div v-if="selected.version"><dt>{{ t('library.version') }}</dt><dd>{{ selected.version }}</dd></div>
          <div><dt>{{ t('library.modified') }}</dt><dd>{{ selected.modifiedDate ? new Date(selected.modifiedDate).toLocaleString() : '—' }}</dd></div>
          <details v-if="selected.description"><summary>{{ t('library.description') }}</summary><p class="mt-2 whitespace-pre-wrap break-words">{{ selected.description }}</p></details>
      </dl>
      <div v-if="selected" class="settings-glass rounded-lg p-3 mb-4 space-y-2">
          <button type="button" class="glass-effect w-full rounded-md p-2 text-sm" :aria-pressed="!!collections[selected.key]?.favorite" @click="toggleFavorite(selected.key)">
              {{ collections[selected.key]?.favorite ? '★ ' + t('collections.unfavorite') : '☆ ' + t('collections.favorite') }}
          </button>
          <form class="flex items-center gap-2" @submit.prevent="setCollectionGroup(selected.key, groupInput)">
              <input v-model="groupInput" type="text" maxlength="80" :placeholder="t('collections.group')" :aria-label="t('collections.group')" class="glass-effect min-w-0 grow rounded-md p-2 text-sm" list="wallpaper-groups">
              <datalist id="wallpaper-groups"><option v-for="group in groups" :key="group" :value="group" /></datalist>
              <button type="submit" class="glass-effect rounded-md px-3 py-2 text-sm">{{ t('buttons.save') }}</button>
          </form>
      </div>
      <div class="grid gap-2">
          <div class="p-4 settings-glass rounded-lg border border-[var(--border-color)]">
              <div class="flex flex-wrap items-center justify-between gap-2 mb-2">
                  <p class="font-medium">{{ t('extract.select_output') }}</p>
                  <div class="flex gap-2">
                      <button id="change-extract-path" @click="chooseExtractPath('extract-path')"
                          class="px-3 py-1 text-sm glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                          >{{ t('buttons.change') }}</button>
                      <button id="restore-default-extract-path" @click="restoreExtractPaths(['extract-path'])"
                          class="px-3 py-1 text-sm glass-effect hover:bg-[var(--bg-tertiary)] transition-colors rounded-md"
                          >{{ t('buttons.restore_default') }}</button>
                  </div>
              </div>
              <input type="text" id="extract-path" :value="settings['extract-path']" @input="saveSetting('extract-path', ($event.target as HTMLInputElement).value)"
                  class="w-full p-2 rounded-md glass-effect border border-[var(--border-color)] text-sm"
                  :placeholder="t('messages.enter_extract_path')">
          </div>
          <button id="open-folder-btn" @click="openFolder(selected?.path)"
              class="glass-control w-full py-3 text-[var(--text-primary)] rounded-lg font-semibold transition-colors"
              >{{ t('buttons.open_wallpaper_folder') }}</button>
          <button v-if="selected && extractedPath(selected)" type="button" class="w-full py-3 rounded-lg glass-effect" @click="openLastExtraction(selected)">{{ t('library.open_last') }}</button>
          <button v-if="selected?.previewKey" type="button" class="w-full py-3 rounded-lg glass-effect" @click="openPicker(selected)">{{ t('background.set') }}</button>
          <button v-if="selected && selected.pkgSize !== null" class="w-full py-3 rounded-lg glass-effect" @click="resourceSource = selected">{{ t('resources.browse') }}</button>
          <button v-if="selected && selected.pkgSize !== null" id="extract-btn" :disabled="extractionBusy" @click="selected && extractWallpaper(selected)" class="w-full py-3 rounded-lg btn-blue"
              >{{ t(extracting ? 'messages.extracting' : 'buttons.extract_start') }}</button>
          <button id="open-extract-folder-btn" @click="openExtractPath(settings['extract-path'])" class="w-full py-3 rounded-lg btn-green"
              >{{ t('buttons.open_extract_folder') }}</button>
          <button v-if="selected && selected.pkgSize !== null" id="import-wallpaper-editor-btn" :disabled="importing" @click="selected && importWallpaper(selected)" class="w-full py-3 rounded-lg btn-purple"
              >{{ t(importing ? 'messages.importing' : 'buttons.import_wallpaper_editor') }}</button>
      </div>
      </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue';
import { openPicker } from '../lib/wallpaper-background';
import { t } from '../i18n';
import type { TranslationKey } from '../i18n';
import { drawerOpen, detailsAnchor, closeDetails, selected, fitDetailsPanel } from '../lib/details';
import { resourceSource, chooseExtractPath, restoreExtractPaths, extractWallpaper, extracting, extractionBusy, importWallpaper, importing, openExtractPath, openFolder, openLastExtraction } from '../lib/extraction';
import { saveSetting, settings } from '../lib/settings';
import { extractedPath } from '../lib/extracted-index';
import { formatSize } from '../lib/format-size';
import { loadWallpaperPreview, loadWallpaperAuthor } from '../lib/workshop';
import { collections, toggleFavorite, setCollectionGroup } from '../lib/library-collections';
const groupInput = ref('');
const groups = computed(() => [...new Set(Object.values(collections.value).flatMap(entry => entry.group ? [entry.group] : []))]);
watch(selected, item => { groupInput.value = item ? collections.value[item.key]?.group ?? '' : ''; });

const typeText = computed(() => {
  const type = selected.value?.type;
  return type === 'scene' || type === 'video' || type === 'web' ? t(`library.type_${type}`) : type || '—';
});
const authorName = ref('');
const authorLoading = ref(false);
watch(() => drawerOpen.value ? selected.value : undefined, async (item, _, cleanup) => {
  authorName.value = item?.author?.trim() ?? '';
  authorLoading.value = !!item?.workshopId && !authorName.value;
  let cancelled = false;
  cleanup(() => { cancelled = true; });
  if (!item || !authorLoading.value) return;
  const name = await loadWallpaperAuthor(item);
  if (!cancelled) { authorName.value = name ?? ''; authorLoading.value = false; }
});
const drawer = ref<HTMLElement>();
const drawerContent = ref<HTMLElement>();
const closeButton = ref<HTMLButtonElement>();
const previewVideo = ref<HTMLVideoElement>();
const preview = shallowRef<Awaited<ReturnType<typeof loadWallpaperPreview>>>();
let previewWallpaper: typeof selected.value;

watch(() => drawerOpen.value ? selected.value : undefined, async (wallpaper, _, onCleanup) => {
  if (!wallpaper || wallpaper === previewWallpaper) return;
  previewWallpaper = undefined;
  preview.value = undefined;
  let cancelled = false;
  onCleanup(() => { cancelled = true; });
  const media = await loadWallpaperPreview(wallpaper);
  if (!cancelled) {
    previewWallpaper = wallpaper;
    preview.value = media;
  }
});

watch([drawerOpen, previewVideo], ([open, video]) => {
  if (!video) return;
  if (open) void video.play().catch(() => undefined);
  else video.pause();
}, { flush: 'post' });

const copyStatus = ref<'copied' | 'failed'>();
let copyRequest = 0;
const ratingKeys: Record<string, TranslationKey> = {
  everyone: 'content_rating.everyone',
  questionable: 'content_rating.questionable',
  mature: 'content_rating.mature'
};
const ratingText = computed(() => {
  const rating = selected.value?.contentRating;
  if (!rating) return '';
  const key = ratingKeys[rating.toLowerCase()];
  return key ? t(key) : rating;
});

async function positionDrawer() {
  const anchor = detailsAnchor.value;
  const panel = drawer.value;
  if (!drawerOpen.value || !anchor || !panel) return;
  // Measure after the library becomes inert so the card's hover offset is gone.
  await nextTick();
  if (!drawerOpen.value || detailsAnchor.value !== anchor || drawer.value !== panel) return;
  const grid = anchor.isConnected ? anchor.parentElement : null;
  const cards = grid ? Array.from(grid.children) : [];
  const columns = grid ? getComputedStyle(grid).gridTemplateColumns.split(' ').length : 1;
  const index = cards.indexOf(anchor);
  const openOnLeft = index >= 0 && index % columns >= columns - 2;
  panel.style.setProperty('--details-slide-x', openOnLeft ? '12px' : '-12px');

  const gap = 16;
  const { clientWidth, clientHeight } = document.documentElement;
  const titlebar = document.getElementById('titlebar');
  const topLimit = titlebar?.getBoundingClientRect().bottom ?? 0;
  const bottomLimit = clientHeight - gap;
  const rect = anchor.getBoundingClientRect();
  const sideWidth = index < 0 ? clientWidth - 2 * gap : openOnLeft ? rect.left - 2 * gap : clientWidth - rect.right - 2 * gap;

  panel.style.setProperty('--details-side-width', sideWidth + 'px');
  panel.style.height = 'auto';
  const contentHeight = panel.getBoundingClientRect().height;
  const { top, height } = fitDetailsPanel(index < 0 ? (clientHeight - contentHeight) / 2 : rect.top, contentHeight, topLimit + gap, bottomLimit);
  panel.style.height = height + 'px';
  const { offsetWidth } = panel;
  const left = index < 0 ? (clientWidth - offsetWidth) / 2 : openOnLeft ? rect.left - gap - offsetWidth : rect.right + gap;
  panel.style.left = Math.max(gap, Math.min(left, clientWidth - gap - offsetWidth)) + 'px';
  panel.style.top = top + 'px';
}

async function copyId() {
  const id = selected.value?.workshopId;
  if (!id) return;
  const request = ++copyRequest;
  let outcome: typeof copyStatus.value = 'copied';
  try {
    await navigator.clipboard.writeText(id);
  } catch {
    outcome = 'failed';
  }
  if (request === copyRequest && drawerOpen.value) copyStatus.value = outcome;
}

function onEscape(event: KeyboardEvent) {
  if (event.key === 'Escape' && !document.querySelector('dialog:modal')) closeDetails();
}

watch(drawerOpen, async open => {
  copyRequest++;
  if (!open) return;
  copyStatus.value = undefined;
  await positionDrawer();
  if (!drawerOpen.value) return;
  if (drawerContent.value) drawerContent.value.scrollTop = 0;
  closeButton.value?.focus({ preventScroll: true });
});

onMounted(() => {
  window.addEventListener('resize', positionDrawer);
  document.addEventListener('keydown', onEscape);
});
onUnmounted(() => {
  window.removeEventListener('resize', positionDrawer);
  document.removeEventListener('keydown', onEscape);
});
</script>

<template>
  <dialog id="background-picker" ref="dialog" class="m-auto rounded-xl p-5 shadow-2xl"
    :class="candidates.length ? 'w-[min(52rem,92vw)]' : 'w-[min(42rem,92vw)]'"
    aria-labelledby="background-picker-title" @cancel.prevent="closePicker">
    <header class="flex items-center gap-3">
      <button v-if="fromSettings && candidates.length" type="button" class="glass-effect shrink-0 rounded-md px-3 py-1.5 text-sm"
        :disabled="saving" @click="back">{{ t('background.back') }}</button>
      <div class="min-w-0 grow">
        <h2 id="background-picker-title" class="font-semibold leading-snug">
          {{ t(candidates.length ? 'background.assets' : fromSettings ? 'background.pick' : 'background.set') }}
        </h2>
        <p v-if="wallpaper?.name && (busy || candidates.length || problem)"
          class="mt-0.5 truncate text-xs text-[var(--text-secondary)]" :title="wallpaper.name">{{ wallpaper.name }}</p>
      </div>
      <button v-if="candidates.length" type="button"
        class="grid h-8 w-8 shrink-0 place-items-center rounded-lg text-[var(--text-secondary)] hover:bg-[var(--bg-tertiary)]"
        :disabled="saving" :title="t('window.close')" :aria-label="t('window.close')" @click="closePicker">
        <svg aria-hidden="true" class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
          <path d="m6 6 12 12M18 6 6 18" />
        </svg>
      </button>
      <button v-else type="button" class="glass-effect shrink-0 rounded-md px-3 py-1.5 text-sm" :disabled="saving" @click="closePicker">
        {{ t(!fromSettings && problem ? 'buttons.confirm' : 'buttons.cancel') }}
      </button>
    </header>

    <div v-if="busy && !candidates.length" role="status"
      class="mt-4 flex items-center justify-center gap-2.5 rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-tertiary)]/50 px-4 py-10 text-sm text-[var(--text-secondary)]">
      <SpinnerIcon class="h-5 w-5 shrink-0 text-[var(--accent-fg)]" />
      <span>{{ t('background.loading') }}</span>
    </div>
    <p v-if="problem" role="alert" class="mt-4 text-sm text-[var(--danger-text)]">{{ problem }}</p>

    <template v-if="candidates.length && selected">
      <div class="relative mt-4 aspect-video max-h-[44vh] w-full overflow-hidden rounded-xl border border-[var(--border-subtle)] bg-[var(--bg-tertiary)]">
        <template v-if="selectedPreview.kind === 'image' && selectedPreview.url">
          <img :src="selectedPreview.url" alt="" aria-hidden="true"
            class="pointer-events-none absolute inset-0 h-full w-full scale-110 object-cover opacity-30 blur-2xl">
          <img v-if="stageMediaState !== 'failed'" ref="stageImg" :key="selectedPreview.url" :src="selectedPreview.url" alt=""
            class="relative h-full w-full object-contain transition-opacity duration-200"
            :class="stageMediaState === 'ready' ? 'opacity-100' : 'opacity-0'"
            @load="stageMediaState = 'ready'" @error="stageMediaState = 'failed'">
          <span v-if="stageMediaState === 'loading'" class="bg-preview-shimmer pointer-events-none absolute inset-0" aria-hidden="true" />
          <span v-else-if="stageMediaState === 'failed'"
            class="absolute inset-0 grid place-items-center px-3 text-center text-xs text-[var(--text-secondary)]">
            {{ t('resources.unavailable') }}
          </span>
        </template>
        <template v-else-if="selectedPreview.kind === 'video' && selectedPreview.url">
          <VideoPoster :key="'poster-' + selectedPreview.url" :src="selectedPreview.url" fit="contain" class="h-full w-full" />
          <video :key="'video-' + selectedPreview.url" :src="selectedPreview.url"
            class="absolute inset-0 h-full w-full object-contain transition-opacity duration-200"
            :class="stageMediaState === 'ready' ? 'opacity-100' : 'opacity-0'"
            muted loop autoplay playsinline @loadeddata="stageMediaState = 'ready'" @error="stageMediaState = 'failed'" />
        </template>
        <span v-else class="flex h-full w-full items-center justify-center bg-[var(--accent-wash)] text-[var(--accent-color)]" aria-hidden="true">
          <svg width="44" height="44" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5">
            <rect x="2" y="4" width="20" height="16" rx="3" />
            <path d="m10 9 5 3-5 3z" />
          </svg>
        </span>
        <div class="pointer-events-none absolute left-3 top-3 flex items-center gap-1.5">
          <span class="rounded-md bg-black/55 px-2 py-0.5 text-xs font-medium text-white backdrop-blur-sm">
            {{ t(candidateTypeKey(selected)) }}
          </span>
          <span v-if="selected.width" class="rounded-md bg-black/55 px-2 py-0.5 text-xs text-white/90 tabular-nums backdrop-blur-sm">
            {{ selected.width }} × {{ selected.height }}
          </span>
        </div>
      </div>

      <div v-if="candidates.length > 1" class="mt-3 grid max-h-[26vh] gap-2.5 overflow-y-auto p-0.5"
        :class="candidates.length >= 3 ? 'grid-cols-2 sm:grid-cols-3' : 'grid-cols-2'"
        @keydown="onCandidateKeydown">
        <button v-for="(item, index) in candidates" :key="index" type="button" :disabled="busy || saving"
          :aria-pressed="selectedIndex === index"
          class="picker-candidate glass-effect min-w-0 rounded-lg p-1.5 text-left"
          @click="selectedIndex = index" @dblclick="applyCandidate(index)">
          <div class="aspect-video w-full overflow-hidden rounded-md bg-[var(--bg-tertiary)]">
            <img v-if="candidatePreviews[index]?.kind === 'image' && candidatePreviews[index].url"
              :src="candidatePreviews[index].url" alt="" class="h-full w-full object-cover">
            <VideoPoster v-else-if="candidatePreviews[index]?.kind === 'video' && candidatePreviews[index].url"
              :src="candidatePreviews[index].url" fit="cover" class="h-full w-full" />
            <span v-else class="flex h-full w-full items-center justify-center bg-[var(--accent-wash)] text-[var(--accent-color)]" aria-hidden="true">
              <svg width="28" height="28" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5">
                <rect x="2" y="4" width="20" height="16" rx="3" />
                <path d="m10 9 5 3-5 3z" />
              </svg>
            </span>
          </div>
          <span class="mt-1.5 block truncate text-xs font-medium" :title="item.name">{{ item.name }}</span>
          <span class="mt-0.5 flex flex-wrap items-center gap-1.5 text-[11px] text-[var(--text-secondary)]">
            <span class="rounded bg-[var(--bg-tertiary)] px-1.5 py-0.5">{{ t(candidateTypeKey(item)) }}</span>
            <span class="tabular-nums">
              <template v-if="item.width">{{ item.width }} × {{ item.height }} · </template>≈ {{ (item.size / 1048576).toFixed(2) }} MiB
            </span>
          </span>
        </button>
      </div>

      <footer class="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-[var(--border-subtle)] pt-3">
        <div class="min-w-0 flex-1">
          <p class="truncate text-sm font-medium" :title="selected.name">{{ selected.name }}</p>
          <p class="text-xs text-[var(--text-secondary)] tabular-nums">{{ selectedMeta }}</p>
        </div>
        <div class="flex shrink-0 items-center gap-2">
          <button type="button" class="glass-effect rounded-md px-3 py-1.5 text-sm" :disabled="saving" @click="closePicker">
            {{ t('buttons.cancel') }}
          </button>
          <button type="button" class="background-apply-button btn-blue rounded-md px-4 py-1.5 text-sm"
            :disabled="busy || saving" :aria-busy="busy || saving" @click="applySelected">
            <span class="background-apply-idle">{{ t('background.apply') }}</span>
            <span class="background-apply-progress">
              <span class="background-apply-spinner" aria-hidden="true"></span>
              {{ t('background.applying') }}
            </span>
          </button>
        </div>
      </footer>
    </template>

    <template v-else-if="fromSettings">
      <input v-model="query" type="search" autofocus :placeholder="t('background.search')" :aria-label="t('background.search')"
        class="glass-effect mt-4 w-full rounded-md p-2 text-sm">
      <div class="mt-3 max-h-[52vh] space-y-1 overflow-y-auto">
        <p v-if="!filtered.length" class="py-8 text-center text-sm">{{ t(wallpapers.length ? 'background.no_match' : 'background.empty') }}</p>
        <button v-for="item in filtered" :key="item.key" type="button" :disabled="saving" @click="inspect(item)"
          class="flex w-full items-center gap-3 rounded-lg p-2 text-left text-sm hover:bg-[var(--bg-tertiary)]">
          <WallpaperPickerThumb :wallpaper="item" class="h-11 w-16 shrink-0 rounded-md" />
          <span class="min-w-0 flex-1 truncate font-medium">{{ item.name }}</span>
          <span class="shrink-0 font-mono text-xs text-[var(--text-secondary)] tabular-nums">{{ item.workshopId || item.id }}</span>
        </button>
      </div>
    </template>
  </dialog>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue';
import SpinnerIcon from './SpinnerIcon.vue';
import VideoPoster from './VideoPoster.vue';
import WallpaperPickerThumb from './WallpaperPickerThumb.vue';
import { t } from '../i18n';
import type { TranslationKey } from '../i18n';
import { convertFileSrc, type BackgroundCandidate } from '../lib/desktop';
import { loadWallpaperPreview, wallpapers } from '../lib/workshop';
import { applyCandidate, back, busy, candidates, closePicker, fromSettings, inspect, pickerOpen, problem, saving, useCandidatePreviews, wallpaper } from '../lib/wallpaper-background';

type CandidatePreview = { kind: 'image' | 'video' | 'empty'; url: string };

const dialog = ref<HTMLDialogElement>();
const stageImg = ref<HTMLImageElement>();
const query = ref('');
const selectedIndex = ref(0);
const stageMediaState = ref<'loading' | 'ready' | 'failed'>('loading');
const wallpaperCover = shallowRef<Awaited<ReturnType<typeof loadWallpaperPreview>>>();

const filtered = computed(() => {
  const term = query.value.trim().toLowerCase();
  return wallpapers.value.filter(item => [item.name, item.id, item.workshopId].some(value => value?.toLowerCase().includes(term)));
});
const previews = useCandidatePreviews();

const firstVideoPreview = computed(() => {
  const index = candidates.value.findIndex(item => item.kind === 'video' && !item.source && !item.thumbnail.length);
  return index >= 0 ? previews.value[index] ?? '' : '';
});

const candidatePreviews = computed<CandidatePreview[]>(() =>
  candidates.value.map((item, index) => {
    const direct = previews.value[index] ?? '';
    if (item.kind === 'scene' || item.kind === 'web') {
      if (direct) return { kind: 'image', url: direct };
      if (firstVideoPreview.value) return { kind: 'video', url: firstVideoPreview.value };
      const cover = wallpaperCover.value;
      if (cover?.url && !cover.url.startsWith('https://placehold.co/')) {
        return { kind: cover.video ? 'video' : 'image', url: cover.url };
      }
      return { kind: 'empty', url: '' };
    }
    return { kind: item.thumbnail.length ? 'image' : 'video', url: item.source ? convertFileSrc(item.source.filePath) : direct };
  })
);

const selected = computed(() => candidates.value[selectedIndex.value] ?? candidates.value[0]);
const selectedPreview = computed<CandidatePreview>(() => candidatePreviews.value[selectedIndex.value] ?? { kind: 'empty', url: '' });
const selectedMeta = computed(() => {
  const item = selected.value;
  if (!item) return '';
  const parts = [t(candidateTypeKey(item))];
  if (item.width) parts.push(`${item.width} × ${item.height}`);
  parts.push(`≈ ${(item.size / 1048576).toFixed(2)} MiB`);
  return parts.join(' · ');
});

function candidateTypeKey(item: BackgroundCandidate): TranslationKey {
  if (item.kind === 'scene') return 'background.scene';
  if (item.kind === 'web') return 'library.type_web';
  if (item.extension === 'gif') return 'background.gif';
  return item.thumbnail.length ? 'background.image' : 'background.video';
}

function applySelected() {
  if (!selected.value) return;
  void applyCandidate(selectedIndex.value);
}

function onCandidateKeydown(event: KeyboardEvent) {
  const count = candidates.value.length;
  if (count < 2) return;
  if (event.key !== 'ArrowRight' && event.key !== 'ArrowLeft') return;
  event.preventDefault();
  const next = (selectedIndex.value + count + (event.key === 'ArrowRight' ? 1 : -1)) % count;
  selectedIndex.value = next;
  const container = event.currentTarget as HTMLElement | null;
  container?.querySelectorAll<HTMLButtonElement>('.picker-candidate')[next]?.focus();
}

watch(candidates, () => {
  selectedIndex.value = 0;
});

watch(() => `${selectedPreview.value.kind}\0${selectedPreview.value.url}`, () => {
  stageMediaState.value = 'loading';
});

watch([stageImg, () => selectedPreview.value.url], ([img]) => {
  if (img && img.complete && img.naturalWidth > 0) stageMediaState.value = 'ready';
}, { flush: 'post' });

watch([pickerOpen, wallpaper], async ([open, current], _, onCleanup) => {
  wallpaperCover.value = undefined;
  if (!open || !current?.previewKey) return;
  let cancelled = false;
  onCleanup(() => { cancelled = true; });
  const target = wallpapers.value.find(item => item.previewKey === current.previewKey)
    ?? { key: current.previewKey, id: current.previewKey, name: current.name, previewKey: current.previewKey };
  const media = await loadWallpaperPreview(target);
  if (!cancelled) wallpaperCover.value = media;
});

watch(pickerOpen, open => {
  if (open) {
    query.value = '';
    selectedIndex.value = 0;
    dialog.value?.showModal();
  } else dialog.value?.close();
}, { flush: 'post' });
</script>

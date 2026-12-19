<template>
  <dialog ref="dialog" class="m-auto w-[min(42rem,92vw)] rounded-xl p-5 shadow-2xl"
    aria-labelledby="background-picker-title" @cancel.prevent="closePicker">
    <header class="flex items-center gap-3">
      <button v-if="fromSettings && candidates.length" type="button" class="glass-effect rounded-md px-3 py-1.5"
        :disabled="saving" @click="back">{{ t('background.back') }}</button>
      <h2 id="background-picker-title" class="grow font-semibold">{{ t(candidates.length ? 'background.assets' : fromSettings ? 'background.pick' : 'background.set') }}</h2>
      <button type="button" class="glass-effect rounded-md px-3 py-1.5" :disabled="saving" @click="closePicker">
        {{ t(!fromSettings && problem && !candidates.length ? 'buttons.confirm' : 'buttons.cancel') }}
      </button>
    </header>
    <p v-if="busy" role="status" class="mt-4 text-sm">{{ t('background.loading') }}</p>
    <p v-if="problem" role="alert" class="mt-4 text-sm text-[var(--danger-text)]">{{ problem }}</p>
    <div v-if="candidates.length" class="mt-4 grid max-h-[60vh] grid-cols-2 gap-3 overflow-y-auto">
      <button v-for="(item, index) in candidates" :key="index" type="button" :disabled="busy"
        class="glass-effect min-w-0 rounded-lg p-2 text-left hover:bg-[var(--bg-tertiary)]"
        @mouseenter="hoveredIndex = index" @mouseleave="hoveredIndex = null" @click="applyCandidate(index)">
        <span v-if="item.kind === 'scene' && !previews[index]" class="aspect-video flex items-center justify-center rounded-md text-[var(--accent-color)] bg-[var(--accent-wash)]">
          <svg width="36" height="36" fill="none" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.5" aria-hidden="true"><rect x="2" y="4" width="20" height="16" rx="3"/><path d="m10 9 5 3-5 3z"/></svg>
        </span>
        <div v-else-if="item.thumbnail.length || item.kind === 'scene'" class="aspect-video w-full overflow-hidden rounded-md bg-[var(--bg-tertiary)]">
          <img :src="previews[index]" alt="" class="h-full w-full object-contain">
        </div>
        <div v-else class="relative aspect-video w-full overflow-hidden rounded-md bg-[var(--bg-tertiary)]">
          <VideoPoster :src="previews[index]" fit="contain" class="h-full w-full" />
          <video v-if="hoveredIndex === index" :src="previews[index]"
            class="absolute inset-0 h-full w-full object-contain" muted loop autoplay playsinline />
        </div>
        <span class="mt-2 block truncate text-sm" :title="item.name">{{ item.name }}</span>
        <span class="mt-1 flex flex-wrap items-center gap-2 text-xs">
          <span class="rounded bg-[var(--bg-tertiary)] px-2 py-1">{{ t(item.kind === 'scene' ? 'background.scene' : item.extension === 'gif' ? 'background.gif' : item.thumbnail.length ? 'background.image' : 'background.video') }}</span>
          <template v-if="item.width">{{ item.width }} × {{ item.height }} · </template>≈ {{ (item.size / 1048576).toFixed(2) }} MiB
        </span>
      </button>
    </div>
    <template v-else-if="fromSettings">
      <input v-model="query" type="search" autofocus :placeholder="t('background.search')" :aria-label="t('background.search')"
        class="glass-effect mt-4 w-full rounded-md p-2 text-sm">
      <div class="mt-3 max-h-[52vh] overflow-y-auto">
        <p v-if="!filtered.length" class="py-8 text-center text-sm">{{ t(wallpapers.length ? 'background.no_match' : 'background.empty') }}</p>
        <button v-for="item in filtered" :key="item.key" type="button" :disabled="saving" @click="inspect(item)"
          class="flex w-full items-center justify-between gap-3 rounded-lg p-3 text-left text-sm hover:bg-[var(--bg-tertiary)]">
          <span class="truncate">{{ item.name }}</span>
          <span class="text-xs text-[var(--text-secondary)]">{{ item.workshopId || item.id }}</span>
        </button>
      </div>
    </template>
  </dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import VideoPoster from './VideoPoster.vue';
import { t } from '../i18n';
import { wallpapers } from '../lib/workshop';
import { applyCandidate, back, busy, candidates, closePicker, fromSettings, inspect, pickerOpen, problem, saving, useCandidatePreviews } from '../lib/wallpaper-background';

const dialog = ref<HTMLDialogElement>();
const query = ref('');
const hoveredIndex = ref<number | null>(null);
const filtered = computed(() => {
  const term = query.value.trim().toLowerCase();
  return wallpapers.value.filter(item => [item.name, item.id, item.workshopId].some(value => value?.toLowerCase().includes(term)));
});
const previews = useCandidatePreviews();

watch(candidates, () => { hoveredIndex.value = null; });
watch(pickerOpen, open => {
  hoveredIndex.value = null;
  if (open) {
    query.value = '';
    dialog.value?.showModal();
  } else dialog.value?.close();
}, { flush: 'post' });
</script>

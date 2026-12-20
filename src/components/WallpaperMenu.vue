<template>
  <Teleport to="body">
    <div ref="menu" id="wallpaper-context-menu"
      class="fixed z-50 min-w-52 rounded-lg border border-[var(--border-color)] bg-[var(--bg-secondary)] py-1 shadow-lg"
      role="menu" :style="position" @contextmenu.prevent>
      <button v-for="(item, index) in visibleActions" :key="item.key" type="button" role="menuitem"
        class="px-4 py-2 w-full text-left text-sm hover:bg-[var(--bg-tertiary)]"
        :class="{ 'border-t border-[var(--border-color)]': index === 1 }" @click="run(item.action)">
        <span aria-hidden="true">
          <img v-if="index === 0" src="../assets/steam.svg" alt="">
          <svg v-else viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2"
            stroke-linecap="round" stroke-linejoin="round"><path :d="item.icon" /></svg>
        </span>
        <span>{{ t(item.key) }}</span>
      </button>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { t } from '../i18n';
import type { TranslationKey } from '../i18n';
import type { CardSelection } from '../lib/details';
import { resourceSource, extractWallpaper, importWallpaper, openExtractPath, openFolder, openWorkshop, openLastExtraction } from '../lib/extraction';
import { openPicker } from '../lib/wallpaper-background';
import { settings } from '../lib/settings';
import { extractedPath } from '../lib/extracted-index';

const props = defineProps<{ selection: CardSelection & { x: number; y: number } }>();
const emit = defineEmits<{ close: [] }>();
const menu = ref<HTMLElement>();
const position = ref({ left: '0px', top: '0px' });
const folderIcon = 'M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13c0 1.1.9 2 2 2ZM2 10h20';
const actions: { key: TranslationKey; icon?: string; requiresPackage?: boolean; action: () => void }[] = [
  { key: 'buttons.open_in_workshop', action: () => openWorkshop(props.selection.wallpaper) },
  { key: 'buttons.open_wallpaper_folder', icon: folderIcon, action: () => openFolder(props.selection.wallpaper.path) },
  { key: 'background.set', icon: 'M3 4h18v16H3zM3 17l6-6 4 4 3-3 5 5M15 8h1', action: () => openPicker(props.selection.wallpaper) },
  { key: 'resources.browse', requiresPackage: true, icon: 'M3 5h12M3 10h7M3 15h4M19 15a5 5 0 1 1-10 0 5 5 0 0 1 10 0Zm-1.5 3.5L21 22', action: () => { resourceSource.value = props.selection.wallpaper; } },
  { key: 'buttons.extract_start', requiresPackage: true, icon: 'M14.5 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7.5L14.5 2zM14 2v6h6m-8 4v6m3-3-3-3-3 3', action: () => extractWallpaper(props.selection.wallpaper) },
  { key: 'library.open_last', icon: folderIcon, action: () => openLastExtraction(props.selection.wallpaper) },
  { key: 'buttons.open_extract_folder', icon: folderIcon, action: () => openExtractPath(settings['extract-path']) },
  { key: 'buttons.import_wallpaper_editor', requiresPackage: true, icon: 'M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5ZM15 5l4 4', action: () => importWallpaper(props.selection.wallpaper) }
];

const visibleActions = computed(() => actions.filter(item => (item.key !== 'background.set' || props.selection.wallpaper.previewKey) &&
  (item.key !== 'library.open_last' || extractedPath(props.selection.wallpaper)) &&
  (!item.requiresPackage || props.selection.wallpaper.pkgSize !== null)));

function place() {
  if (!menu.value) return;
  const { x, y } = props.selection;
  position.value = {
    left: Math.max(0, Math.min(x, innerWidth - menu.value.offsetWidth)) + 'px',
    top: Math.max(32, Math.min(y, innerHeight - menu.value.offsetHeight)) + 'px'
  };
  menu.value.querySelector('button')?.focus({ preventScroll: true });
}

function run(action: () => void) {
  props.selection.anchor.focus({ preventScroll: true });
  emit('close');
  void action();
}

function outside(event: PointerEvent) {
  if (event.target instanceof Node && !menu.value?.contains(event.target)) emit('close');
}

function keydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    props.selection.anchor.focus({ preventScroll: true });
    emit('close');
  } else if (event.key === 'ArrowUp' || event.key === 'ArrowDown') {
    const buttons = Array.from(menu.value?.querySelectorAll('button') ?? []);
    if (!buttons.length) return;
    event.preventDefault();
    const index = buttons.findIndex(button => button === document.activeElement);
    buttons[(index + buttons.length + (event.key === 'ArrowUp' ? -1 : 1)) % buttons.length].focus();
  }
}

const close = () => emit('close');
watch(() => props.selection, place, { flush: 'post' });
onMounted(() => {
  place();
  window.addEventListener('pointerdown', outside);
  window.addEventListener('keydown', keydown);
  window.addEventListener('resize', close);
  document.addEventListener('scroll', close, true);
});
onUnmounted(() => {
  window.removeEventListener('pointerdown', outside);
  window.removeEventListener('keydown', keydown);
  window.removeEventListener('resize', close);
  document.removeEventListener('scroll', close, true);
});
</script>

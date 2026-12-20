<template>
  <div ref="root" class="relative shrink-0" @keydown.esc.stop.prevent="close(true)">
    <button ref="trigger" type="button" class="h-9 px-3 glass-effect rounded-md text-sm flex items-center gap-2"
      :aria-label="label + ' · ' + selectedLabel" aria-haspopup="listbox" :aria-expanded="open"
      @click="open ? close(false) : show()" @keydown.down.prevent="show()" @keydown.up.prevent="show()">
      <span class="max-w-32 truncate" :title="selectedLabel">{{ selectedLabel }}</span>
      <svg class="w-3 h-3 shrink-0 transition-transform" :class="{ 'rotate-180': open }" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="m5 9 7 7 7-7"/></svg>
    </button>
    <Teleport v-if="open" :to="portalTarget">
      <div ref="menu" class="glass-dropdown-menu fixed max-w-[min(20rem,80vw)] overflow-auto rounded-lg shadow-xl z-50 p-1.5"
        :style="menuStyle" role="listbox" :aria-label="label" @keydown="navigate" @keydown.esc.stop.prevent="close(true)">
        <button v-for="item in options" :key="item.value" type="button" role="option" :aria-selected="item.value === model"
          class="block w-full text-left whitespace-normal break-words rounded-md px-3 py-2 text-sm hover:bg-[var(--bg-tertiary)]"
          @click="model = item.value; close(true)">{{ item.label }}</button>
      </div>
    </Teleport>
  </div>
</template>
<script setup lang="ts" generic="T extends string">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue';
import { fitDropdownMenu, intersectBounds, type Bounds } from '../lib/dropdown-position';
const props = defineProps<{ label: string; options: readonly { value: T; label: string }[] }>();
const model = defineModel<T>({ required: true });
const root = ref<HTMLElement>();
const trigger = ref<HTMLButtonElement>();
const menu = ref<HTMLElement>();
const open = ref(false);
const placed = ref(false);
const portalTarget = ref<string | HTMLElement>('body');
const pos = ref({ left: 0, top: 0, minWidth: 0, maxHeight: 360 });
const menuStyle = computed(() => ({
  left: pos.value.left + 'px',
  top: pos.value.top + 'px',
  minWidth: pos.value.minWidth + 'px',
  maxHeight: pos.value.maxHeight + 'px',
  opacity: placed.value ? undefined : '0',
}));
const selectedLabel = computed(() => props.options.find(item => item.value === model.value)?.label ?? props.label);
const buttons = () => Array.from(menu.value?.querySelectorAll<HTMLButtonElement>('[role=option]') ?? []);
function place() {
  if (!open.value || !trigger.value || !menu.value) return;
  const dialog = portalTarget.value instanceof HTMLElement ? portalTarget.value : null;
  const viewport: Bounds = { left: 8, top: dialog ? 8 : 36, right: window.innerWidth - 8, bottom: window.innerHeight - 8 };
  const bounds = dialog
    ? (() => {
        const d = dialog.getBoundingClientRect();
        return intersectBounds(viewport, { left: d.left + 8, top: d.top + 8, right: d.right - 8, bottom: d.bottom - 8 });
      })()
    : viewport;
  const tRect = trigger.value.getBoundingClientRect();
  if (tRect.width === 0 || tRect.bottom <= bounds.top || tRect.top >= bounds.bottom) {
    close(false);
    return;
  }
  const mRect = menu.value.getBoundingClientRect();
  const origin = { left: mRect.left - pos.value.left, top: mRect.top - pos.value.top };
  const naturalHeight = menu.value.scrollHeight + (menu.value.offsetHeight - menu.value.clientHeight);
  const next = fitDropdownMenu(tRect, { width: mRect.width, height: naturalHeight }, bounds, origin, Math.floor(window.innerHeight * 0.45));
  pos.value = { left: next.left, top: next.top, minWidth: next.minWidth, maxHeight: next.maxHeight };
  placed.value = true;
}
function onScroll(event: Event) {
  if (event.target instanceof Node && menu.value?.contains(event.target)) return;
  place();
}
function attach() {
  window.addEventListener('resize', place);
  document.addEventListener('scroll', onScroll, true);
}
function detach() {
  window.removeEventListener('resize', place);
  document.removeEventListener('scroll', onScroll, true);
}
function show() {
  const tRect = trigger.value?.getBoundingClientRect();
  pos.value = { left: 0, top: 0, minWidth: tRect ? Math.round(tRect.width) : 0, maxHeight: Math.floor(window.innerHeight * 0.45) };
  placed.value = false;
  portalTarget.value = root.value?.closest('dialog') ?? 'body';
  open.value = true;
  attach();
  void nextTick(() => {
    place();
    (buttons().find(b => b.getAttribute('aria-selected') === 'true') ?? buttons()[0])?.focus({ preventScroll: true });
  });
}
function close(focus: boolean) {
  if (!open.value) return;
  open.value = false;
  placed.value = false;
  detach();
  if (focus) trigger.value?.focus({ preventScroll: true });
}
function navigate(event: KeyboardEvent) {
  const items = buttons();
  if (!items.length) return;
  const index = items.findIndex(item => item === document.activeElement);
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp' || event.key === 'Home' || event.key === 'End') {
    event.preventDefault();
    const next = event.key === 'Home' ? 0 : event.key === 'End' ? items.length - 1 :
      (index + (event.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length;
    items[next]?.focus({ preventScroll: true });
  }
}
function outside(event: PointerEvent) {
  if (open.value && event.target instanceof Node && !root.value?.contains(event.target) && !menu.value?.contains(event.target)) close(false);
}
onMounted(() => document.addEventListener('pointerdown', outside));
onUnmounted(() => {
  detach();
  document.removeEventListener('pointerdown', outside);
});
</script>

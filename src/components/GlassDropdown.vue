<template>
  <div ref="root" class="relative shrink-0" @keydown.esc.stop.prevent="close(true)">
    <button ref="trigger" type="button" class="h-9 px-3 glass-effect rounded-md text-sm flex items-center gap-2"
      :aria-label="label + ' · ' + selectedLabel" aria-haspopup="listbox" :aria-expanded="open"
      @click="open ? close(false) : show()" @keydown.down.prevent="show()" @keydown.up.prevent="show()">
      <span class="max-w-32 truncate" :title="selectedLabel">{{ selectedLabel }}</span>
      <svg class="w-3 h-3 shrink-0 transition-transform" :class="{ 'rotate-180': open }" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="m5 9 7 7 7-7"/></svg>
    </button>
    <div v-if="open" class="glass-dropdown-menu absolute right-0 top-full mt-1 min-w-full max-w-[min(20rem,80vw)] max-h-[45vh] overflow-auto rounded-lg shadow-xl z-30 p-1.5"
      role="listbox" :aria-label="label" @keydown="navigate">
      <button v-for="item in options" :key="item.value" type="button" role="option" :aria-selected="item.value === model"
        class="block w-full text-left whitespace-normal break-words rounded-md px-3 py-2 text-sm hover:bg-[var(--bg-tertiary)]"
        @click="model = item.value; close(true)">{{ item.label }}</button>
    </div>
  </div>
</template>
<script setup lang="ts" generic="T extends string">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue';
const props = defineProps<{ label: string; options: readonly { value: T; label: string }[] }>();
const model = defineModel<T>({ required: true });
const root = ref<HTMLElement>();
const trigger = ref<HTMLButtonElement>();
const open = ref(false);
const selectedLabel = computed(() => props.options.find(item => item.value === model.value)?.label ?? props.label);
const buttons = () => Array.from(root.value?.querySelectorAll<HTMLButtonElement>('[role=option]') ?? []);
function show() {
  open.value = true;
  void nextTick(() => (buttons().find(b => b.getAttribute('aria-selected') === 'true') ?? buttons()[0])?.focus());
}
function close(focus: boolean) {
  open.value = false;
  if (focus) trigger.value?.focus();
}
function navigate(event: KeyboardEvent) {
  const items = buttons();
  const index = items.findIndex(item => item === document.activeElement);
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp' || event.key === 'Home' || event.key === 'End') {
    event.preventDefault();
    const next = event.key === 'Home' ? 0 : event.key === 'End' ? items.length - 1 :
      (index + (event.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length;
    items[next]?.focus();
  }
}
function outside(event: PointerEvent) {
  if (event.target instanceof Node && !root.value?.contains(event.target)) close(false);
}
onMounted(() => document.addEventListener('pointerdown', outside));
onUnmounted(() => document.removeEventListener('pointerdown', outside));
</script>

<template>
  <div class="analyzer flex-1 min-h-0 flex flex-col gap-3 overflow-hidden text-sm">
    <div class="flex flex-wrap items-center gap-2">
      <button v-for="section in sections" :key="section.id" type="button"
        class="sort-btn h-8 px-3 glass-effect rounded-md text-xs inline-flex items-center gap-1.5"
        :aria-pressed="activeSection === section.id" @click="activeSection = section.id">
        <span>{{ section.label }}</span>
        <small v-if="section.count !== undefined" class="tabular-nums opacity-80">{{ section.count }}</small>
      </button>
      <span class="ml-auto text-xs text-[var(--text-secondary)] tabular-nums">
        {{ analysis.magic }} · {{ analysis.totalEntries }} {{ t('resources.files') }} · {{ formatSize(analysis.totalBytes) }}
      </span>
    </div>

    <div class="flex-1 min-h-0 overflow-auto space-y-3 pr-1">
      <template v-if="activeSection === 'sizes'">
        <div class="rounded-xl border border-[var(--border-color)] p-3 space-y-2">
          <h4 class="text-xs font-semibold text-[var(--text-secondary)]">{{ t('analyze.size_distribution') }}</h4>
          <div v-for="bucket in analysis.sizeByKind" :key="bucket.kind" class="space-y-1">
            <div class="flex items-center justify-between gap-2 text-xs">
              <span class="font-medium">{{ kindLabel(bucket.kind) }} · {{ bucket.count }}</span>
              <span class="tabular-nums text-[var(--text-secondary)]">
                {{ formatSize(bucket.bytes) }} ({{ share(bucket.bytes) }})
              </span>
            </div>
            <div class="h-2 rounded-full bg-[var(--bg-tertiary)] overflow-hidden">
              <div class="h-full rounded-full bg-[var(--accent-color)]"
                :style="{ width: analysis.totalBytes ? Math.max(2, bucket.bytes / analysis.totalBytes * 100) + '%' : '0%' }" />
            </div>
          </div>
        </div>
        <div class="rounded-xl border border-[var(--border-color)] p-3 space-y-1.5">
          <h4 class="text-xs font-semibold text-[var(--text-secondary)]">{{ t('analyze.largest_files') }}</h4>
          <button v-for="item in analysis.largestEntries" :key="item.index" type="button"
            class="w-full flex items-center justify-between gap-2 rounded-md px-2 py-1.5 text-left hover:bg-[var(--bg-tertiary)]"
            @click="emit('select', item.index)">
            <span class="truncate min-w-0">{{ item.path }}</span>
            <span class="shrink-0 text-xs tabular-nums text-[var(--text-secondary)]">{{ formatSize(item.size) }}</span>
          </button>
        </div>
      </template>

      <template v-else-if="activeSection === 'textures'">
        <p v-if="!analysis.textures.length" class="p-4 text-center text-[var(--text-secondary)]">{{ t('resources.empty') }}</p>
        <div v-else class="rounded-xl border border-[var(--border-color)] divide-y divide-[var(--border-subtle)]">
          <button v-for="tex in analysis.textures" :key="tex.index" type="button"
            class="w-full flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-left hover:bg-[var(--bg-tertiary)]"
            @click="emit('select', tex.index)">
            <span class="truncate min-w-0 flex-1">{{ tex.path }}</span>
            <span class="shrink-0 text-xs tabular-nums text-[var(--text-secondary)]">
              {{ tex.width }}×{{ tex.height }}
              <template v-if="tex.textureWidth !== tex.width || tex.textureHeight !== tex.height"> ({{ tex.textureWidth }}×{{ tex.textureHeight }})</template>
              · {{ tex.format }}<template v-if="tex.isGif"> · GIF</template> · {{ formatSize(tex.size) }}
            </span>
          </button>
        </div>
      </template>

      <template v-else-if="activeSection === 'deps'">
        <p v-if="!analysis.dependencies.length" class="p-4 text-center text-[var(--text-secondary)]">{{ t('analyze.no_dependencies') }}</p>
        <div v-else class="rounded-xl border border-[var(--border-color)] divide-y divide-[var(--border-subtle)]">
          <div v-for="(edge, idx) in analysis.dependencies" :key="idx"
            class="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-xs">
            <span class="truncate text-[var(--text-secondary)]">{{ edge.source }}</span>
            <span class="opacity-60">→</span>
            <button v-if="edge.targetIndex !== null" type="button"
              class="truncate text-[var(--accent-fg)] hover:underline text-left"
              @click="emit('select', edge.targetIndex)">{{ edge.target }}</button>
            <span v-else class="truncate text-[var(--warning-text)]">{{ edge.target }} ({{ t('analyze.unresolved') }})</span>
          </div>
        </div>
      </template>

      <template v-else>
        <p v-if="!analysis.hasSceneJson" class="p-4 text-center text-[var(--text-secondary)]">{{ t('analyze.no_scene_root') }}</p>
        <p v-else-if="!analysis.unusedEntries.length" class="p-4 text-center text-[var(--text-secondary)]">{{ t('analyze.no_unused') }}</p>
        <div v-else class="space-y-2">
          <p class="text-xs text-[var(--text-secondary)]">
            {{ t('analyze.unused_summary', { count: analysis.unusedEntries.length, size: formatSize(analysis.unusedBytes) }) }}
          </p>
          <div class="rounded-xl border border-[var(--border-color)] divide-y divide-[var(--border-subtle)]">
            <button v-for="item in analysis.unusedEntries" :key="item.index" type="button"
              class="w-full flex items-center justify-between gap-2 px-3 py-2 text-left hover:bg-[var(--bg-tertiary)]"
              @click="emit('select', item.index)">
              <span class="truncate min-w-0">{{ item.path }}</span>
              <span class="shrink-0 text-xs tabular-nums text-[var(--text-secondary)]">{{ formatSize(item.size) }}</span>
            </button>
          </div>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { t, type TranslationKey } from '../i18n';
import type { call } from '../lib/desktop';
import { formatSize } from '../lib/format-size';

export type PackageAnalysis = Awaited<ReturnType<typeof call<'analyze_package'>>>;

const props = defineProps<{ analysis: PackageAnalysis }>();
const emit = defineEmits<{ select: [index: number] }>();
const activeSection = ref<'sizes' | 'textures' | 'deps' | 'unused'>('sizes');

const sections = computed(() => [
  { id: 'sizes' as const, label: t('analyze.sizes') },
  { id: 'textures' as const, label: t('analyze.textures'), count: props.analysis.textures.length },
  { id: 'deps' as const, label: t('analyze.dependencies'), count: props.analysis.dependencies.length },
  { id: 'unused' as const, label: t('analyze.unused'), count: props.analysis.unusedEntries.length },
]);

function kindLabel(kind: string) {
  return t(('resources.' + kind) as TranslationKey);
}

function share(bytes: number) {
  return props.analysis.totalBytes ? (bytes / props.analysis.totalBytes * 100).toFixed(1) + '%' : '0%';
}
</script>

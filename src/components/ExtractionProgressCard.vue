<template>
    <Transition name="extract-card">
        <aside v-if="extractionCard" id="extraction-progress-card" role="status" aria-live="polite"
            class="pointer-events-auto w-[22rem] max-w-[calc(100vw-2rem)] settings-glass rounded-xl shadow-lg p-3.5 text-sm"
            @mouseenter="hovering = true" @mouseleave="hovering = false">
            <template v-if="extractionCard.kind === 'running'">
                <div class="flex items-center justify-between gap-2">
                    <div class="min-w-0 flex items-center gap-2">
                        <span class="extract-progress-spinner shrink-0" aria-hidden="true"></span>
                        <span class="font-medium truncate">
                            {{ extractionCard.totalFiles > 1
                                ? t('extract.progress_batch', { current: extractionCard.fileIndex, total: extractionCard.totalFiles })
                                : t('messages.extracting') }}
                        </span>
                    </div>
                    <div class="flex items-center gap-2 shrink-0">
                        <span v-if="extractionCard.percent !== null"
                            class="tabular-nums text-xs font-semibold text-[var(--accent-fg)]">
                            {{ extractionCard.percent }}%
                        </span>
                        <button type="button" :disabled="extractionCard.cancelling"
                            class="px-2 py-0.5 text-xs rounded-md glass-effect hover:bg-[var(--bg-tertiary)] text-[var(--danger-text)] disabled:opacity-50 transition-colors"
                            @click="cancelExtraction">
                            {{ t(extractionCard.cancelling ? 'extract.cancelling' : 'buttons.cancel') }}
                        </button>
                    </div>
                </div>
                <p class="mt-1.5 text-xs font-medium text-[var(--text-primary)] truncate" :title="extractionCard.fileName">
                    {{ extractionCard.fileName }}
                </p>
                <p class="mt-0.5 text-xs text-[var(--text-secondary)] truncate tabular-nums" :title="detailLine">
                    {{ detailLine }}
                </p>
                <div class="extract-progress-track mt-2.5" role="progressbar"
                    :aria-label="t('extract.progress_label')"
                    :aria-valuemin="0" :aria-valuemax="100"
                    :aria-valuenow="extractionCard.percent ?? undefined">
                    <div v-if="extractionCard.percent !== null"
                        class="extract-progress-fill"
                        :style="{ width: `${extractionCard.percent}%` }"></div>
                    <div v-else class="extract-progress-indeterminate"></div>
                </div>
            </template>
            <template v-else>
                <div class="flex items-start justify-between gap-2">
                    <div class="min-w-0 flex items-start gap-2">
                        <span class="mt-0.5 shrink-0" :class="toneClass" aria-hidden="true">
                            <svg v-if="extractionCard.tone === 'success'" class="w-4 h-4" viewBox="0 0 24 24" fill="none"
                                stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                                <circle cx="12" cy="12" r="9.5" />
                                <path d="m8.5 12.5 2.4 2.4 4.8-5.2" />
                            </svg>
                            <svg v-else-if="extractionCard.tone === 'cancelled'" class="w-4 h-4" viewBox="0 0 24 24" fill="none"
                                stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                                <circle cx="12" cy="12" r="9.5" />
                                <path d="m9 9 6 6M15 9l-6 6" />
                            </svg>
                            <svg v-else class="w-4 h-4" viewBox="0 0 24 24" fill="none"
                                stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                                <circle cx="12" cy="12" r="9.5" />
                                <path d="M12 7.5v5.5" />
                                <circle cx="12" cy="16.2" r="0.8" fill="currentColor" stroke="none" />
                            </svg>
                        </span>
                        <p class="text-xs leading-relaxed text-[var(--text-primary)] break-words line-clamp-3">
                            {{ extractionCard.summary }}
                        </p>
                    </div>
                    <button type="button" :aria-label="t('window.close')" :title="t('window.close')"
                        class="w-6 h-6 -mt-0.5 -mr-1 shrink-0 flex items-center justify-center rounded-md text-[var(--text-secondary)] hover:bg-[var(--bg-tertiary)] hover:text-[var(--text-primary)] transition-colors"
                        @click="dismissExtractionCard">×</button>
                </div>
                <div v-if="extractionCard.outputPath || extractionCard.recoveryPath || extractionCard.details"
                    class="mt-2.5 flex flex-wrap items-center justify-end gap-2">
                    <button v-if="extractionCard.recoveryPath" type="button"
                        class="px-2.5 py-1 text-xs rounded-md glass-effect hover:bg-[var(--bg-tertiary)] transition-colors"
                        @click="retryExtractionCardRecovery">
                        {{ t('buttons.retry_extract_recovery') }}
                    </button>
                    <button v-if="extractionCard.details" type="button"
                        class="px-2.5 py-1 text-xs rounded-md glass-effect hover:bg-[var(--bg-tertiary)] transition-colors"
                        @click="openExtractionDetails">
                        {{ t('update.details') }}
                    </button>
                    <button v-if="extractionCard.outputPath" type="button"
                        class="px-2.5 py-1 text-xs rounded-md btn-blue"
                        @click="openFolder(extractionCard.outputPath, 3000)">
                        {{ t('buttons.open_extract_folder') }}
                    </button>
                </div>
            </template>
        </aside>
    </Transition>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import { t } from '../i18n';
import {
  cancelExtraction,
  dismissExtractionCard,
  extractionCard,
  openExtractionDetails,
  openFolder,
  retryExtractionCardRecovery,
} from '../lib/extraction';

const hovering = ref(false);
let dismissTimer: ReturnType<typeof setTimeout> | undefined;

const detailLine = computed(() => {
  const card = extractionCard.value;
  if (card?.kind !== 'running') return '';
  if (card.stage === 'publishing') return t('extract.progress_publishing');
  if (card.totalEntries > 0) {
    return t('extract.progress_entry', {
      current: card.currentEntry,
      total: card.totalEntries,
      entry: card.entryPath || '…',
    });
  }
  return t('extract.progress_preparing');
});

const toneClass = computed(() => {
  const card = extractionCard.value;
  if (card?.kind !== 'done') return '';
  if (card.tone === 'success') return 'text-[var(--accent-fg)]';
  if (card.tone === 'error') return 'text-[var(--danger-text)]';
  if (card.tone === 'warning') return 'text-amber-500';
  return 'text-[var(--text-secondary)]';
});

function clearTimer() {
  if (dismissTimer !== undefined) {
    clearTimeout(dismissTimer);
    dismissTimer = undefined;
  }
}

watch([extractionCard, hovering], ([card, isHovering]) => {
  clearTimer();
  if (card?.kind === 'done' && (card.tone === 'success' || card.tone === 'cancelled') && !isHovering) {
    dismissTimer = setTimeout(() => {
      if (extractionCard.value === card) dismissExtractionCard();
    }, 4000);
  }
});

onUnmounted(clearTimer);
</script>

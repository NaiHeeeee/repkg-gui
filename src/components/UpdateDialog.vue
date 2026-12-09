<template>
    <dialog id="update-dialog" ref="dialog" class="rounded-xl p-5 shadow-2xl"
        aria-labelledby="update-dialog-title" @close="updateDialogOpen = false"
        @cancel="handleEscape">
        <div v-if="updateRelease">
            <header class="flex items-start justify-between gap-3">
                <div>
                    <h2 id="update-dialog-title" class="text-lg font-semibold">{{ t('update.title') }}</h2>
                    <p class="mt-1 tabular-nums">{{ version }} <span aria-hidden="true">→</span> {{ updateRelease.version }}</p>
                </div>
                <button v-if="updateState.kind !== 'installing'" type="button" autofocus
                    class="glass-effect rounded-md px-2" :aria-label="t('window.close')" @click="updateDialogOpen = false">×</button>
            </header>
            <div class="mt-2 flex flex-wrap gap-2 text-sm text-[var(--text-secondary)]">
                <span v-if="updateRelease.distributionKind !== 'other'" class="glass-effect rounded-md px-2">
                    {{ t(updateRelease.distributionKind === 'installer' ? 'update.installer' : 'update.portable') }}
                </span>
                <span v-if="updateRelease.assetSize">{{ sizeLabel(updateRelease.assetSize) }}</span>
            </div>
            <section v-if="updateRelease.releaseNotes" class="mt-4">
                <h3 id="update-notes-title" class="mb-1 text-sm font-medium">{{ t('update.notes') }}</h3>
                <div role="region" aria-labelledby="update-notes-title" tabindex="0"
                    class="max-h-[32vh] overflow-y-auto rounded-lg border border-[var(--border-color)] p-3 text-sm">
                    <ReleaseNotes :markdown="updateRelease.releaseNotes" />
                </div>
            </section>
            <div v-if="updateState.kind === 'downloading'" class="mt-4">
                <progress class="w-full accent-[var(--accent-color)]" max="100" :value="updateState.percent ?? undefined"
                    :aria-label="t('update.progress')" />
                <div class="flex justify-between gap-3 text-sm tabular-nums text-[var(--text-secondary)]">
                    <span>{{ sizeLabel(updateState.downloaded) }}<template v-if="updateState.total"> / {{ sizeLabel(updateState.total) }}</template></span>
                    <span v-if="updateState.percent !== null">{{ Math.floor(updateState.percent) }}%</span>
                </div>
                <p v-if="updateState.stage === 'verifying'" role="status" class="mt-2 text-sm">{{ t('update.verifying') }}</p>
            </div>
            <p v-else-if="updateState.kind === 'ready'" role="status" class="mt-4 text-sm">{{ t('update.verified') }}</p>
            <p v-else-if="updateState.kind === 'installing'" role="status" class="mt-4 text-sm">{{ t('update.installing') }}</p>
            <p v-else-if="updateState.kind === 'error'" role="alert" class="mt-4 text-sm">
                {{ t(errorKey ?? 'update.operation_failed') }}
                <span v-if="!errorKey" class="block wrap-anywhere text-[var(--text-secondary)]">{{ updateState.reason }}</span>
            </p>
            <p v-else-if="updateRelease.checksumFetchFailed" role="status" class="mt-4 text-sm">
                {{ t('update.checksum_fetch_failed') }}
            </p>
            <p v-else-if="!updateRelease.inAppSupported" class="mt-4 text-sm">
                {{ t(updateRelease.downloadUrl && !updateRelease.sha256 ? 'update.missing_checksum' : 'update.manual_only') }}
            </p>
            <p v-if="updateStatus?.key === 'about.update_failed'" role="status" class="mt-3 text-sm">
                {{ t('about.update_failed') }}
            </p>
            <footer class="mt-5 flex flex-wrap items-center justify-end gap-2">
                <button v-if="updateState.kind === 'downloading'" type="button" :disabled="updateState.cancelling"
                    class="glass-effect rounded-md px-3 disabled:opacity-50" @click="cancelUpdateDownload">{{ t('update.cancel') }}</button>
                <button v-if="updateState.kind !== 'downloading' && updateState.kind !== 'installing'"
                    type="button" :disabled="checking" class="glass-effect rounded-md px-3 disabled:opacity-50"
                    @click="checkForUpdates()">{{ t(checking ? 'about.checking_updates' : 'update.check_again') }}</button>
                <template v-if="updateRelease.inAppSupported && updateState.kind !== 'downloading' && updateState.kind !== 'installing'">
                    <button type="button" class="glass-effect rounded-md px-3" @click="updateDialogOpen = false">{{ t('update.later') }}</button>
                    <button type="button" class="btn-blue rounded-md px-3 disabled:opacity-50" :disabled="checking" @click="runUpdateAction(saveSettingsBeforeInstall)">{{ t(primaryLabel) }}</button>
                </template>
            </footer>
            <a v-if="!['downloading', 'installing'].includes(updateState.kind)" :href="updateRelease.releaseUrl"
                class="mt-3 inline-block text-sm text-[var(--accent-fg)] hover:underline" target="_blank" rel="noopener noreferrer"
                @click="openRelease">{{ t('update.release_page') }}</a>
        </div>
    </dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import ReleaseNotes from './ReleaseNotes.vue';
import { language, t, type TranslationKey } from '../i18n';
import { flushSettings } from '../lib/settings';
import { cancelUpdateDownload, checkForUpdates, checking, openRelease, runUpdateAction, updateDialogOpen, updateRelease, updateState, updateStatus, version } from '../lib/updates';

const dialog = ref<HTMLDialogElement>();
watch(updateDialogOpen, open => {
  if (open && !dialog.value?.open) dialog.value?.showModal();
  else if (!open && dialog.value?.open) dialog.value.close();
}, { flush: 'post' });

function handleEscape(event: Event) {
  if (updateState.value.kind === 'installing') event.preventDefault();
}

async function saveSettingsBeforeInstall() {
  if (!await flushSettings()) throw new Error('update_settings_unsaved');
}

const primaryLabel = computed<TranslationKey>(() => {
  if (updateState.value.kind === 'ready') return 'update.install';
  return updateState.value.kind === 'error' ? 'update.retry' : 'update.download';
});

const errorKeys: Record<string, TranslationKey> = {
  update_active_tasks: 'update.active_tasks',
  update_settings_unsaved: 'update.settings_unsaved',
  update_hash_mismatch: 'update.hash_mismatch',
  update_missing_checksum: 'update.missing_checksum',
  update_directory_read_only: 'update.directory_read_only',
  update_invalid_package: 'update.invalid_package',
  update_invalid_archive: 'update.invalid_archive',
  update_busy: 'update.busy',
  update_invalid_size: 'update.invalid_size',
};

const errorKey = computed(() => {
  const state = updateState.value;
  return state.kind === 'error' && Object.hasOwn(errorKeys, state.reason) ? errorKeys[state.reason] : undefined;
});

function sizeLabel(bytes: number) {
  const size = new Intl.NumberFormat(language.value, { maximumFractionDigits: 1 }).format(bytes / 1_000_000);
  return t('update.size_mb', { size });
}
</script>

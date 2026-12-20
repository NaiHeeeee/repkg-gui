<template>
  <section class="page max-w-full" id="task-center">
    <div class="workspace-shell max-w-6xl space-y-4">
      <h2 class="page-heading h-9 flex items-center text-2xl font-bold"><span>{{ t('tasks.title') }}</span></h2>
      <div v-if="!taskRecords.length" class="settings-glass rounded-xl min-h-48 flex flex-col items-center justify-center gap-3 px-6 py-8 text-center text-[var(--text-secondary)]">
        <svg class="w-10 h-10 text-[var(--text-muted)]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <rect x="4" y="3" width="16" height="18" rx="2.5" />
          <path d="m8 9 2 2 4-4M8 15h8" />
        </svg>
        <p class="text-sm">{{ t('tasks.empty') }}</p>
      </div>
      <article v-for="task in taskRecords" :key="task.id" class="settings-glass rounded-xl p-4 space-y-2">
        <div class="flex items-center justify-between gap-3">
          <span class="text-sm font-semibold">{{ t(`tasks.${task.kind}`) }} · {{ t(`tasks.${task.status}`) }}</span>
          <time class="text-xs text-[var(--text-secondary)]">{{ new Date(task.started).toLocaleString() }}</time>
        </div>
        <p class="text-sm break-all">{{ task.name }}</p>
        <progress v-if="task.status === 'running'" class="w-full" :value="task.progress" max="100" />
        <p v-if="task.details" class="text-xs text-[var(--text-secondary)] whitespace-pre-wrap break-all max-h-32 overflow-auto">{{ task.details }}</p>
        <div class="flex flex-wrap justify-end gap-2">
          <button v-if="task.status === 'running' && canCancelTask(task.id)" class="glass-effect rounded-md px-3 py-1.5 text-sm" @click="cancelTask(task.id)">{{ t('buttons.cancel') }}</button>
          <button v-if="['error','warning','cancelled'].includes(task.status) && canRetryTask(task.id)" class="glass-effect rounded-md px-3 py-1.5 text-sm" @click="retryTask(task.id).catch(error => notify(String(error)))">{{ t('tasks.retry') }}</button>
          <button v-if="task.output" class="glass-effect rounded-md px-3 py-1.5 text-sm" @click="openFolder(task.output)">{{ t('buttons.open_extract_folder') }}</button>
        </div>
      </article>
    </div>
  </section>
</template>

<script setup lang="ts">
import { t } from '../i18n';
import { openFolder } from '../lib/extraction';
import { notify } from '../lib/notifications';
import { taskRecords, canCancelTask, canRetryTask, cancelTask, retryTask } from '../lib/tasks';
</script>

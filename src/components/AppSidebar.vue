<template>
  <aside
    :inert="inert"
    class="app-sidebar flex flex-col bg-[var(--bg-secondary)]"
    aria-label="Navigation"
  >
    <div class="sidebar-brand flex items-center">
      <span class="nav-icon-slot">
        <img src="../assets/icon.svg" alt="" width="32" height="26" class="shrink-0">
      </span>
      <h1 class="sr-only">RePKG</h1>
    </div>

    <nav class="flex flex-1 flex-col gap-1.5">
      <a
        href="#"
        class="nav-link"
        data-page="home"
        :class="{ active: page === 'home' }"
        :aria-current="page === 'home' ? 'page' : undefined"
        :aria-label="t('nav.home')"
        @click.prevent="emit('navigate', 'home')"
      >
        <span class="nav-icon-slot">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="m3 10 9-7 9 7v9.5A1.5 1.5 0 0 1 19.5 21H4.5A1.5 1.5 0 0 1 3 19.5Z" />
            <path d="M9 21v-7a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v7" />
          </svg>
        </span>
        <span class="nav-tooltip" role="tooltip">{{ t('nav.home') }}</span>
      </a>

      <a
        href="#"
        class="nav-link"
        data-page="manual"
        :class="{ active: page === 'manual' }"
        :aria-current="page === 'manual' ? 'page' : undefined"
        :aria-label="t('nav.manual')"
        @click.prevent="emit('navigate', 'manual')"
      >
        <span class="nav-icon-slot">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M21 16V8a2 2 0 0 0-1-1.73l-7-4a2 2 0 0 0-2 0l-7 4A2 2 0 0 0 3 8v8a2 2 0 0 0 1 1.73l7 4a2 2 0 0 0 2 0l7-4A2 2 0 0 0 21 16Z" />
            <polyline points="3.27 6.96 12 12.01 20.73 6.96" />
            <line x1="12" y1="22.08" x2="12" y2="12" />
          </svg>
        </span>
        <span class="nav-tooltip" role="tooltip">{{ t('nav.manual') }}</span>
      </a>

      <a
        href="#"
        class="nav-link"
        data-page="pack"
        :class="{ active: page === 'pack' }"
        :aria-current="page === 'pack' ? 'page' : undefined"
        :aria-label="t('pack.title')"
        @click.prevent="emit('navigate', 'pack')"
      >
        <span class="nav-icon-slot">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <rect x="3" y="4" width="18" height="4.5" rx="1.2" />
            <path d="M5 8.5V19a1.5 1.5 0 0 0 1.5 1.5h11A1.5 1.5 0 0 0 19 19V8.5" />
            <line x1="10" y1="13" x2="14" y2="13" />
          </svg>
        </span>
        <span class="nav-tooltip" role="tooltip">{{ t('pack.title') }}</span>
      </a>

      <a
        href="#"
        class="nav-link"
        data-page="tasks"
        :class="{ active: page === 'tasks' }"
        :aria-current="page === 'tasks' ? 'page' : undefined"
        :aria-label="tasksLabel"
        @click.prevent="emit('navigate', 'tasks')"
      >
        <span class="nav-icon-slot">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <rect x="4" y="3" width="16" height="18" rx="2.5" />
            <path d="m8 9 2 2 4-4" />
            <line x1="8" y1="15.5" x2="16" y2="15.5" />
          </svg>
          <span v-if="runningTasks > 0" class="nav-badge-compact" aria-hidden="true">{{ runningBadge }}</span>
        </span>
        <span class="nav-tooltip" role="tooltip">
          {{ t('tasks.title') }}<template v-if="runningTasks > 0"> · {{ runningBadge }}</template>
        </span>
      </a>

      <a
        href="#"
        class="nav-link mt-auto"
        data-page="settings"
        :class="{ active: page === 'settings' }"
        :aria-current="page === 'settings' ? 'page' : undefined"
        :aria-label="t('nav.settings')"
        @click.prevent="emit('navigate', 'settings')"
      >
        <span class="nav-icon-slot">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z" />
            <circle cx="12" cy="12" r="3" />
          </svg>
          <span v-if="hasUpdate" class="nav-dot-compact" aria-hidden="true" />
        </span>
        <span class="nav-tooltip" role="tooltip">{{ t('nav.settings') }}</span>
      </a>
    </nav>
  </aside>
</template>

<script setup lang="ts">
import { computed } from 'vue';
import { t } from '../i18n';
import { taskRecords } from '../lib/tasks';

export type NavPage = 'home' | 'manual' | 'pack' | 'tasks' | 'settings';

defineProps<{
  page: NavPage;
  inert?: boolean;
  hasUpdate?: boolean;
}>();

const emit = defineEmits<{ navigate: [page: NavPage] }>();

const runningTasks = computed(() =>
  taskRecords.value.reduce((count, item) => count + (item.status === 'running' ? 1 : 0), 0),
);
const runningBadge = computed(() => (runningTasks.value > 9 ? '9+' : String(runningTasks.value)));
const tasksLabel = computed(() =>
  runningTasks.value > 0 ? `${t('tasks.title')} (${runningTasks.value})` : t('tasks.title'),
);
</script>

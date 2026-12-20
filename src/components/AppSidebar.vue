<template>
  <aside
    :inert="inert"
    class="app-sidebar flex flex-col bg-[var(--bg-secondary)]"
    :class="{ 'is-expanded': expanded }"
    aria-label="Navigation"
  >
    <div class="sidebar-brand flex items-center">
      <span class="nav-icon-slot">
        <img src="../assets/icon.svg" alt="" width="32" height="26" class="shrink-0">
      </span>
      <span class="nav-content-clip">
        <span class="sidebar-brand-name">RePKG-GUI</span>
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
        <span class="nav-content-clip">
          <span class="nav-label">{{ t('nav.home') }}</span>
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
        <span class="nav-content-clip">
          <span class="nav-label">{{ t('nav.manual') }}</span>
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
        <span class="nav-content-clip">
          <span class="nav-label">{{ t('pack.title') }}</span>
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
        <span class="nav-content-clip">
          <span class="nav-label">{{ t('tasks.title') }}</span>
          <span v-if="runningTasks > 0" class="nav-badge-inline" aria-hidden="true">{{ runningBadge }}</span>
        </span>
        <span class="nav-tooltip" role="tooltip">
          {{ t('tasks.title') }}<template v-if="runningTasks > 0"> · {{ runningBadge }}</template>
        </span>
      </a>

      <div class="mt-auto flex flex-col gap-1.5">
        <a
          href="#"
          class="nav-link"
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
          <span class="nav-content-clip">
            <span class="nav-label">{{ t('nav.settings') }}</span>
            <span v-if="hasUpdate" class="nav-dot-inline" aria-hidden="true" />
          </span>
          <span class="nav-tooltip" role="tooltip">{{ t('nav.settings') }}</span>
        </a>

        <button
          type="button"
          class="nav-link sidebar-toggle"
          :aria-expanded="expanded"
          :aria-label="toggleLabel"
          @click="toggle"
        >
          <span class="nav-icon-slot">
            <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <rect x="3" y="3" width="18" height="18" rx="2.5" />
              <line x1="9" y1="3" x2="9" y2="21" />
              <path class="sidebar-toggle-chevron" d="m14 9 3 3-3 3" />
            </svg>
          </span>
          <span class="nav-content-clip">
            <span class="nav-label">{{ toggleLabel }}</span>
          </span>
          <span class="nav-tooltip" role="tooltip">{{ toggleLabel }}</span>
        </button>
      </div>
    </nav>
  </aside>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, watch } from 'vue';
import { t } from '../i18n';
import { createSidebarState, SIDEBAR_NARROW_QUERY } from '../lib/sidebar';
import { captureSidebarFlip, playSidebarFlip } from '../lib/sidebar-motion';
import { taskRecords } from '../lib/tasks';

export type NavPage = 'home' | 'manual' | 'pack' | 'tasks' | 'settings';

const props = defineProps<{
  page: NavPage;
  inert?: boolean;
  hasUpdate?: boolean;
}>();

const emit = defineEmits<{ navigate: [page: NavPage] }>();

const sidebar = createSidebarState();
const expanded = sidebar.expanded;

function applyExpansionChange(mutate: () => void) {
  const previous = expanded.value;
  const snapshot = captureSidebarFlip();
  mutate();
  if (expanded.value === previous) return;
  sidebar.syncDocumentClass();
  playSidebarFlip(snapshot);
}

function toggle() {
  applyExpansionChange(() => sidebar.toggle());
}

const runningTasks = computed(() =>
  taskRecords.value.reduce((count, item) => count + (item.status === 'running' ? 1 : 0), 0),
);
const runningBadge = computed(() => (runningTasks.value > 9 ? '9+' : String(runningTasks.value)));
const tasksLabel = computed(() =>
  runningTasks.value > 0 ? `${t('tasks.title')} (${runningTasks.value})` : t('tasks.title'),
);
const toggleLabel = computed(() => t(expanded.value ? 'nav.collapse_sidebar' : 'nav.expand_sidebar'));

let mediaQuery: MediaQueryList | undefined;
function onMediaChange(event: MediaQueryListEvent) {
  applyExpansionChange(() => sidebar.setNarrow(event.matches));
}

watch(expanded, () => sidebar.syncDocumentClass(), { immediate: true });

onMounted(() => {
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    mediaQuery = window.matchMedia(SIDEBAR_NARROW_QUERY);
    sidebar.setNarrow(mediaQuery.matches);
    mediaQuery.addEventListener('change', onMediaChange);
  }
  sidebar.syncDocumentClass();
});

onUnmounted(() => {
  mediaQuery?.removeEventListener('change', onMediaChange);
  if (typeof document !== 'undefined') {
    document.documentElement.classList.remove('sidebar-expanded');
  }
});
</script>

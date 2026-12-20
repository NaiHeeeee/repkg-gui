import { computed, ref } from 'vue';

export const SIDEBAR_STORAGE_KEY = 'repkg-sidebar-expanded';
export const SIDEBAR_NARROW_QUERY = '(max-width: 899px)';

function readStoredPreference(): boolean {
  try {
    return localStorage.getItem(SIDEBAR_STORAGE_KEY) === '1';
  } catch {
    return false;
  }
}

function writeStoredPreference(value: boolean) {
  try {
    localStorage.setItem(SIDEBAR_STORAGE_KEY, value ? '1' : '0');
  } catch {
    /* Storage persistence is optional. */
  }
}

function readInitialNarrow(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return false;
  }
  return window.matchMedia(SIDEBAR_NARROW_QUERY).matches;
}

export function createSidebarState(
  initialPreferred = readStoredPreference(),
  initialNarrow = readInitialNarrow(),
) {
  const preferredExpanded = ref(initialPreferred);
  const narrow = ref(initialNarrow);
  const narrowOverride = ref(false);

  const expanded = computed(() => (narrow.value ? narrowOverride.value : preferredExpanded.value));

  function setNarrow(isNarrow: boolean) {
    if (narrow.value === isNarrow) return;
    narrow.value = isNarrow;
    narrowOverride.value = false;
  }

  function toggle() {
    if (narrow.value) {
      narrowOverride.value = !narrowOverride.value;
      return;
    }
    preferredExpanded.value = !preferredExpanded.value;
    writeStoredPreference(preferredExpanded.value);
  }

  function syncDocumentClass() {
    if (typeof document !== 'undefined') {
      document.documentElement.classList.toggle('sidebar-expanded', expanded.value);
    }
  }

  return {
    preferredExpanded,
    narrow,
    expanded,
    setNarrow,
    toggle,
    syncDocumentClass,
  };
}

import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createServer } from 'vite';

async function loadSidebarModule(t, modulePath = '/lib/sidebar.ts') {
  const server = await createServer({
    configFile: false,
    root: 'src',
    optimizeDeps: { noDiscovery: true },
    server: { middlewareMode: true, hmr: false },
  });
  t.after(() => server.close());
  return server.ssrLoadModule(modulePath);
}

function createMemoryStorage() {
  const map = new Map();
  return {
    getItem: key => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => {
      map.set(key, String(value));
    },
    removeItem: key => {
      map.delete(key);
    },
    clear: () => map.clear(),
  };
}

test('createSidebarState persists desktop preference and restores it', async t => {
  const prevStorage = globalThis.localStorage;
  const storage = createMemoryStorage();
  globalThis.localStorage = storage;
  t.after(() => {
    globalThis.localStorage = prevStorage;
  });

  const { createSidebarState, SIDEBAR_STORAGE_KEY } = await loadSidebarModule(t);

  const first = createSidebarState();
  assert.equal(first.expanded.value, false);
  assert.equal(first.preferredExpanded.value, false);

  first.toggle();
  assert.equal(first.expanded.value, true);
  assert.equal(first.preferredExpanded.value, true);
  assert.equal(storage.getItem(SIDEBAR_STORAGE_KEY), '1');

  const restored = createSidebarState();
  assert.equal(restored.expanded.value, true);
  assert.equal(restored.preferredExpanded.value, true);

  restored.toggle();
  assert.equal(restored.expanded.value, false);
  assert.equal(storage.getItem(SIDEBAR_STORAGE_KEY), '0');
});

test('narrow viewport auto-collapses without clobbering saved preference', async t => {
  const prevStorage = globalThis.localStorage;
  const storage = createMemoryStorage();
  globalThis.localStorage = storage;
  t.after(() => {
    globalThis.localStorage = prevStorage;
  });

  const { createSidebarState, SIDEBAR_STORAGE_KEY } = await loadSidebarModule(t);
  storage.setItem(SIDEBAR_STORAGE_KEY, '1');

  const sidebar = createSidebarState();
  assert.equal(sidebar.expanded.value, true);

  sidebar.setNarrow(true);
  assert.equal(sidebar.narrow.value, true);
  assert.equal(sidebar.expanded.value, false);
  assert.equal(sidebar.preferredExpanded.value, true);
  assert.equal(storage.getItem(SIDEBAR_STORAGE_KEY), '1');

  // Temporary override while narrow does not overwrite persisted desktop preference
  sidebar.toggle();
  assert.equal(sidebar.expanded.value, true);
  assert.equal(storage.getItem(SIDEBAR_STORAGE_KEY), '1');

  sidebar.toggle();
  assert.equal(sidebar.expanded.value, false);
  assert.equal(storage.getItem(SIDEBAR_STORAGE_KEY), '1');

  // Widening restores the saved desktop preference
  sidebar.setNarrow(false);
  assert.equal(sidebar.narrow.value, false);
  assert.equal(sidebar.expanded.value, true);
});

test('syncDocumentClass reflects expanded state on documentElement', async t => {
  const prevDocument = globalThis.document;
  const classes = new Set();
  globalThis.document = {
    documentElement: {
      classList: {
        toggle(name, force) {
          if (force) classes.add(name);
          else classes.delete(name);
        },
      },
    },
  };
  t.after(() => {
    globalThis.document = prevDocument;
  });

  const { createSidebarState } = await loadSidebarModule(t);
  const sidebar = createSidebarState(false, false);

  sidebar.syncDocumentClass();
  assert.equal(classes.has('sidebar-expanded'), false);

  sidebar.toggle();
  sidebar.syncDocumentClass();
  assert.equal(classes.has('sidebar-expanded'), true);

  sidebar.setNarrow(true);
  sidebar.syncDocumentClass();
  assert.equal(classes.has('sidebar-expanded'), false);
});

test('all desktop locales define sidebar labels and toggle strings', () => {
  for (const locale of ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']) {
    const json = JSON.parse(readFileSync(`src/i18n/locales/${locale}.json`, 'utf8'));
    for (const key of ['home', 'manual', 'settings', 'expand_sidebar', 'collapse_sidebar']) {
      assert.equal(typeof json.nav?.[key], 'string', `${locale} missing nav.${key}`);
      assert.ok(json.nav[key].trim().length > 0, `${locale} empty nav.${key}`);
    }
  }
});

test('AppSidebar uses unified stroke icons, custom tooltips without native title, and no divider', () => {
  const source = readFileSync('src/components/AppSidebar.vue', 'utf8');
  const svgs = source.match(/<svg\b[^>]*>/g) ?? [];
  assert.equal(svgs.length, 6, 'expected 5 nav icons + 1 toggle icon');
  for (const svg of svgs) {
    assert.match(svg, /width="20"/);
    assert.match(svg, /height="20"/);
    assert.match(svg, /viewBox="0 0 24 24"/);
    assert.match(svg, /stroke-width="1\.8"/);
  }
  assert.equal(/\b:?title=/.test(source), false, 'native title attribute should be omitted in favor of .nav-tooltip');
  assert.equal(/<hr\b/.test(source), false, 'sidebar should not include horizontal dividers');
  assert.match(source, /sidebar-toggle-chevron/, 'toggle icon should rotate chevron smoothly');
  assert.match(source, /nav-content-clip/, 'labels and inline badges should use clip wrapper');
});

test('createSidebarState reads narrow viewport synchronously on initial creation', async t => {
  const prevStorage = globalThis.localStorage;
  const prevWindow = globalThis.window;
  const storage = createMemoryStorage();
  storage.setItem('repkg-sidebar-expanded', '1');
  globalThis.localStorage = storage;
  globalThis.window = {
    matchMedia: query => ({ matches: query === '(max-width: 899px)' }),
  };
  t.after(() => {
    globalThis.localStorage = prevStorage;
    globalThis.window = prevWindow;
  });

  const { createSidebarState } = await loadSidebarModule(t);
  const sidebar = createSidebarState();
  assert.equal(sidebar.narrow.value, true);
  assert.equal(sidebar.preferredExpanded.value, true);
  assert.equal(sidebar.expanded.value, false);
});

test('sidebar FLIP transform helper computes position, card scale, and skips sub-pixel jitter', async t => {
  const { computeFlipTransform, buildFlipTransformValue } = await loadSidebarModule(t, '/lib/sidebar-motion.ts');

  const noMove = computeFlipTransform(
    { left: 100, top: 40, width: 120, height: 36 },
    { left: 100.3, top: 40.2, width: 120, height: 36 },
    false,
  );
  assert.equal(noMove, null);

  const buttonWrap = computeFlipTransform(
    { left: 680, top: 20, width: 88, height: 36 },
    { left: 520, top: 64, width: 110, height: 36 },
    false,
  );
  assert.ok(buttonWrap);
  assert.equal(buttonWrap.dx, 160);
  assert.equal(buttonWrap.dy, -44);
  assert.equal(buttonWrap.scale, false);
  assert.equal(buildFlipTransformValue(buttonWrap), 'translate3d(160.00px, -44.00px, 0)');

  const cardReflow = computeFlipTransform(
    { left: 120, top: 100, width: 200, height: 200 },
    { left: 246, top: 144, width: 160, height: 160 },
    true,
  );
  assert.ok(cardReflow);
  assert.equal(cardReflow.dx, -126);
  assert.equal(cardReflow.dy, -44);
  assert.equal(cardReflow.scale, true);
  assert.equal(cardReflow.sx, 1.25);
  assert.equal(cardReflow.sy, 1.25);
  assert.equal(buildFlipTransformValue(cardReflow), 'translate3d(-126.00px, -44.00px, 0) scale(1.2500, 1.2500)');
});

test('index.html pre-paint boot script and WallpaperLibrary FLIP/skeleton markers are wired', () => {
  const html = readFileSync('src/index.html', 'utf8');
  assert.match(html, /class="glass-disabled app-booting"/);
  assert.match(html, /repkg-sidebar-expanded/);
  assert.match(html, /repkg-ui-boot-v1/);

  const library = readFileSync('src/components/WallpaperLibrary.vue', 'utf8');
  assert.match(library, /data-sidebar-flip="items"/);
  assert.match(library, /data-sidebar-flip="cards"/);
  assert.match(library, /wallpaper-skeleton/);

  const css = readFileSync('src/css/styles.css', 'utf8');
  assert.match(css, /\.page\s*\{[^}]*overflow-x:\s*hidden;/s, '.page must suppress horizontal scrollbars during FLIP');
  assert.match(css, /\.btn-blue\s*\{[^}]*background-color:\s*var\(--accent-wash\);/s, '.btn-blue should use tonal accent wash');

  const pack = readFileSync('src/components/PackWorkbench.vue', 'utf8');
  assert.equal(/\.pack-tab\[aria-pressed="true"\]/.test(pack), false, 'PackWorkbench should inherit unified global pressed style');
});

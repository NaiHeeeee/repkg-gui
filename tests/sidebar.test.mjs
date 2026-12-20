import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';

test('all desktop locales retain the fixed sidebar navigation labels', () => {
  for (const locale of ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']) {
    const json = JSON.parse(readFileSync(`src/i18n/locales/${locale}.json`, 'utf8'));
    for (const key of ['home', 'manual', 'settings']) {
      assert.equal(typeof json.nav?.[key], 'string', `${locale} missing nav.${key}`);
      assert.ok(json.nav[key].trim().length > 0, `${locale} empty nav.${key}`);
    }
    assert.ok(json.pack?.title);
    assert.ok(json.tasks?.title);
    assert.equal(Object.hasOwn(json.nav, 'expand_sidebar'), false);
    assert.equal(Object.hasOwn(json.nav, 'collapse_sidebar'), false);
  }
});

test('AppSidebar has five fixed navigation links, consistent icons, and accessible tooltips', () => {
  const source = readFileSync('src/components/AppSidebar.vue', 'utf8');
  const svgs = source.match(/<svg\b[^>]*>/g) ?? [];
  assert.equal(svgs.length, 5);
  for (const svg of svgs) {
    assert.match(svg, /width="20"/);
    assert.match(svg, /height="20"/);
    assert.match(svg, /viewBox="0 0 24 24"/);
    assert.match(svg, /stroke-width="1\.8"/);
  }
  assert.deepEqual([...source.matchAll(/data-page="([^"]+)"/g)].map(match => match[1]), [
    'home', 'manual', 'pack', 'tasks', 'settings',
  ]);
  assert.equal((source.match(/:aria-current=/g) ?? []).length, 5);
  assert.equal((source.match(/role="tooltip"/g) ?? []).length, 5);
  assert.match(source, /nav-badge-compact/);
  assert.match(source, /nav-dot-compact/);
  assert.match(source, /class="nav-link mt-auto"/);
  assert.doesNotMatch(source, /sidebar-toggle|is-expanded|createSidebarState|sidebar-motion|nav-content-clip/);
  assert.doesNotMatch(source, /\b:?title=|<hr\b/);
});

test('fixed sidebar uses no persisted expansion or width animation and gives workspaces their available width', () => {
  const html = readFileSync('src/index.html', 'utf8');
  assert.match(html, /class="glass-disabled app-booting"/);
  assert.match(html, /repkg-ui-boot-v1/);
  assert.doesNotMatch(html, /repkg-sidebar-expanded|sidebar-expanded/);
  assert.equal(existsSync('src/lib/sidebar.ts'), false);
  assert.equal(existsSync('src/lib/sidebar-motion.ts'), false);

  const library = readFileSync('src/components/WallpaperLibrary.vue', 'utf8');
  assert.doesNotMatch(library, /data-sidebar-flip/);
  assert.match(library, /wallpaper-skeleton/);

  const css = readFileSync('src/css/styles.css', 'utf8');
  assert.match(css, /\.app-layout > aside\s*\{[^}]*width:\s*var\(--rail-width\)/s);
  assert.match(css, /\.workspace-shell\s*\{[^}]*width:\s*100%;/s);
  assert.match(css, /\.page\s*\{[^}]*overflow-x:\s*hidden;/s);
  assert.doesNotMatch(css, /sidebar-expanded|rail-expanded-width|motion-sidebar/);
  const railRules = css.match(/\.app-layout > aside\s*\{[^}]*\}/g) ?? [];
  for (const rule of railRules) assert.doesNotMatch(rule, /transition(?:-property)?:\s*[^;]*(?:width|all)/);
  assert.match(css, /\.btn-blue\s*\{[^}]*background-color:\s*var\(--action-bg\);/s);
});

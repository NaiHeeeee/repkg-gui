import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { createServer } from 'vite';
import { effectScope, nextTick, ref } from 'vue';

async function setup(t, disk, apply, initialize = true) {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const classes = new Set();
  globalThis.document = {
    documentElement: { classList: {
      remove: name => classes.delete(name),
      toggle: (name, active) => active ? classes.add(name) : classes.delete(name)
    } },
    createElement: () => ({})
  };
  globalThis.isTauri = true;
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') return { status: 'ready', value: disk };
    if (command === 'get_home_dir') return 'C:\User';
    if (command === 'write_settings_file') return void Object.assign(disk, args.changes);
    if (command === 'set_window_backdrop') return apply(args);
    throw new Error(command);
  } } };
  const api = await server.ssrLoadModule('/lib/settings.ts');
  if (initialize) await api.initializeSettings();
  return { server, api, classes };
}

test('legacy glass preference survives loading, validated imports and default reset', async t => {
  const disk = { 'glass-effect': true };
  const { api } = await setup(t, disk);
  const { settings, importLegacySettings, resetSettingsToDefaults } = api;
  assert.equal(settings['glass-effect'], true);
  assert.equal(settings['glass-strength'], 'standard');
  assert.equal(settings['window-backdrop'], 'mica');
  const load = data => importLegacySettings(new File([JSON.stringify(data)], 'settings.json'));
  await load({ 'glass-strength': 'strong', 'window-backdrop': 'mica_alt' });
  await load({ 'glass-effect': true });
  assert.equal(settings['glass-strength'], 'strong');
  assert.equal(settings['window-backdrop'], 'mica_alt');
  await assert.rejects(load({ 'glass-strength': 'opaque' }), /glass-strength/);
  await assert.rejects(load({ 'window-backdrop': 'blur' }), /window-backdrop/);
  assert.equal(disk['window-backdrop'], 'mica_alt');
  assert.equal(disk['glass-strength'], 'strong');
  assert.equal(await resetSettingsToDefaults(), true);
  assert.equal(disk['glass-effect'], false);
  assert.equal(disk['glass-strength'], 'standard');
  assert.equal(disk['window-backdrop'], 'mica');
});

test('invalid stored material options fall back to conservative defaults', async t => {
  const { api: { settings } } = await setup(t, { 'glass-strength': 4, 'window-backdrop': 'bad' });
  assert.equal(settings['glass-effect'], false);
  assert.equal(settings['glass-strength'], 'standard');
  assert.equal(settings['window-backdrop'], 'mica');
});

test('native backdrop follows media visibility, theme and opt-out and ignores late success', async t => {
  const calls = [];
  let resolveOld;
  const { server, api: { settings }, classes } = await setup(t, {
    'glass-effect': true, 'glass-strength': 'subtle', 'window-backdrop': 'acrylic'
  }, async args => {
    calls.push(args);
    if (args.backdrop === 'acrylic' && !args.dark) return new Promise(resolve => { resolveOld = resolve; });
    if (args.backdrop === 'mica_alt') return 'unsupported';
    return args.backdrop === 'none' ? 'solid' : 'active';
  });
  const { useWindowBackdrop } = await server.ssrLoadModule('/lib/window-backdrop.ts');
  const dark = ref(false);
  const scope = effectScope();
  t.after(() => scope.stop());
  const { unsupported, wallpaperState, wallpaperVisible } = scope.run(() => useWindowBackdrop(dark));
  wallpaperState.value = 'inactive';
  await nextTick();
  const active = () => classes.has('native-backdrop');
  const settle = async () => { await nextTick(); await new Promise(resolve => setImmediate(resolve)); };
  assert.equal(settings['glass-strength'], 'subtle');
  assert.deepEqual(calls.at(-1), { backdrop: 'acrylic', dark: false, followSystem: true });
  wallpaperState.value = 'visible';
  assert.equal(wallpaperVisible.value, true);
  await settle();
  assert.equal(calls.at(-1).backdrop, 'none');
  resolveOld('active');
  await settle();
  assert.equal(active(), false);
  settings['window-backdrop'] = 'mica';
  await settle();
  assert.deepEqual(calls.map(call => call.backdrop), ['none', 'acrylic', 'none']);
  wallpaperState.value = 'inactive';
  await settle();
  assert.equal(active(), true);
  dark.value = true;
  await settle();
  assert.deepEqual(calls.at(-1), { backdrop: 'mica', dark: true, followSystem: true });
  settings.theme = 'dark';
  await settle();
  assert.deepEqual(calls.at(-1), { backdrop: 'mica', dark: true, followSystem: false });
  settings.theme = 'system';
  await settle();
  assert.deepEqual(calls.at(-1), { backdrop: 'mica', dark: true, followSystem: true });
  settings['window-backdrop'] = 'mica_alt';
  await settle();
  assert.equal(unsupported.value, true);
  assert.equal(active(), false);
  settings['window-backdrop'] = 'none';
  await settle();
  assert.equal(active(), false);
  settings['window-backdrop'] = 'acrylic';
  await settle();
  assert.equal(active(), true);
  settings['glass-effect'] = false;
  await settle();
  assert.deepEqual(calls.at(-1), { backdrop: 'none', dark: true, followSystem: true });
  assert.equal(active(), false);
});

test('startup reserves a solid base through local resolution and first frame, then falls back on failure', async t => {
  const calls = [];
  const disk = {
    'glass-effect': true,
    'custom-background': { enabled: true, isLocalFile: true, fileName: 'test.mp4', filePath: 'cached', type: 'video', opacity: 0.5 }
  };
  const { server, api, classes } = await setup(t, disk, async ({ backdrop }) => {
    calls.push(backdrop);
    return backdrop === 'none' ? 'solid' : 'active';
  }, false);
  const { useWindowBackdrop } = await server.ssrLoadModule('/lib/window-backdrop.ts');
  const scope = effectScope();
  t.after(() => scope.stop());
  const { wallpaperState: wallpaper, wallpaperVisible } = scope.run(() => useWindowBackdrop(ref(false)));
  assert.equal(wallpaperVisible.value, false);
  const settle = () => new Promise(resolve => setImmediate(resolve));
  assert.equal(await api.initializeSettings(), true);
  assert.equal(api.settings['glass-effect'], true);
  assert.equal(wallpaper.value, 'loading');
  await settle();
  assert.deepEqual(calls, ['none']);
  wallpaper.value = 'visible';
  assert.equal(wallpaperVisible.value, true);
  await settle();
  assert.deepEqual(calls, ['none']);
  wallpaper.value = 'inactive';
  await settle();
  assert.equal(classes.has('native-backdrop'), true);
  wallpaper.value = 'loading';
  await settle();
  assert.equal(classes.has('native-backdrop'), false);
  wallpaper.value = 'inactive';
  await settle();
  assert.deepEqual(calls, ['none', 'mica', 'none', 'mica']);
});


test('system mode reads the native preference even when the WebView color scheme is pinned', async t => {
  const { server, api: { settings } } = await setup(t, { theme: 'system' }, () => 'solid');
  const originalMatchMedia = globalThis.matchMedia;
  const originalWindow = globalThis.window;
  const media = new EventTarget();
  media.matches = false;
  globalThis.matchMedia = () => media;
  let nativeDark = true;
  let refresh;
  const events = new EventTarget();
  const invoke = originalWindow.__TAURI_INTERNALS__.invoke;
  globalThis.window = {
    __TAURI_INTERNALS__: { invoke(command, args) {
      if (command === 'get_system_theme_dark') return Promise.resolve(nativeDark);
      return invoke(command, args);
    } },
    addEventListener: events.addEventListener.bind(events),
    removeEventListener: events.removeEventListener.bind(events),
    setInterval(callback) { refresh = callback; return 1; },
    clearInterval() { refresh = undefined; }
  };
  const { useSystemTheme } = await server.ssrLoadModule('/lib/window-backdrop.ts');
  const scope = effectScope();
  t.after(() => { scope.stop(); globalThis.window = originalWindow; globalThis.matchMedia = originalMatchMedia; });
  const dark = scope.run(useSystemTheme);
  const settle = async () => { await nextTick(); await new Promise(resolve => setImmediate(resolve)); };
  await settle();
  assert.equal(dark.value, true);
  assert.equal(media.matches, false);
  nativeDark = false;
  await refresh();
  assert.equal(dark.value, false);
  settings.theme = 'dark';
  await settle();
  assert.equal(dark.value, true);
  assert.equal(refresh, undefined);
  settings.theme = 'system';
  await settle();
  assert.equal(dark.value, false);
  nativeDark = true;
  events.dispatchEvent(new Event('focus'));
  await settle();
  assert.equal(dark.value, true);
});

test('glass intensity overrides share the active glass selector and add strength specificity', () => {
  const css = readFileSync(new URL('../src/css/styles.css', import.meta.url), 'utf8');
  const active = 'html:not(.glass-disabled):is(.wallpaper-visible, .native-backdrop)';
  const standard = css.indexOf(active + ' {');
  assert.ok(standard >= 0);
  for (const strength of ['subtle', 'strong']) {
    const override = css.indexOf(active + '[data-glass-strength="' + strength + '"] {');
    assert.ok(override > standard);
    assert.ok(css.slice(override, css.indexOf('}', override)).includes('--glass-blur:'));
  }
});

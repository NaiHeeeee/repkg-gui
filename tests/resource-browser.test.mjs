import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { createServer } from 'vite';
import { canUseResourceBackground, copyResourceImage } from '../src/lib/resource-preview.ts';

test('all four desktop locales define matching analyze keys', () => {
  const keys = [
    'title', 'sizes', 'size_distribution', 'largest_files', 'textures',
    'dependencies', 'unused', 'unresolved', 'no_dependencies',
    'no_scene_root', 'no_unused', 'unused_summary',
  ];
  for (const locale of ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']) {
    const data = JSON.parse(readFileSync(new URL(`../src/i18n/locales/${locale}.json`, import.meta.url), 'utf8'));
    for (const key of keys) {
      assert.equal(typeof data.analyze?.[key], 'string', `missing analyze.${key} in ${locale}`);
      assert.ok(data.analyze[key].length > 0, `empty analyze.${key} in ${locale}`);
    }
  }
});

test('resource background eligibility respects supported extensions, package limits and media kinds', () => {
  const entry = (kind, name, size = 10) => ({ kind, name, size });
  for (const ext of ['jpg', 'jpeg', 'png', 'GIF', 'webp']) assert.equal(canUseResourceBackground(entry('image', 'a.' + ext)), true);
  for (const ext of ['mp4', 'webm', 'mov', 'avi']) assert.equal(canUseResourceBackground(entry('video', 'a.' + ext)), true);
  assert.equal(canUseResourceBackground(entry('tex', 'a.tex')), true);
  for (const [kind, name] of [['audio', 'a.mp3'], ['text', 'a.txt'], ['image', 'a.bmp'], ['video', 'a.mkv'], ['other', 'a.bin']]) {
    assert.equal(canUseResourceBackground(entry(kind, name)), false);
  }
  assert.equal(canUseResourceBackground(entry('video', 'a.mp4', 64 * 1024 * 1024)), true);
  assert.equal(canUseResourceBackground(entry('video', 'a.mp4', 64 * 1024 * 1024 + 1)), false);
  assert.equal(canUseResourceBackground(entry('tex', 'a.tex', 0)), false);
});

test('copy resource image writes PNG at native dimensions and releases its canvas', async () => {
  const originalNavigator = Object.getOwnPropertyDescriptor(globalThis, 'navigator');
  const draws = [];
  const writes = [];
  const media = {};
  const canvas = {
    width: 0, height: 0,
    getContext() { return { drawImage(...args) { draws.push(args); } }; },
    toBlob(callback, type) { callback(new Blob(['png'], { type })); },
  };
  Object.defineProperty(globalThis, 'navigator', { configurable: true, value: {
    clipboard: { async write([item]) { writes.push(await item.data['image/png']); } },
  } });
  globalThis.document = { createElement: () => canvas };
  globalThis.ClipboardItem = class { constructor(data) { this.data = data; } };
  try {
    await copyResourceImage(media, 1920, 1080);
    assert.deepEqual(draws, [[media, 0, 0, 1920, 1080]]);
    assert.equal(writes[0].type, 'image/png');
    assert.deepEqual([canvas.width, canvas.height], [0, 0]);
    globalThis.navigator.clipboard.write = async () => { throw new Error('denied'); };
    await assert.rejects(copyResourceImage(media, 5, 7), /denied/);
    assert.deepEqual([canvas.width, canvas.height], [0, 0]);
    delete globalThis.navigator.clipboard;
    await assert.rejects(copyResourceImage(media, 5, 7), /Clipboard unavailable/);
  } finally {
    if (originalNavigator) Object.defineProperty(globalThis, 'navigator', originalNavigator);
    else delete globalThis.navigator;
    delete globalThis.document;
    delete globalThis.ClipboardItem;
  }
});

test('resource background applies only the verified index, preserves opacity and reports failures', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const calls = [];
  const file = { filePath: 'C:\\cache\\asset.png', fileName: 'asset.png', fileSize: 42 };
  let response = file;
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    calls.push([command, args]);
    if (command === 'read_settings_file') return { status: 'ready', value: { 'custom-background': { enabled: false, opacity: 0.67 } } };
    if (command === 'cache_resource_background') return response;
    if (command === 'write_settings_file') return;
    throw new Error(command);
  } } };
  try {
    const { setLanguage } = await server.ssrLoadModule('/i18n/index.ts');
    const { settings, backgroundImported } = await server.ssrLoadModule('/lib/settings.ts');
    const bg = await server.ssrLoadModule('/lib/wallpaper-background.ts');
    setLanguage('en-US');
    const result = await bg.applyResourceBackground('D:\\source.pkg', 'version-1', 7, 'Wallpaper');
    assert.equal(result, true);
    const state = settings['custom-background'];
    assert.deepEqual(state, { ...file, enabled: true, opacity: 0.67, type: 'image', fileType: 'image/png', isLocalFile: true, url: null, wallpaperName: 'Wallpaper' });
    assert.equal(bg.success.value, true);
    assert.equal(bg.saving.value, false);
    assert.equal(bg.pickerOpen.value, false);
    assert.equal(backgroundImported.value, 1);
    assert.deepEqual(calls.find(([command]) => command === 'cache_resource_background')[1], { path: 'D:\\source.pkg', version: 'version-1', index: 7 });
    const writes = calls.filter(([command]) => command === 'write_settings_file').length;
    response = Promise.reject(new Error('Package changed. Reopen the browser.'));
    assert.equal(await bg.applyResourceBackground('D:\\source.pkg', 'stale', 3, 'Changed'), false);
    assert.equal(settings['custom-background'], state);
    assert.match(bg.problem.value, /Could not apply/);
    assert.equal(calls.filter(([command]) => command === 'write_settings_file').length, writes);
    response = Promise.reject(new Error('Resource exceeds 64 MiB'));
    assert.equal(await bg.applyResourceBackground('D:\\source.pkg', 'version-1', 8, 'Large'), false);
    assert.match(bg.problem.value, /64 MiB/);
    assert.equal(bg.saving.value, false);
    let finish;
    response = new Promise(resolve => { finish = resolve; });
    const pending = bg.applyResourceBackground('D:\\source.pkg', 'version-1', 9, 'Video');
    assert.equal(bg.saving.value, true);
    assert.equal(await bg.applyResourceBackground('D:\\source.pkg', 'version-1', 10, 'Duplicate'), false);
    finish({ ...file, filePath: 'C:\\cache\\video.mp4', fileName: 'video.mp4' });
    assert.equal(await pending, true);
    assert.equal(settings['custom-background'].type, 'video');
    assert.equal(settings['custom-background'].wallpaperName, 'Video');
    assert.equal(bg.saving.value, false);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { createServer } from 'vite';
import { canUseResourceBackground, copyResourceImage, resourcePageForIndex } from '../src/lib/resource-preview.ts';

test('all four desktop locales define matching analyze keys', () => {
  const keys = [
    'title', 'sizes', 'size_distribution', 'folder_distribution', 'root_folder',
    'largest_files', 'textures', 'dependencies', 'unused', 'unresolved',
    'no_dependencies', 'no_scene_root', 'incomplete_graph', 'no_unused', 'unused_summary',
    'est_vram', 'vram_short', 'file_size', 'resolution', 'format', 'path',
    'source', 'target', 'status', 'status_all', 'status_resolved',
    'status_builtin', 'status_missing', 'view_grouped', 'view_flat',
    'expand_all', 'collapse_all', 'search_textures', 'search_deps',
    'search_unused', 'sort_pixels', 'sort_vram', 'sort_size', 'sort_path',
    'padding_waste', 'uncompressed_hint', 'frames_count', 'copy_report',
    'report_copied', 'report_copy_failed', 'select_unused', 'no_matches',
    'kpi_package', 'kpi_textures', 'kpi_deps', 'kpi_unused', 'reclaimable',
    'all_used', 'dep_summary_counts', 'missing_count', 'textures_count',
    'unused_count',
  ];
  for (const locale of ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']) {
    const data = JSON.parse(readFileSync(new URL(`../src/i18n/locales/${locale}.json`, import.meta.url), 'utf8'));
    for (const key of keys) {
      assert.equal(typeof data.analyze?.[key], 'string', `missing analyze.${key} in ${locale}`);
      assert.ok(data.analyze[key].length > 0, `empty analyze.${key} in ${locale}`);
    }
  }
});

test('resource analysis helpers group dependencies, filter/sort textures, detect waste and export markdown', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const {
    countDependencyStatuses,
    countTextureFormatGroups,
    filterAndSortTextures,
    filterDependencies,
    formatAnalysisReportMarkdown,
    groupDependenciesBySource,
    sharePercent,
    textureBadges,
  } = await server.ssrLoadModule('/lib/resource-analysis.ts');
  const textures = [
    {
      index: 0, path: 'materials/hero_4k.tex', size: 2_000_000, width: 3840, height: 2160,
      textureWidth: 4096, textureHeight: 4096, format: 'DXT5', isGif: false, isVideo: false,
      lz4: true, mipmapCount: 1, estimatedVramBytes: 16_777_216,
    },
    {
      index: 1, path: 'materials/raw_big.tex', size: 12_000_000, width: 2048, height: 2048,
      textureWidth: 2048, textureHeight: 2048, format: 'RGBA8888', isGif: false, isVideo: false,
      lz4: false, mipmapCount: 1, estimatedVramBytes: 16_777_216,
    },
    {
      index: 2, path: 'materials/mask.tex', size: 100_000, width: 512, height: 512,
      textureWidth: 512, textureHeight: 512, format: 'R8', isGif: false, isVideo: false,
      lz4: true, mipmapCount: 1, estimatedVramBytes: 262_144,
    },
  ];
  const heroBadges = textureBadges(textures[0]);
  assert.equal(heroBadges.resolutionTier, '4K');
  assert.equal(heroBadges.hasPadding, true);
  assert.equal(heroBadges.paddingWarning, true);
  assert.equal(heroBadges.paddingWastePct, 51);
  assert.equal(textureBadges(textures[1]).uncompressedHeavy, true);
  assert.equal(textureBadges(textures[1]).resolutionTier, '2K');

  const formatCounts = countTextureFormatGroups(textures);
  assert.equal(formatCounts.all, 3);
  assert.equal(formatCounts.dxt, 1);
  assert.equal(formatCounts.rgba, 1);
  assert.equal(formatCounts.single, 1);

  assert.deepEqual(
    filterAndSortTextures(textures, { sortBy: 'size' }).map(t => t.index),
    [1, 0, 2],
  );
  assert.deepEqual(
    filterAndSortTextures(textures, { query: 'mask', formatGroup: 'single' }).map(t => t.index),
    [2],
  );

  const deps = [
    { source: 'scene.json', sourceIndex: 0, target: 'models/a.json', resolved: true, status: 'resolved', targetIndex: 1 },
    { source: 'scene.json', sourceIndex: 0, target: 'models/util/composelayer.json', resolved: false, status: 'builtin', targetIndex: null },
    { source: 'models/a.json', sourceIndex: 1, target: 'materials/missing.tex', resolved: false, status: 'missing', targetIndex: null },
  ];
  assert.deepEqual(countDependencyStatuses(deps), { all: 3, resolved: 1, builtin: 1, missing: 1 });
  assert.equal(filterDependencies(deps, { status: 'builtin' }).length, 1);
  assert.equal(filterDependencies(deps, { query: 'missing' }).length, 1);

  const groups = groupDependenciesBySource(deps);
  assert.equal(groups.length, 2);
  assert.equal(groups[0].source, 'scene.json');
  assert.equal(groups[0].sourceIndex, 0);
  assert.equal(groups[0].resolvedCount, 1);
  assert.equal(groups[0].builtinCount, 1);
  assert.equal(groups[1].missingCount, 1);

  assert.equal(sharePercent(1, 10000), '<0.1%');
  assert.equal(sharePercent(25, 100), '25.0%');

  const md = formatAnalysisReportMarkdown('Yuuka 4K', {
    magic: 'PKGV0024', totalEntries: 10, totalBytes: 20_000_000, totalVramBytes: 33_816_576,
    hasSceneJson: true,
    sizeByKind: [{ kind: 'tex', count: 3, bytes: 14_100_000 }],
    sizeByFolder: [{ folder: 'materials', count: 3, bytes: 14_100_000 }],
    largestEntries: [], textures, dependencies: deps, unusedEntries: [], unusedBytes: 0,
  });
  assert.match(md, /# Yuuka 4K — Package Analysis/);
  assert.match(md, /Built-in: 1, Missing: 1/);
  assert.match(md, /## Missing References/);
  assert.match(md, /materials\/missing\.tex/);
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

test('analysis jump locates a later page with unchanged directory and filters', () => {
  const entries = Array.from({ length: 201 }, (_, index) => ({ index: index + 10 }));
  assert.equal(resourcePageForIndex(entries, 109), 0);
  assert.equal(resourcePageForIndex(entries, 110), 1);
  assert.equal(resourcePageForIndex(entries, 210), 2);
  assert.equal(resourcePageForIndex(entries, 211), -1);
  const browser = readFileSync(new URL('../src/components/ResourceBrowser.vue', import.meta.url), 'utf8');
  assert.match(browser, /async function jumpToEntry[\s\S]*?resourcePageForIndex\(results\.value, index\)[\s\S]*?page\.value = targetPage/);
});

import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';
import { sortWallpapers, nextSortState } from '../src/lib/library-sort.ts';
import { filterWallpapers } from '../src/lib/library-filter.ts';

test('size sorting keeps unknown sizes last in both directions and orders ties naturally', () => {
  const items = [
    { key: 'a', id: '1', name: 'Large', pkgSize: 100 },
    { key: 'b', id: '2', name: 'Unknown', pkgSize: null },
    { key: 'c', id: '3', name: 'Small 10', pkgSize: 5 },
    { key: 'd', id: '4', name: 'Small 2', pkgSize: 5 },
    { key: 'e', id: '5', name: 'Empty', pkgSize: 0 },
  ];
  const sort = order => sortWallpapers(items, 'size', order, 'en-US').map(item => item.key);
  assert.deepEqual(sort('asc'), ['e', 'd', 'c', 'a', 'b']);
  assert.deepEqual(sort('desc'), ['a', 'd', 'c', 'e', 'b']);
  assert.deepEqual(nextSortState('name', 'asc', 'size'), { key: 'size', order: 'desc' });
});

test('wallpaper type and tag search compose with content rating and missing metadata', () => {
  const items = [
    { key: 'a', id: '1', name: 'Forest', type: 'scene', tags: ['Nature'], contentRating: 'Everyone' },
    { key: 'b', id: '2', name: 'Rain', type: 'video', tags: ['NATURE'] },
    { key: 'c', id: '3', name: 'Web page', type: 'web' },
    { key: 'd', id: '4', name: 'Unknown' },
  ];
  const filter = (search, type, ratings = []) => filterWallpapers(items, search, type, ratings).map(item => item.key);
  assert.deepEqual(filter(' nature ', 'all'), ['a', 'b']);
  assert.deepEqual(filter('nature', 'video'), ['b']);
  assert.deepEqual(filter('nature', 'all', ['everyone']), ['a']);
  assert.deepEqual(filter('', 'web'), ['c']);
  assert.deepEqual(filter('unknown', 'all'), ['d']);
  assert.deepEqual(filter('', 'all'), ['a', 'b', 'c', 'd']);
});

test('wallpaper batch skips missing packages, reports progress, rejects duplicate start, cancels and indexes completed packages', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const requests = [];
  const records = {};
  const taskbar = [];
  let progressHandler;
  let rejectSecond;
  let secondStarted;
  const ready = new Promise(resolve => { secondStarted = resolve; });
  const output = 'C:\\extracted';
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = {
    __TAURI_EVENT_PLUGIN_INTERNALS__: { unregisterListener() {} },
    __TAURI_INTERNALS__: {
      transformCallback(handler) { progressHandler = handler; return 1; },
      async invoke(command, args) {
        if (command.startsWith('plugin:event|')) return 1;
        if (command === 'set_extraction_taskbar_progress') { taskbar.push(args); return; }
        if (command === 'record_extracted_wallpaper') {
          records[args.key] = { outputPath: args.outputPath, name: args.name, pkgSize: args.pkgSize };
          return { ...records };
        }
        if (command === 'read_extracted_index') return { ...records };
        if (command === 'cancel_extraction') {
          assert.equal(args.jobId, requests[1].jobId);
          rejectSecond(new Error('extract_cancelled'));
          return;
        }
        assert.equal(command, 'extract_pkg');
        requests.push(args);
        progressHandler({ payload: { jobId: args.jobId, current: 1, total: 2, entryPath: 'asset', stage: 'extracting' } });
        if (requests.length === 2) {
          return new Promise((_, reject) => { rejectSecond = reject; secondStarted(); });
        }
        return { output: output + '\\one', publishedFiles: 1, skippedPaths: [], cleanupWarnings: [], recoveryConflicts: [], unreadableLogs: [] };
      },
    },
  };
  try {
    const { settings } = await server.ssrLoadModule('/lib/settings.ts');
    const { setLanguage } = await server.ssrLoadModule('/i18n/index.ts');
    const mod = await server.ssrLoadModule('/lib/extraction.ts');
    const { extractedPath } = await server.ssrLoadModule('/lib/extracted-index.ts');
    const { notification } = await server.ssrLoadModule('/lib/notifications.ts');
    setLanguage('en-US');
    settings['extract-path'] = output;
    settings['create-folder-per-wallpaper'] = true;
    const items = ['one', 'two', 'three'].map(id => ({ key: id, id, name: 'Wallpaper ' + id, path: 'D:\\workshop\\' + id, pkgSize: 8 }));
    const missing = ['video', 'web'].map(id => ({ key: id, id, name: id, path: 'D:\\workshop\\' + id, pkgSize: null }));
    const unavailable = mod.extractWallpapers(missing);
    await new Promise(setImmediate);
    assert.equal(notification.value.message, 'This wallpaper has no scene.pkg to extract.');
    assert.equal(requests.length, 0);
    assert.equal(mod.extractionBusy.value, false);
    notification.value.finish();
    await unavailable;
    const batch = mod.extractWallpapers([missing[0], items[0], missing[1], ...items.slice(1)]);
    await ready;
    assert.equal(mod.extractionBusy.value, true);
    assert.equal(mod.extractionCard.value.percent, 50);
    assert.equal(mod.extractionCard.value.fileIndex, 2);
    assert.equal(mod.extractionCard.value.totalFiles, 3);
    assert.equal(requests[0].options.folder_name, 'one');
    assert.equal(requests[1].options.folder_name, 'two');
    assert.equal(requests[0].input, items[0].path + '\\scene.pkg');
    assert.equal(requests[1].input, items[1].path + '\\scene.pkg');
    assert.equal(requests[0].options.output, output);
    await mod.extractWallpapers(items);
    assert.equal(requests.length, 2);
    mod.cancelExtraction();
    await batch;
    assert.equal(mod.extractionCard.value.tone, 'cancelled');
    assert.match(mod.extractionCard.value.summary, /1 completed/);
    assert.equal(mod.extractionBusy.value, false);
    assert.equal(requests.length, 2);
    assert.deepEqual(Object.keys(records), ['one']);
    assert.equal(extractedPath(items[0]), output + '\\one');
    assert.equal(extractedPath(items[1]), undefined);
    assert.ok(taskbar.some(item => item.status === 'normal' && item.progress === 50));
    assert.equal(taskbar.at(-1).status, 'none');
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

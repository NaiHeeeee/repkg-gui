import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';

test('sortWallpapers applies natural numeric, locale collation, stable tie-breakers, and sinks invalid dates', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  try {
    const sortMod = await server.ssrLoadModule('/lib/library-sort.ts');

    // Smart default direction & toggle on repeat click
    assert.deepEqual(sortMod.nextSortState('date', 'desc', 'name'), { key: 'name', order: 'asc' });
    assert.deepEqual(sortMod.nextSortState('name', 'asc', 'name'), { key: 'name', order: 'desc' });
    assert.deepEqual(sortMod.nextSortState('name', 'asc', 'date'), { key: 'date', order: 'desc' });
    assert.deepEqual(sortMod.nextSortState('date', 'desc', 'date'), { key: 'date', order: 'asc' });

    const items = [
      { key: 'k-10', id: '10', name: 'Wallpaper 10', modifiedDate: '2026-05-01T00:00:00Z' },
      { key: 'k-2', id: '2', name: 'Wallpaper 2', modifiedDate: '2026-05-01T00:00:00Z' },
      { key: 'k-1', id: '1', name: 'Wallpaper 1', modifiedDate: null },
      { key: 'k-2b', id: '20', name: 'Wallpaper 2', modifiedDate: '2026-05-01T00:00:00Z' },
      { key: 'k-old', id: '3', name: 'Alpha', modifiedDate: '2025-01-01T00:00:00Z' },
    ];

    // Natural numeric order by name + stable id tie-breaker
    const byNameAsc = sortMod.sortWallpapers(items, 'name', 'asc', 'en-US');
    assert.deepEqual(
      byNameAsc.map(x => x.key),
      ['k-old', 'k-1', 'k-2', 'k-2b', 'k-10'],
    );

    // Date desc: newest first, equal dates tie-break by natural name asc -> id asc, invalid date sinks to bottom
    const byDateDesc = sortMod.sortWallpapers(items, 'date', 'desc', 'en-US');
    assert.deepEqual(
      byDateDesc.map(x => x.key),
      ['k-2', 'k-2b', 'k-10', 'k-old', 'k-1'],
    );

    // Date asc: oldest valid first, invalid date still sinks to bottom
    const byDateAsc = sortMod.sortWallpapers(items, 'date', 'asc', 'en-US');
    assert.deepEqual(
      byDateAsc.map(x => x.key),
      ['k-old', 'k-2', 'k-2b', 'k-10', 'k-1'],
    );

    // Chinese Pinyin collation
    const zhItems = [
      { key: 'z', id: '1', name: '张灯结彩', modifiedDate: null },
      { key: 'a', id: '2', name: '阿狸', modifiedDate: null },
      { key: 'b', id: '3', name: '白昼', modifiedDate: null },
      { key: 'c', id: '4', name: '晨曦', modifiedDate: null },
    ];
    const byZhName = sortMod.sortWallpapers(zhItems, 'name', 'asc', 'zh-CN');
    assert.deepEqual(
      byZhName.map(x => x.key),
      ['a', 'b', 'c', 'z'],
    );
  } finally {
    await server.close();
  }
});

test('library sort preferences persist via settings and reject invalid imported values', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const disk = { 'library-sort-by': 'name', 'library-sort-order': 'asc' };
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = {
    __TAURI_INTERNALS__: {
      invoke(command, args) {
        if (command === 'read_settings_file') return { status: 'ready', value: { ...disk } };
        if (command === 'write_settings_file') {
          writes.push(args.changes);
          Object.assign(disk, args.changes);
          return;
        }
        throw new Error('Unexpected command ' + command);
      },
    },
  };
  try {
    const { initializeSettings, importLegacySettings, saveSetting, settings } = await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await initializeSettings(), true);
    assert.equal(settings['library-sort-by'], 'name');
    assert.equal(settings['library-sort-order'], 'asc');

    assert.equal(await saveSetting('library-sort-by', 'date'), true);
    assert.equal(await saveSetting('library-sort-order', 'desc'), true);
    assert.equal(disk['library-sort-by'], 'date');
    assert.equal(disk['library-sort-order'], 'desc');

    const bad = new File(['{"library-sort-by":"invalid"}'], 'settings.json');
    await assert.rejects(importLegacySettings(bad), /Invalid setting: library-sort-by/);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

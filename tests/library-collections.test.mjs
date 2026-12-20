import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';

test('collections retain favorites, group membership and recently viewed wallpapers', async t => {
  const storage = new Map();
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    getItem: key => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value),
  } });
  t.after(() => delete globalThis.localStorage);
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false }, optimizeDeps: { noDiscovery: true } });
  t.after(() => server.close());
  const library = await server.ssrLoadModule('/lib/library-collections.ts');
  library.toggleFavorite('workshop:1');
  library.setCollectionGroup('workshop:1', '  Blue Archive  ');
  library.recordRecent('workshop:1');
  assert.equal(library.matchesCollection('workshop:1', 'favorite'), true);
  assert.equal(library.matchesCollection('workshop:1', 'group:Blue Archive'), true);
  assert.equal(library.matchesCollection('workshop:1', 'recent'), true);
  assert.equal(library.matchesCollection('workshop:2', 'favorite'), false);
  assert.equal(JSON.parse(storage.get('repkg-library-collections-v1'))['workshop:1'].group, 'Blue Archive');
  library.toggleFavorite('workshop:1');
  library.setCollectionGroup('workshop:1', '');
  assert.equal(library.matchesCollection('workshop:1', 'favorite'), false);
  assert.equal(library.matchesCollection('workshop:1', 'group:Blue Archive'), false);
});

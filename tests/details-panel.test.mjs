import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';

test('detail panel height is limited by the viewport even if only one card is visible', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const { fitDetailsPanel } = await server.ssrLoadModule('/lib/details.ts');
  assert.deepEqual(fitDetailsPanel(108, 940, 48, 784), { top: 48, height: 736 });
  assert.deepEqual(fitDetailsPanel(500, 300, 48, 784), { top: 484, height: 300 });
  assert.deepEqual(fitDetailsPanel(108, 280, 48, 784), { top: 108, height: 280 });
});

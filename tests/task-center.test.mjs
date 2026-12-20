import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';

test('tasks persist results, support retry and cancellation, and mark interrupted work on startup', async t => {
  const saved = new Map();
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    getItem: key => saved.get(key) ?? null,
    setItem: (key, value) => saved.set(key, value),
  } });
  t.after(() => delete globalThis.localStorage);
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const tasks = await server.ssrLoadModule('/lib/tasks.ts');
  let retries = 0, cancelled = 0;
  const id = tasks.beginTask('pack', 'fixture', async () => { retries++; }, () => { cancelled++; });
  tasks.updateTask(id, { progress: 45 });
  assert.equal(tasks.taskRecords.value[0].progress, 45);
  tasks.cancelTask(id);
  assert.equal(cancelled, 1);
  tasks.finishTask(id, 'error', 'invalid file');
  await tasks.retryTask(id);
  assert.equal(retries, 1);
  tasks.beginTask('extract', 'crash');
  const fresh = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => fresh.close());
  const restored = await fresh.ssrLoadModule('/lib/tasks.ts');
  assert.equal(restored.taskRecords.value[0].status, 'interrupted');
  assert.equal(restored.taskRecords.value[1].details, 'invalid file');
});

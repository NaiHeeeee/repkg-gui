import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { createServer } from 'vite';

test('fitDropdownMenu anchors below when room exists, flips above near bottom, and compensates for containing-block origin', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const { fitDropdownMenu, intersectBounds } = await server.ssrLoadModule('/lib/dropdown-position.ts');

  const viewport = { left: 8, top: 36, right: 1192, bottom: 792 };
  const below = fitDropdownMenu(
    { left: 700, top: 380, right: 860, bottom: 416, width: 160 },
    { width: 160, height: 140 },
    viewport,
  );
  assert.deepEqual(below, { left: 700, top: 420, minWidth: 160, maxHeight: 360, placement: 'bottom' });

  const flipped = fitDropdownMenu(
    { left: 700, top: 700, right: 860, bottom: 736, width: 160 },
    { width: 180, height: 140 },
    viewport,
  );
  assert.deepEqual(flipped, { left: 680, top: 556, minWidth: 160, maxHeight: 360, placement: 'top' });

  const dialogBounds = intersectBounds(viewport, { left: 48, top: 56, right: 1152, bottom: 744 });
  const inGlassDialog = fitDropdownMenu(
    { left: 820, top: 660, right: 960, bottom: 696, width: 140 },
    { width: 160, height: 160 },
    dialogBounds,
    { left: 40, top: 48 },
  );
  assert.deepEqual(inGlassDialog, { left: 760, top: 448, minWidth: 140, maxHeight: 360, placement: 'top' });
});

test('formatPackBatchResult omits zero-byte size report when nothing completed and keeps ratio when files succeed', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const { formatPackBatchResult } = await server.ssrLoadModule('/lib/packing.ts');

  assert.equal(
    formatPackBatchResult(
      '成功 0 · 跳过 1 · 失败 0',
      { completed: 0, skipped: 1, errors: [], cancelled: false, inputBytes: 0, outputBytes: 0 },
      '取消',
    ),
    '成功 0 · 跳过 1 · 失败 0',
  );

  assert.equal(
    formatPackBatchResult(
      '成功 0 · 跳过 0 · 失败 1',
      { completed: 0, skipped: 0, errors: ['bad.png: invalid'], cancelled: false, inputBytes: 0, outputBytes: 0 },
      '取消',
    ),
    '成功 0 · 跳过 0 · 失败 1\nbad.png: invalid',
  );

  assert.equal(
    formatPackBatchResult(
      '成功 1 · 跳过 1 · 失败 0',
      { completed: 1, skipped: 1, errors: [], cancelled: false, inputBytes: 1024, outputBytes: 512 },
      '取消',
    ),
    '成功 1 · 跳过 1 · 失败 0\n1.0 KiB → 512 B (50.0%)',
  );

  assert.equal(
    formatPackBatchResult(
      '成功 1 · 跳过 0 · 失败 1',
      { completed: 1, skipped: 0, errors: ['corrupt.png: fail'], cancelled: true, inputBytes: 2048, outputBytes: 1024 },
      '取消',
    ),
    '成功 1 · 跳过 0 · 失败 1 · 取消\n2.0 KiB → 1.0 KiB (50.0%)\ncorrupt.png: fail',
  );
});

test('all four desktop locales define matching pack workbench keys', () => {
  const keys = [
    'add_files',
    'add_folder',
    'queue_summary',
    'drop_more_hint',
    'detected',
    'not_found',
    'packing_progress',
    'preparing',
  ];
  for (const locale of ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']) {
    const json = JSON.parse(readFileSync(`src/i18n/locales/${locale}.json`, 'utf8'));
    for (const key of keys) {
      assert.equal(typeof json.pack?.[key], 'string', `${locale} missing pack.${key}`);
      assert.ok(json.pack[key].trim().length > 0, `${locale} empty pack.${key}`);
    }
  }
});

test('PackWorkbench uses two-column workbench, custom progress bar, inspection tiles, and default output prefill', () => {
  const source = readFileSync('src/components/PackWorkbench.vue', 'utf8');
  assert.match(source, /pack-workbench-grid/);
  assert.match(source, /pack-workbench-grid workbench-surface settings-glass/);
  assert.match(source, /pack-control-panel workbench-controls/);
  assert.match(source, /pack-verify-banner/);
  assert.match(source, /extract-progress-track/);
  assert.equal(/<progress\b/.test(source), false, 'native <progress> should be replaced by custom track');
  assert.match(source, /pack-stat-tile/);
  assert.match(source, /extract-path-manual/);
  assert.match(source, /class="workspace-shell pack-shell/);
  assert.match(source, /@container \(min-width: 48rem\)/);
  assert.equal(/clipboard\.writeText/.test(source), false, 'unrequested copy SHA-256 button should be omitted');
});

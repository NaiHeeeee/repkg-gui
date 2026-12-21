import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createServer } from 'vite';
import viteConfig from '../vite.config.ts';

async function loadSceneSource(t) {
  const server = await createServer({
    configFile: false,
    root: 'src',
    optimizeDeps: { noDiscovery: true },
    server: { middlewareMode: true, hmr: false }
  });
  t.after(() => server.close());
  return (await server.ssrLoadModule('/lib/scene-source.ts')).sceneSource;
}

test('WebWallGL reads only through the scene session, preserving names and cancellation', async t => {
  const sceneSource = await loadSceneSource(t);
  const endpoint = 'http://workshop-preview.localhost/scene-123';
  const properties = { display: { type: 'combo', value: '2' } };
  const source = sceneSource(endpoint, properties);
  const dir = await source.sceneDir();
  assert.equal(dir.entry, 'scene.json');
  assert.equal((await source.project()).type, 'scene');
  assert.deepEqual((await source.project()).general.properties, properties);
  const controller = new AbortController();
  const name = 'materials/花 &+?#.tex';
  const fetch = t.mock.method(globalThis, 'fetch', async (input, { signal }) => {
    const url = new URL(input);
    assert.equal(url.origin + url.pathname, endpoint);
    assert.deepEqual([...url.searchParams.keys()], ['name']);
    assert.equal(signal, controller.signal);
    signal.throwIfAborted();
    return url.searchParams.get('name') === name
      ? new Response(new Uint8Array([0, 255]))
      : new Response(null, { status: 404 });
  });
  const concurrent = await Promise.all([dir.read(name, controller.signal), dir.read(name, controller.signal)]);
  assert.deepEqual(concurrent, [new Uint8Array([0, 255]), new Uint8Array([0, 255])]);
  assert.deepEqual(await dir.read(name, controller.signal), new Uint8Array([0, 255]));
  assert.equal(fetch.mock.callCount(), 1);
  assert.equal(await dir.read('https://example.invalid', controller.signal), null);
  assert.equal(await dir.read('https://example.invalid', controller.signal), null);
  assert.equal(fetch.mock.callCount(), 2);
  source.clearCache();
  await dir.read(name, controller.signal);
  assert.equal(fetch.mock.callCount(), 3);
  const second = new AbortController();
  fetch.mock.mockImplementation(async () => new Response(new Uint8Array([1])));
  const firstRead = dir.read(name, controller.signal);
  const secondRead = dir.read(name, second.signal);
  controller.abort();
  await assert.rejects(firstRead, { name: 'AbortError' });
  assert.deepEqual(await secondRead, new Uint8Array([1]));
  assert.equal(fetch.mock.callCount(), 5);
  await assert.rejects(dir.read(name, controller.signal), { name: 'AbortError' });
});

test('scene preflight shares the document and binds streams only to trusted session responses', async t => {
  const sceneSource = await loadSceneSource(t);
  const endpoint = 'http://workshop-preview.localhost/scene-123';
  const signal = new AbortController().signal;
  const name = 'materials/图 &+?#.tex';
  const doc = { general: { orthogonalprojection: { width: 3840, height: 2160 } }, objects: [{}] };
  const fetch = t.mock.method(globalThis, 'fetch', async input => {
    if (new URL(input).searchParams.get('name') === 'scene.json') return Response.json(doc);
    return new Response(new Uint32Array([3840, 2160]), {
      headers: { 'Content-Type': 'application/x-repkg-video' }
    });
  });
  const source = sceneSource(endpoint, null);
  assert.equal(await source.needsDepth(signal), false);
  const dir = await source.sceneDir();
  assert.deepEqual(JSON.parse(new TextDecoder().decode(await dir.read('scene.json', signal))), doc);
  assert.equal(fetch.mock.callCount(), 1);
  const bytes = await dir.read(name, signal);
  const stream = dir.videoTexture(bytes);
  assert.equal(stream.width, 3840);
  assert.equal(stream.height, 2160);
  assert.equal(new URL(stream.url).searchParams.get('video'), name);
  assert.equal(stream.url.split('?')[0], endpoint);
  assert.equal(dir.videoTexture(bytes.slice()), undefined);
  doc.objects.push({ model: 'hidden.mdl', visible: false });
  assert.equal(await sceneSource(endpoint, null).needsDepth(signal), false);
  doc.objects.push({ model: 'model.mdl' });
  assert.equal(await sceneSource(endpoint, null).needsDepth(signal), true);
  fetch.mock.mockImplementation(async () => new Response(new Uint8Array([1, 2, 3]), {
    headers: { 'Content-Type': 'application/x-repkg-video' }
  }));
  const truncated = await sceneSource(endpoint, null).sceneDir().then(d => d.read('short.tex', signal));
  assert.equal(truncated.byteLength, 3);
});

test('scene metadata prefetch is bounded, shares ongoing reads and retries errors', async t => {
  const sceneSource = await loadSceneSource(t);
  const source = sceneSource('http://workshop-preview.localhost/scene-123', null);
  const dir = await source.sceneDir();
  const signal = new AbortController().signal;
  const fetch = t.mock.method(globalThis, 'fetch', async input => {
    const name = new URL(input).searchParams.get('name');
    if (name === 'missing.json') throw new Error('offline');
    return new Response(name);
  });
  dir.prefetch(new Set(['model.json', 'large.tex', 'missing.json']), signal);
  const model = dir.read('model.json', signal);
  await assert.rejects(dir.read('missing.json', signal), /offline/);
  assert.equal(new TextDecoder().decode(await model), 'model.json');
  assert.equal(fetch.mock.callCount(), 2);
  await assert.rejects(dir.read('missing.json', signal), /offline/);
  dir.prefetch(new Set(Array.from({ length: 30 }, (_, i) => i + '.json')), signal);
  assert.equal(fetch.mock.callCount(), 3 + 24);
  await dir.read('23.json', signal);
  source.clearCache();
});

test('WebWallGL patch applies cleanly across Windows and Vite dev query paths', async () => {
  const plugin = viteConfig.plugins.find(p => p && p.name === 'scene-webwallgl');
  assert.ok(plugin && typeof plugin.transform === 'function');
  const source = readFileSync(new URL('../node_modules/webwallgl/webwallgl.mjs', import.meta.url), 'utf8');
  assert.equal(plugin.transform(source, '/some/other/file.mjs'), undefined);
  for (const id of [
    '/app/node_modules/webwallgl/webwallgl.mjs',
    'E:\\repo\\node_modules\\webwallgl\\webwallgl.mjs',
    '/app/node_modules/webwallgl/webwallgl.mjs?v=deadbeef'
  ]) {
    const patched = plugin.transform(source, id);
    assert.equal(typeof patched, 'string', `expected patch for ${id}`);
    assert.ok(patched.includes('getCachedEffectProgram'));
    assert.ok(patched.includes('getSysUniforms'));
    assert.ok(patched.includes('texSubImage2D'));
    assert.ok(patched.includes('lazySystemUtil'));
    assert.match(patched, /const prev = renderer\.gl\.getParameter\(renderer\.gl\.TEXTURE_BINDING_2D\);[\s\S]*?finally \{\s*renderer\.gl\.bindTexture\(renderer\.gl\.TEXTURE_2D, prev\);/);
    assert.ok(patched.includes('pointerDisabled'));
    assert.ok(patched.includes('ResizeObserver'));
    assert.ok(patched.includes('applyAniso'));
    assert.ok(patched.includes('sampleCopyTex'));
    assert.ok(patched.includes('u_MinFilter'));
    assert.ok(patched.includes('fboStamp - entry.stamp < 30'));
    assert.ok(patched.includes('rt.softwareRenderer === true ? 0.6 : 1'));
  }
});

test('classifySceneError maps common scene failures and all locales define scene keys', async t => {
  const server = await createServer({
    configFile: false,
    root: 'src',
    optimizeDeps: { noDiscovery: true },
    server: { middlewareMode: true, hmr: false }
  });
  t.after(() => server.close());
  const { classifySceneError } = await server.ssrLoadModule('/lib/scene-source.ts');
  assert.equal(classifySceneError('Source changed'), 'background.scene_reason_missing');
  assert.equal(classifySceneError('The system cannot find the file specified. (os error 2)'), 'background.scene_reason_missing');
  assert.equal(classifySceneError(new Error('WebGL2 context lost')), 'background.scene_reason_webgl');
  assert.equal(classifySceneError(new Error('Fragment shader compile error')), 'background.scene_reason_webgl');
  assert.equal(classifySceneError(new Error('Missing scene.json')), 'background.scene_reason_unsupported');
  assert.equal(classifySceneError(new Error('Scene asset 500')), 'background.scene_reason_unsupported');
  assert.equal(classifySceneError(new Error('boom')), 'background.scene_reason_unknown');

  for (const locale of ['zh-CN', 'zh-TW', 'en-US', 'ja-JP']) {
    const data = JSON.parse(readFileSync(new URL(`../src/i18n/locales/${locale}.json`, import.meta.url), 'utf8'));
    for (const key of [
      'scene_pause_on_blur',
      'scene_quality',
      'scene_quality_eco',
      'scene_quality_balanced',
      'scene_quality_high',
      'scene_monitor',
      'scene_paused',
      'scene_layers',
      'scene_memory',
      'scene_degraded',
      'scene_warnings',
      'scene_reason_missing',
      'scene_reason_webgl',
      'scene_reason_unsupported',
      'scene_reason_unknown'
    ]) {
      assert.equal(typeof data.background[key], 'string', `missing background.${key} in ${locale}`);
      assert.ok(data.background[key].length > 0, `empty background.${key} in ${locale}`);
    }
  }
});

test('sceneRenderConfig preserves native clarity across all tiers and classifies recoverable GPU failures', async t => {
  const server = await createServer({
    configFile: false,
    root: 'src',
    optimizeDeps: { noDiscovery: true },
    server: { middlewareMode: true, hmr: false }
  });
  t.after(() => server.close());
  const perf = await server.ssrLoadModule('/lib/scene-performance.ts');

  const eco = perf.sceneRenderConfig('eco');
  assert.equal(eco.renderDpr, 0);
  assert.deepEqual(eco.quality, { antiAliasing: 'off', particles: 'low', postProcessing: 'medium' });
  assert.equal(eco.videoTexScale, 1);
  assert.equal(eco.autoQuality, false);
  assert.equal(eco.powerPreference, 'low-power');

  const balanced = perf.sceneRenderConfig('balanced');
  assert.equal(balanced.renderDpr, 0);
  assert.deepEqual(balanced.quality, { antiAliasing: 'off', particles: 'medium', postProcessing: 'medium' });
  assert.equal(balanced.videoTexScale, 1);
  assert.equal(balanced.autoQuality, false);
  assert.equal(balanced.powerPreference, 'default');

  const high = perf.sceneRenderConfig('high');
  assert.equal(high.renderDpr, 0);
  assert.deepEqual(high.quality, { antiAliasing: 'off', particles: 'high', postProcessing: 'high' });
  assert.equal(high.videoTexScale, 1);
  assert.equal(high.autoQuality, false);
  assert.equal(high.powerPreference, 'default');

  assert.equal(perf.isRecoverableSceneFailure(new Error('WebGL2 context lost')), true);
  assert.equal(perf.isRecoverableSceneFailure(new Error('Fragment shader compile failed')), true);
  assert.equal(perf.isRecoverableSceneFailure(new Error('Missing scene.json')), false);
  assert.equal(perf.isRecoverableSceneFailure(new Error('WebGL2 context unavailable')), false);
});

import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';

async function withPreview(invoke, run) {
  const originalWindow = globalThis.window;
  globalThis.window = { __TAURI_INTERNALS__: { invoke } };
  const server = await createServer({
    configFile: false,
    root: 'src',
    optimizeDeps: { noDiscovery: true },
    server: { middlewareMode: true, hmr: false },
  });
  try {
    const { loadExtractPreview } = await server.ssrLoadModule('/lib/extract-preview.ts');
    await run(loadExtractPreview);
  } finally {
    await server.close();
    if (originalWindow === undefined) delete globalThis.window;
    else globalThis.window = originalWindow;
  }
}

test('single-file previews decode raw IPC image formats and leave invalid input empty', async () => {
  const entries = {
    'scene.pkg': [[255, 216, 255], 'image/jpeg'],
    'cover.mpkg': [[...Buffer.from('RIFF'), 0xc2, 0x81, 0, 0, ...Buffer.from('WEBP')], 'image/webp'],
    'scene.tex': [[137, 80, 78, 71], 'image/png'],
    'animated.tex': [[...Buffer.from('GIF89a')], 'image/gif'],
    'broken.tex': [[], null],
  };
  await withPreview(async (command, { path }) => {
    if (command === 'open_tex_preview') return false;
    assert.equal(command, 'render_extract_preview');
    return Uint8Array.from(entries[path][0]).buffer;
  }, async load => {
    for (const [path, [bytes, mime]] of Object.entries(entries)) {
      const result = await load(path, new AbortController().signal);
      assert.equal(result?.type ?? null, mime);
      if (mime) assert.deepEqual([...new Uint8Array(await result.arrayBuffer())], bytes);
    }
  });
});

test('cancelled queued files are never sent to the desktop renderer', async () => {
  const rendered = [];
  await withPreview(async (command, { path }) => {
    if (command === 'open_tex_preview') return false;
    rendered.push(path);
    return [];
  }, async load => {
    const removed = new AbortController();
    const first = load('first.tex', new AbortController().signal);
    const second = load('removed.tex', removed.signal);
    removed.abort();
    assert.deepEqual(await Promise.all([first, second]), [null, null]);
    assert.deepEqual(rendered, ['first.tex']);
  });
});

test('video texture draws a bounded first frame and releases the original video URL', async () => {
  const originalDocument = globalThis.document;
  const drawn = [];
  let videoUrl;
  let didReleaseVideo = false;
  const video = {
    videoWidth: 1920,
    videoHeight: 1080,
    set src(url) {
      videoUrl = url;
      queueMicrotask(() => this.onloadeddata());
    },
    removeAttribute(name) { assert.equal(name, 'src'); },
    load() { didReleaseVideo = true; },
  };
  const canvas = {
    getContext: () => ({ drawImage: (...args) => drawn.push(args) }),
    toBlob: (callback, type) => callback(new Blob(['frame'], { type })),
  };
  globalThis.document = { createElement: tag => tag === 'video' ? video : canvas };
  try {
    await withPreview(async command => command === 'open_tex_preview' ? false : [0, 0, 0, 24, ...Buffer.from('ftypisom')], async load => {
      const result = await load('video.tex', new AbortController().signal);
      assert.equal(result.type, 'image/jpeg');
      assert.equal(await result.text(), 'frame');
      assert.deepEqual(drawn, [[video, 0, 0, 720, 405]]);
      assert.equal(didReleaseVideo, true);
      await assert.rejects(fetch(videoUrl));
    });
  } finally {
    if (originalDocument === undefined) delete globalThis.document;
    else globalThis.document = originalDocument;
  }
});

test('static video posters release the decoder on cancellation and skip queued stale previews', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const { drawVideoFrame } = await server.ssrLoadModule('/lib/extract-preview.ts');
  const original = globalThis.document;
  t.after(() => { if (original) globalThis.document = original; else delete globalThis.document; });
  const requests = [];
  let releases = 0;
  globalThis.document = {
    createElement: () => ({
      videoWidth: 1920, videoHeight: 1080,
      set src(url) {
        requests.push(url);
        if (url === 'visible') queueMicrotask(() => this.onloadeddata());
      },
      removeAttribute() {},
      load() { releases++; }
    })
  };
  const canvas = { getContext: () => ({ drawImage() {} }) };
  const active = new AbortController(), stale = new AbortController();
  const first = drawVideoFrame('removed', canvas, active.signal);
  const second = drawVideoFrame('stale', canvas, stale.signal);
  const third = drawVideoFrame('visible', canvas, new AbortController().signal, 384);
  await Promise.resolve();
  active.abort();
  stale.abort();
  assert.deepEqual(await Promise.all([first, second, third]), [false, false, true]);
  assert.deepEqual(requests, ['removed', 'visible']);
  assert.equal(releases, 2);
  assert.deepEqual([canvas.width, canvas.height], [384, 216]);
});

test('an applied 4K video can paint a bounded preview using its existing decoder', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const { paintVideoFrame } = await server.ssrLoadModule('/lib/extract-preview.ts');
  const video = { videoWidth: 3840, videoHeight: 2160 };
  const frames = [];
  const canvas = { width: 16, height: 9, getContext: () => ({ drawImage: (...args) => frames.push(args) }) };
  assert.equal(paintVideoFrame(video, canvas, 720), true);
  assert.deepEqual([canvas.width, canvas.height], [720, 405]);
  assert.deepEqual(frames, [[video, 0, 0, 720, 405]]);
  assert.equal(paintVideoFrame({ videoWidth: 0, videoHeight: 0 }, canvas), false);
  assert.equal(frames.length, 1);
});

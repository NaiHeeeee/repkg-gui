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
  await withPreview(async (_command, { path }) => {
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
    await withPreview(async () => [0, 0, 0, 24, ...Buffer.from('ftypisom')], async load => {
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

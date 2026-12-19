import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';
import { effectScope, nextTick } from 'vue';

test('wallpaper picker routes zero, one and multiple assets and ignores stale replies', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  const writes = [];
  const chosen = [];
  const file = { fileName: 'sky.mp4', fileSize: 32, filePath: 'cache/sky.mp4' };
  let response = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') return { status: 'missing' };
    if (command === 'inspect_background') return response;
    if (command === 'cache_wallpaper_background') {
      chosen.push(args.index);
      return file;
    }
    if (command === 'write_settings_file') return void writes.push(args.changes);
    throw new Error(command);
  } } };
  const bg = await server.ssrLoadModule('/lib/wallpaper-background.ts');
  const settings = await server.ssrLoadModule('/lib/settings.ts');
  await settings.initializeSettings();
  const old = { enabled: false, opacity: 0, isLocalFile: true, type: 'image', fileName: 'old.jpg', filePath: 'cache/old.jpg' };
  const legacy = data => settings.importLegacySettings(new File([JSON.stringify({ 'custom-background': data })], 'settings.json'));
  assert.equal(await legacy(old), true);
  const previous = settings.settings['custom-background'];
  assert.equal(previous.fileName, 'old.jpg');
  assert.equal(previous.wallpaperName, undefined);
  const item = { name: 'Sunset', previewKey: '1-0' };
  const glass = settings.settings['glass-effect'];
  await bg.openPicker();
  await bg.inspect(item);
  assert.ok(bg.problem.value);
  assert.equal(bg.pickerOpen.value, true);
  assert.equal(settings.settings['custom-background'], previous);
  let resolve;
  response = new Promise(done => { resolve = done; });
  const stale = bg.inspect(item);
  response = [{ name: 'a' }, { name: 'b' }];
  await bg.inspect(item);
  resolve([{}]);
  await stale;
  assert.deepEqual(chosen, []);
  assert.deepEqual(bg.candidates.value, response);
  await bg.applyCandidate(1);
  assert.deepEqual(chosen, [1]);
  assert.equal(bg.pickerOpen.value, false);
  assert.equal(bg.success.value, true);
  assert.deepEqual(writes.at(-1)['custom-background'], {
    ...file, url: null, type: 'video', fileType: 'video/mp4', enabled: true, opacity: 0.3,
    isLocalFile: true, wallpaperName: 'Sunset'
  });
  assert.equal(settings.settings['glass-effect'], glass);
  await legacy({ ...old, opacity: 0.67, wallpaperName: 'Imported' });
  assert.equal(settings.settings['custom-background'].wallpaperName, 'Imported');
  await assert.rejects(legacy({ ...old, wallpaperName: 2 }), /custom-background/);
  response = [{}];
  await bg.openPicker(item);
  assert.deepEqual(chosen, [1, 0]);
  assert.equal(settings.settings['custom-background'].opacity, 0.67);
  assert.equal(settings.settings['custom-background'].wallpaperName, 'Sunset');
  assert.equal(bg.busy.value, false);
  response = [];
  await bg.openPicker(item);
  assert.ok(bg.problem.value);
  assert.equal(bg.fromSettings.value, false);
  response = Promise.reject('LZ4 video exceeds 64 MiB');
  await bg.openPicker(item);
  assert.match(bg.problem.value, /64 MiB/);
  assert.equal(settings.settings['custom-background'].wallpaperName, 'Sunset');
  assert.deepEqual(chosen, [1, 0]);
  const source = {fileName:'scene.pkg',filePath:'D:/demo/scene.pkg',fileSize:42};
  response = [{kind:'scene',source,thumbnail:[],version:'v2'}];
  await bg.openPackage(source.filePath,source.fileName);
  const scene = settings.settings['custom-background'];
  assert.equal(scene.type,'scene');
  assert.ok(!('sceneMode' in scene));
  assert.equal(scene.sceneFps,30);
  assert.equal(scene.sceneVersion,'v2');
  assert.deepEqual(chosen,[1,0]);
  assert.equal(await legacy({...scene,sceneMode:'full',sceneFps:60}),true);
  assert.ok(!('sceneMode' in settings.settings['custom-background']));
  assert.equal(settings.settings['custom-background'].sceneFps,60);
});

test('large thumbnail URLs are revoked on replacement and picker unmount', async t => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  t.after(() => server.close());
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  const bg = await server.ssrLoadModule('/lib/wallpaper-background.ts');
  const scope = effectScope();
  const previews = scope.run(() => bg.useCandidatePreviews());
  const thumbnail = Array(256 * 1024).fill(123);
  bg.candidates.value = [{ name: 'scene.png', thumbnail }, { kind: 'scene', thumbnail: [] }];
  await nextTick();
  const first = previews.value[0];
  assert.equal(previews.value[1], first);
  const blob = await (await fetch(first)).blob();
  assert.equal(blob.size, thumbnail.length);
  assert.equal(blob.type, 'image/jpeg');
  bg.candidates.value = [{ thumbnail: [1, 2, 3] }];
  await nextTick();
  const second = previews.value[0];
  await assert.rejects(fetch(first));
  assert.deepEqual([...new Uint8Array(await (await fetch(second)).arrayBuffer())], [1, 2, 3]);
  // Without scene.png, a scene candidate falls back to the first available image thumbnail.
  bg.candidates.value = [{ name: 'bg.png', thumbnail: [4, 5, 6] }, { kind: 'scene', thumbnail: [] }];
  await nextTick();
  assert.equal(previews.value[1], previews.value[0]);
  scope.stop();
  await assert.rejects(fetch(previews.value[0]));
});

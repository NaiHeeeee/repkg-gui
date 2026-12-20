import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import vm from 'node:vm';

const bridge = await readFile(new URL('../src-tauri/src/web_background_audio.js', import.meta.url), 'utf8');

async function initialize(modelresolution, physicalWidth, fps) {
  const sent = [];
  const context = {
    __repkgProjectProperties: {
      modelresolution: { value: modelresolution, options: ['2k','4k','8k'].map(value => ({ value })) },
      targetfps: { value: fps },
      showdialog: { value: true },
      bapointer: { value: true },
      scale: { value: 0.8 }
    },
    console, queueMicrotask, screen: { width: physicalWidth, height: 1080 },
    innerWidth: 1200, innerHeight: 800, devicePixelRatio: 1,
    Element: class {},
    HTMLMediaElement: class {},
    MutationObserver: class { observe() {} },
    document: { addEventListener() {} },
    addEventListener() {}
  };
  Object.defineProperty(context.HTMLMediaElement.prototype, 'muted', { configurable:true, get() { return false; }, set() {} });
  context.HTMLMediaElement.prototype.play = () => Promise.resolve();
  context.window = context;
  vm.runInNewContext(bridge, context);
  context.wallpaperPropertyListener = { applyUserProperties(props) { sent.push(props); } };
  await Promise.resolve();
  assert.equal(sent.length, 1);
  return sent[0];
}

test('web wallpaper defaults select a suitable authored texture tier and preserve configured scale', async () => {
  const props = await initialize('8k', 2560, 144);
  assert.equal(props.modelresolution.value, '4k');
  assert.equal(props.targetfps.value, 144);
  assert.equal(props.showdialog.value, false);
  assert.equal(props.bapointer.value, false);
  assert.equal(props.scale.value, 0.8);
  assert.equal((await initialize('2k', 3840, 30)).modelresolution.value, '2k');
  assert.equal((await initialize('8k', 7680, 60)).modelresolution.value, '8k');
});

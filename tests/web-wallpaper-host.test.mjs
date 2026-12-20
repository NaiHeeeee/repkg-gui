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
  Object.defineProperty(context.HTMLMediaElement.prototype, 'volume', { configurable:true, get() { return 1; }, set() {} });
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

test('web background sound stays muted by default and scales authored media and Web Audio volumes', async () => {
  let onMessage;
  class Media {
    constructor() { this.nativeMuted = false; this.nativeVolume = 1; }
    get muted() { return this.nativeMuted; }
    set muted(value) { this.nativeMuted = value; }
    get volume() { return this.nativeVolume; }
    set volume(value) { this.nativeVolume = value; }
    play() { return Promise.resolve(); }
  }
  class AudioNode {
    constructor(context) { this.context = context; this.connections = []; }
    connect(destination) { this.connections.push(destination); return destination; }
    disconnect(destination) { this.connections = this.connections.filter(node => node !== destination); }
  }
  class AudioContext {
    constructor() { this.destination = new AudioNode(this); this.state = 'running'; }
    createGain() { const node = new AudioNode(this); node.gain = { value: 1 }; return node; }
    createMediaElementSource() { return new AudioNode(this); }
    suspend() { this.state = 'suspended'; return Promise.resolve(); }
    resume() { this.state = 'running'; return Promise.resolve(); }
  }
  const parent = {};
  const context = {
    parent, HTMLMediaElement: Media, AudioNode, AudioContext,
    console, queueMicrotask, Element: class {},
    MutationObserver: class { observe() {} },
    document: { addEventListener() {} },
    addEventListener(type, listener) { if (type === 'message') onMessage = listener; }
  };
  context.window = context;
  vm.runInNewContext(bridge, context);
  const media = new Media();
  media.volume = 0.6;
  await media.play();
  assert.equal(media.nativeMuted, true);
  const audio = new context.AudioContext();
  const node = new AudioNode(audio);
  assert.equal(node.connect(audio.destination), audio.destination);
  const master = node.connections[0];
  assert.equal(master.gain.value, 0);
  assert.equal(audio.state, 'suspended');

  onMessage({ source: parent, data: { type: 'repkg-background-sound', enabled: true, volume: 0.5 } });
  assert.equal(media.nativeMuted, false);
  assert.equal(media.nativeVolume, 0.3);
  assert.equal(media.volume, 0.6);
  assert.equal(master.gain.value, 0.5);
  assert.equal(audio.state, 'running');
  media.volume = 0.8;
  assert.equal(media.nativeVolume, 0.4);
  const routed = new Media();
  routed.volume = 0.6;
  audio.createMediaElementSource(routed).connect(audio.destination);
  assert.equal(routed.nativeVolume, 0.6);
  assert.equal(master.gain.value, 0.5);

  onMessage({ source: parent, data: { type: 'repkg-background-sound', enabled: false, volume: 0.25 } });
  assert.equal(media.nativeMuted, true);
  assert.equal(media.nativeVolume, 0.2);
  assert.equal(master.gain.value, 0);
  assert.equal(audio.state, 'suspended');
  node.disconnect(audio.destination);
  assert.equal(node.connections.length, 0);
});

(() => {
  "use strict";
  let sound = false;
  let volume = 1;
  const media = new Set();
  const registered = new WeakSet();
  const cleanup = new FinalizationRegistry(ref => media.delete(ref));
  const contexts = new Set();
  const initialMute = new WeakMap();
  const mediaVolumes = new WeakMap();
  const routedMedia = new WeakSet();
  const masterGains = new WeakMap();
  const muted = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, "muted");
  const mediaVolume = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, "volume");

  function applyMedia(element) {
    muted.set.call(element, !sound || !!initialMute.get(element));
    mediaVolume.set.call(element, mediaVolumes.get(element) * (routedMedia.has(element) ? 1 : volume));
  }
  function register(element) {
    if (!(element instanceof HTMLMediaElement) || registered.has(element)) return;
    registered.add(element);
    const ref = new WeakRef(element);
    media.add(ref);
    cleanup.register(element, ref);
    initialMute.set(element, muted.get.call(element));
    mediaVolumes.set(element, mediaVolume.get.call(element));
    applyMedia(element);
  }
  function applySound() {
    for (const ref of media) {
      const element = ref.deref();
      if (element) applyMedia(element);
      else media.delete(ref);
    }
    for (const context of contexts) {
      if (context.state === "closed") { contexts.delete(context); continue; }
      const gain = masterGains.get(context);
      if (gain) gain.gain.value = sound ? volume : 0;
      const action = sound ? context.resume() : context.suspend();
      action.catch(() => {});
    }
  }
  Object.defineProperty(HTMLMediaElement.prototype, "muted", {
    ...muted, set(value) {
      register(this);
      initialMute.set(this, !!value);
      muted.set.call(this, !sound || value);
    }
  });
  Object.defineProperty(HTMLMediaElement.prototype, "volume", {
    ...mediaVolume,
    get() { return mediaVolumes.get(this) ?? mediaVolume.get.call(this); },
    set(value) {
      const requested = Number(value);
      if (!Number.isFinite(requested) || requested < 0 || requested > 1) {
        // Preserve the native validation and exception type for invalid values.
        mediaVolume.set.call(this, value);
        return;
      }
      register(this);
      mediaVolumes.set(this, requested);
      mediaVolume.set.call(this, requested * (routedMedia.has(this) ? 1 : volume));
    }
  });
  const play = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function (...args) {
    register(this);
    applyMedia(this);
    return play.apply(this, args);
  };

  // A context can have many independent audio graphs. Route only connections
  // to its actual output through one master gain, preserving authored gains.
  if (window.AudioNode) {
    const connect = AudioNode.prototype.connect;
    const disconnect = AudioNode.prototype.disconnect;
    AudioNode.prototype.connect = function (destination, ...args) {
      const context = this.context;
      if (contexts.has(context) && destination === context.destination) {
        let gain = masterGains.get(context);
        if (!gain) {
          gain = context.createGain();
          gain.gain.value = sound ? volume : 0;
          connect.call(gain, destination);
          masterGains.set(context, gain);
        }
        connect.call(this, gain, ...args);
        return destination;
      }
      return connect.call(this, destination, ...args);
    };
    AudioNode.prototype.disconnect = function (...args) {
      const context = this.context;
      if (args[0] === context.destination && masterGains.has(context)) {
        args[0] = masterGains.get(context);
      }
      return disconnect.apply(this, args);
    };
  }
  for (const key of ["AudioContext", "webkitAudioContext"]) {
    const Native = window[key];
    if (!Native) continue;
    window[key] = class extends Native {
      constructor(...args) { super(...args); contexts.add(this); if (!sound) this.suspend().catch(() => {}); }
      resume() { return sound ? super.resume() : Promise.resolve(); }
      createMediaElementSource(element) {
        const source = super.createMediaElementSource(element);
        // This element now passes through the context's master gain.
        register(element);
        routedMedia.add(element);
        applyMedia(element);
        return source;
      }
    };
  }
  // Observe only actual new media elements, instead of rescanning the document
  // and suspending every AudioContext for every animation-related DOM mutation.
  new MutationObserver(records => {
    for (const record of records) for (const node of record.addedNodes) {
      if (!(node instanceof Element)) continue;
      register(node);
      node.querySelectorAll("audio,video").forEach(register);
    }
  }).observe(document, { childList: true, subtree: true });
  document.addEventListener("play", event => register(event.target), true);
  window.addEventListener("message", event => {
    if (event.source !== parent || event.data?.type !== "repkg-background-sound") return;
    sound = event.data.enabled === true;
    volume = typeof event.data.volume === "number" && Number.isFinite(event.data.volume)
      ? Math.min(1, Math.max(0, event.data.volume)) : 1;
    applySound();
  });

  // Wallpaper Engine normally supplies these defaults before the first model load.
  const declared = window.__repkgProjectProperties ?? {};
  delete window.__repkgProjectProperties;
  function initialProperties() {
    const props = Object.create(null);
    for (const [key, property] of Object.entries(declared)) {
      if (property && Object.hasOwn(property, "value")) props[key] = { value: property.value };
    }
    // Size model textures to the physical display, preserving authored lower tiers.
    // Use the screen rather than the initial window size to avoid reloading on F11.
    const resolution = declared.modelresolution;
    const selected = typeof resolution?.value === "string" ? resolution.value.toLowerCase() : "";
    const tier = value => /^([248])k$/i.test(value ?? "") ? Number(value[0]) * 1024 : 0;
    if (tier(selected) && Array.isArray(resolution.options)) {
      const pixels = Math.max(screen.width, screen.height, innerWidth, innerHeight) * devicePixelRatio;
      const options = resolution.options.map(option => option.value).filter(value => tier(value) && tier(value) <= tier(selected)).sort((a,b) => tier(a)-tier(b));
      if (options.length) props.modelresolution.value = options.find(value => tier(value) >= pixels) ?? options.at(-1);
    }
    for (const key of ["bapointer", "bapersistenttrail", "mousetracking", "headpatting", "showdialog", "drawHitboxes"]) {
      if (typeof props[key]?.value === "boolean") props[key].value = false;
    }
    return props;
  }
  let applied = false;
  function applyDefaults() {
    const listener = window.wallpaperPropertyListener;
    if (applied || typeof listener?.applyUserProperties !== "function") return;
    applied = true;
    try { listener.applyUserProperties(initialProperties()); }
    catch (error) { console.warn("Wallpaper properties:", error); }
  }
  // Some projects declare the listener during initialization, others on load.
  // Dispatch in a microtask, after initialization and before deferred model loads.
  let listener;
  if (!Object.hasOwn(window, "wallpaperPropertyListener")) {
    Object.defineProperty(window, "wallpaperPropertyListener", {
      configurable: true, get: () => listener,
      set(value) { listener = value; queueMicrotask(applyDefaults); }
    });
  }
  document.addEventListener("DOMContentLoaded", () => {
    applyDefaults();
    // Pointer plug-ins may wrap the listener after the model script initializes.
    // Reapply only their controls and FPS, never the model-resolution setting.
    const props = initialProperties();
    const controls = {};
    for (const key of ["bapointer", "bapersistenttrail", "targetfps"]) {
      if (props[key]) controls[key] = props[key];
    }
    if (Object.keys(controls).length) {
      try { window.wallpaperPropertyListener?.applyUserProperties?.(controls); }
      catch (error) { console.warn("Wallpaper controls:", error); }
    }
  }, { once: true });
  window.addEventListener("load", applyDefaults, { once: true });
})();

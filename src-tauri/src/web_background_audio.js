(() => {
  "use strict";
  let sound = false;
  const media = new Set();
  const contexts = new Set();
  const initialMute = new WeakMap();
  const muted = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, "muted");
  function register(element) {
    if (!(element instanceof HTMLMediaElement) || media.has(element)) return;
    media.add(element);
    initialMute.set(element, muted.get.call(element));
    muted.set.call(element, !sound || !!initialMute.get(element));
  }
  function applySound() {
    for (const element of media) muted.set.call(element, !sound || !!initialMute.get(element));
    for (const context of contexts) {
      if (context.state === "closed") { contexts.delete(context); continue; }
      const action = sound ? context.resume() : context.suspend();
      action.catch(() => {});
    }
  }
  Object.defineProperty(HTMLMediaElement.prototype, "muted", {
    ...muted, set(value) {
      media.add(this);
      initialMute.set(this, !!value);
      muted.set.call(this, !sound || value);
    }
  });
  const play = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function (...args) {
    register(this);
    muted.set.call(this, !sound || !!initialMute.get(this));
    return play.apply(this, args);
  };
  for (const key of ["AudioContext", "webkitAudioContext"]) {
    const Native = window[key];
    if (!Native) continue;
    window[key] = class extends Native {
      constructor(...args) { super(...args); contexts.add(this); if (!sound) this.suspend().catch(() => {}); }
      resume() { return sound ? super.resume() : Promise.resolve(); }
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

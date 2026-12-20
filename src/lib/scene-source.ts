import type { Source } from 'webwallgl';

export type SceneErrorReasonKey =
  | 'background.scene_reason_missing'
  | 'background.scene_reason_webgl'
  | 'background.scene_reason_unsupported'
  | 'background.scene_reason_unknown';

export function classifySceneError(error: unknown): SceneErrorReasonKey {
  const message = error instanceof Error ? `${error.name}: ${error.message}` : String(error ?? '');
  if (/changed|os error [23]\b|no such file|cannot find|not found|enoent|expired/i.test(message)) {
    return 'background.scene_reason_missing';
  }
  if (/webgl|context|shader|program|framebuffer|gl\./i.test(message)) {
    return 'background.scene_reason_webgl';
  }
  if (/missing scene\.json|unexpected token|json|scene asset|invalid|unsupported|script|model/i.test(message)) {
    return 'background.scene_reason_unsupported';
  }
  return 'background.scene_reason_unknown';
}

// The session URL only addresses one validated archive. No project-provided URL
// is used for navigation, script loading, or filesystem access.
export function sceneSource(endpoint: string, properties: Record<string, unknown> | null) {
  // WebWallGL probes assets before loading them. Reuse those bytes only during
  // this mount and never share an aborted request with another load.
  const videos = new WeakMap<Uint8Array, { url: string; width: number; height: number }>();
  const cache = new Map<string, Uint8Array | null>();
  const requests = new Map<string, { signal?: AbortSignal; promise: Promise<Uint8Array | null> }>();
  let used = 0;
  let loading = true;
  function release() {
    loading = false;
    cache.clear();
  }
  async function load(name: string, signal?: AbortSignal) {
    const query = new URLSearchParams({ name });
    const response = await fetch(endpoint + '?' + query, { signal });
    if (!response.ok && response.status !== 404) throw new Error('Scene asset ' + response.status);
    const bytes = response.ok ? new Uint8Array(await response.arrayBuffer()) : null;
    signal?.throwIfAborted();
    if (bytes && bytes.byteLength >= 8 && response.headers.get('content-type') === 'application/x-repkg-video') {
      const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
      videos.set(bytes, {
        url: endpoint + '?' + new URLSearchParams({ video: name }),
        width: view.getUint32(0, true),
        height: view.getUint32(4, true)
      });
    }
    const size = bytes?.byteLength ?? 0;
    if (loading && name !== 'scene.json' && cache.size < 1024 && used + size <= 32 * 1024 * 1024) {
      cache.set(name, bytes);
      used += size;
    }
    return bytes;
  }
  async function needsDepth(signal: AbortSignal) {
    const bytes = await load('scene.json', signal);
    if (!bytes) throw new Error('Missing scene.json');
    cache.set('scene.json', bytes);
    const scene = JSON.parse(new TextDecoder().decode(bytes));
    return !scene.general?.orthogonalprojection || !!scene.general.perspective ||
      (Array.isArray(scene.objects) && scene.objects.some((o: Record<string, unknown>) =>
        o && o.visible !== false && (o.model || o.perspective || o.depthMesh || o.mesh)
      ));
  }
  const source: Source = {
    dispose: release,
    async project() {
      return {
        type: 'scene',
        file: 'scene.json',
        general: { properties: properties ?? {} }
      };
    },
    async scenePkg() {
      throw new Error('Scene directory unavailable');
    },
    async sceneDir() {
      return {
        entry: 'scene.json',
        videoTexture: (bytes: Uint8Array) => videos.get(bytes),
        prefetch(files: Set<string>, signal: AbortSignal) {
          for (const name of [...files].slice(0, 24)) {
            if (typeof name === 'string' && name.endsWith('.json')) {
              void read(name, signal).catch(() => {});
            }
          }
        },
        read
      };
    }
  };
  async function read(name: string, signal?: AbortSignal) {
    signal?.throwIfAborted();
    if (cache.has(name)) return cache.get(name)!;
    const pending = requests.get(name);
    if (pending && pending.signal === signal) return pending.promise;
    const request = { signal, promise: load(name, signal) };
    requests.set(name, request);
    try {
      return await request.promise;
    } finally {
      if (requests.get(name) === request) requests.delete(name);
    }
  }
  return { ...source, needsDepth, clearCache: release };
}

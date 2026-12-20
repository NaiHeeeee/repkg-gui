import { call, convertFileSrc } from './desktop';

let pending = Promise.resolve();

export function loadExtractPreview(path: string, signal: AbortSignal): Promise<Blob | null> {
  // Serialize decoding so a large drop cannot load several video textures at once.
  const preview = pending.then(async () => {
    if (signal.aborted) return null;
    if (/\.tex$/i.test(path)) {
      const token = crypto.randomUUID();
      const opened = await call('open_tex_preview', { path, token }).catch(() => false);
      if (opened === true) {
        try {
          if (signal.aborted) return null;
          const canvas = document.createElement('canvas');
          if (!await drawVideoFrame(convertFileSrc('tex-preview-' + token, 'workshop-preview'), canvas, signal)) return null;
          return await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.86));
        } finally { await call('close_tex_preview', { token }).catch(() => {}); }
      }
    }
    const response = await call('render_extract_preview', { path });
    if (signal.aborted) return null;
    const bytes = Array.isArray(response) ? Uint8Array.from(response) : new Uint8Array(response);
    const type = previewMime(bytes);
    if (!type) return null;
    const source = new Blob([bytes], { type });
    return type === 'video/mp4' ? videoThumbnail(source, signal) : source;
  }).catch(() => null);
  pending = preview.then(() => {});
  return preview;
}

export function previewMime(bytes: Uint8Array): string | null {
  if (bytes[0] === 137 && bytes[1] === 80 && bytes[2] === 78 && bytes[3] === 71) return 'image/png';
  if (bytes[0] === 255 && bytes[1] === 216 && bytes[2] === 255) return 'image/jpeg';
  const header = String.fromCharCode(...bytes.subarray(0, 12));
  if (header.startsWith('GIF87a') || header.startsWith('GIF89a')) return 'image/gif';
  if (header.startsWith('RIFF') && header.slice(8, 12) === 'WEBP') return 'image/webp';
  if (header.slice(4, 8) === 'ftyp') return 'video/mp4';
  return null;
}

export async function videoThumbnail(source: Blob, signal: AbortSignal): Promise<Blob | null> {
  const url = URL.createObjectURL(source);
  const canvas = document.createElement('canvas');
  try {
    if (!await drawVideoFrame(url, canvas, signal)) return null;
    return await new Promise(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.86));
  } finally {
    URL.revokeObjectURL(url);
  }
}

let frameQueue = Promise.resolve();

export function paintVideoFrame(video: HTMLVideoElement, canvas: HTMLCanvasElement, maxEdge = 720) {
  if (!video.videoWidth || !video.videoHeight) return false;
  const scale = Math.min(1, maxEdge / Math.max(video.videoWidth, video.videoHeight));
  const width = Math.max(1, Math.round(video.videoWidth * scale));
  const height = Math.max(1, Math.round(video.videoHeight * scale));
  if (canvas.width !== width) canvas.width = width;
  if (canvas.height !== height) canvas.height = height;
  const context = canvas.getContext('2d');
  if (!context) return false;
  try {
    context.drawImage(video, 0, 0, width, height);
    return true;
  } catch {
    return false;
  }
}

export function drawVideoFrame(url: string, canvas: HTMLCanvasElement, signal: AbortSignal, maxEdge = 720) {
  const frame = frameQueue.then(() => signal.aborted ? false : decodeFrame(url, canvas, signal, maxEdge));
  frameQueue = frame.then(() => {}, () => {});
  return frame;
}

async function decodeFrame(url: string, canvas: HTMLCanvasElement, signal: AbortSignal, maxEdge: number) {
  const video = document.createElement('video');
  video.preload = 'auto';
  video.muted = true;
  if (/^https?:\/\/workshop-preview\.localhost\//.test(url)) video.crossOrigin = 'anonymous';
  try {
    const hasFrame = await new Promise<boolean>(resolve => {
      const finish = (ready: boolean) => {
        clearTimeout(timeout);
        signal.removeEventListener('abort', fail);
        video.onloadeddata = video.onerror = null;
        resolve(ready);
      };
      const fail = () => finish(false);
      const timeout = setTimeout(fail, 5000);
      video.onloadeddata = () => finish(true);
      video.onerror = fail;
      signal.addEventListener('abort', fail, { once: true });
      video.src = url;
    });
    return hasFrame && !signal.aborted && paintVideoFrame(video, canvas, maxEdge);
  } finally {
    video.removeAttribute('src');
    video.load();
  }
}

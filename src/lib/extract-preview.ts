import { call } from './desktop';

let pending = Promise.resolve();

export function loadExtractPreview(path: string, signal: AbortSignal): Promise<Blob | null> {
  // Serialize decoding so a large drop cannot load several video textures at once.
  const preview = pending.then(async () => {
    if (signal.aborted) return null;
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
  const video = document.createElement('video');
  video.preload = 'auto';
  video.muted = true;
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
    if (!hasFrame || signal.aborted || !video.videoWidth || !video.videoHeight) return null;
    const canvas = document.createElement('canvas');
    const scale = Math.min(1, 720 / Math.max(video.videoWidth, video.videoHeight));
    canvas.width = Math.max(1, Math.round(video.videoWidth * scale));
    canvas.height = Math.max(1, Math.round(video.videoHeight * scale));
    const context = canvas.getContext('2d');
    if (!context) return null;
    context.drawImage(video, 0, 0, canvas.width, canvas.height);
    return await new Promise(resolve => canvas.toBlob(resolve, 'image/jpeg', 0.86));
  } finally {
    video.removeAttribute('src');
    video.load();
    URL.revokeObjectURL(url);
  }
}

export interface ResourceEntry {
  index: number;
  name: string;
  parent: string;
  path: string;
  kind: string;
  size: number;
}

const BACKGROUND_LIMIT = 64 * 1024 * 1024;

export function canUseResourceBackground(entry: ResourceEntry) {
  if (entry.size <= 0 || entry.size > BACKGROUND_LIMIT) return false;
  if (entry.kind === 'tex') return true;
  const extension = entry.name.split('.').pop()?.toLowerCase();
  return entry.kind === 'image' && ['jpg', 'jpeg', 'png', 'gif', 'webp'].includes(extension ?? '') ||
    entry.kind === 'video' && ['mp4', 'webm', 'mov', 'avi'].includes(extension ?? '');
}

// The backend has one media session. Serialize open/preview calls even across dialog remounts.
let pending = Promise.resolve();
export function queueResourcePreview(task: () => Promise<void>) {
  const result = pending.then(task);
  pending = result.catch(() => {});
  return result;
}

export async function copyResourceImage(media: HTMLImageElement | HTMLVideoElement, width: number, height: number) {
  if (!width || !height || width * height > 36 * 1024 * 1024) throw new Error("Image exceeds pixel budget");
  if (!navigator.clipboard?.write || typeof ClipboardItem === 'undefined') throw new Error('Clipboard unavailable');
  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  try {
    const context = canvas.getContext('2d');
    if (!context) throw new Error('Canvas unavailable');
    context.drawImage(media, 0, 0, width, height);
    const blob = new Promise<Blob>((resolve, reject) => {
      canvas.toBlob(value => value ? resolve(value) : reject(new Error('PNG encoding failed')), 'image/png');
    });
    // Handle encoding rejection even if ClipboardItem construction itself throws.
    void blob.catch(() => {});
    await Promise.all([blob, navigator.clipboard.write([new ClipboardItem({ 'image/png': blob })])]);
  } finally {
    canvas.width = canvas.height = 0;
  }
}

export function resourcePageForIndex(entries: Pick<ResourceEntry, 'index'>[], index: number) {
  const position = entries.findIndex(entry => entry.index === index);
  return position < 0 ? -1 : Math.floor(position / 100);
}

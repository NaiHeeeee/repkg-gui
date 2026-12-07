import { shallowRef } from 'vue';
import type { LatestReleaseInfo, UpdateDownloadProgress } from './desktop';

type Ready = { kind: 'ready'; stagedPath: string; release: LatestReleaseInfo };
type UpdateState =
  | { kind: 'idle' }
  | { kind: 'available' }
  | ({ kind: 'downloading'; cancelling: boolean } & UpdateDownloadProgress)
  | Ready
  | { kind: 'installing' }
  | { kind: 'error'; reason: string; retry?: Ready };

interface UpdateOperations {
  listen: (progress: (value: UpdateDownloadProgress) => void) => Promise<() => void>;
  download: (release: LatestReleaseInfo, downloadId: string) => Promise<string>;
  cancel: (downloadId: string) => Promise<void>;
  isChecking?: () => boolean;
  install: (release: LatestReleaseInfo, stagedPath: string) => Promise<void>;
}

function errorText(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

export function createUpdateFlow(operations: UpdateOperations) {
  const release = shallowRef<LatestReleaseInfo | null>(null);
  const state = shallowRef<UpdateState>({ kind: 'idle' });

  function setRelease(next: LatestReleaseInfo | null) {
    if (state.value.kind === 'downloading' || state.value.kind === 'installing') return;
    const previous = release.value;
    release.value = next;
    if (next && previous?.tag === next.tag && previous?.assetName === next.assetName
      && previous?.sha256 === next.sha256 && previous?.inAppSupported === next.inAppSupported) return;
    state.value = { kind: next ? 'available' : 'idle' };
  }

  async function startDownload() {
    const current = release.value;
    if (!current?.inAppSupported || !current.assetName || !current.sha256
      || !['available', 'error'].includes(state.value.kind)) return;
    const downloadId = crypto.randomUUID();
    state.value = {
      kind: 'downloading', downloadId, downloaded: 0, total: current.assetSize, percent: null,
      stage: 'downloading', cancelling: false,
    };
    let unlisten: (() => void) | undefined;
    try {
      unlisten = await operations.listen(progress => {
        if (state.value.kind !== 'downloading' || progress.downloadId !== state.value.downloadId) return;
        state.value = { ...state.value, ...progress };
      });
      const stagedPath = await operations.download(current, downloadId);
      state.value = state.value.cancelling
        ? { kind: 'available' }
        : { kind: 'ready', stagedPath, release: current };
    } catch (error) {
      const reason = errorText(error);
      state.value = reason === 'update_cancelled' ? { kind: 'available' } : { kind: 'error', reason };
    } finally {
      unlisten?.();
    }
  }

  function cancel() {
    if (state.value.kind !== 'downloading' || state.value.cancelling) return;
    const { downloadId } = state.value;
    state.value = { ...state.value, cancelling: true };
    void operations.cancel(downloadId).catch(() => {
      if (state.value.kind === 'downloading' && state.value.downloadId === downloadId) {
        state.value = { ...state.value, cancelling: false };
      }
    });
  }

  async function install(ready: Ready, prepare?: () => Promise<void>) {
    state.value = { kind: 'installing' };
    try {
      await prepare?.();
      await operations.install(ready.release, ready.stagedPath);
    } catch (error) {
      const reason = errorText(error);
      state.value = {
        kind: 'error', reason,
        retry: ['update_hash_mismatch', 'update_invalid_package'].includes(reason) ? undefined : ready,
      };
    }
  }

  function primaryAction(prepare?: () => Promise<void>) {
    if (operations.isChecking?.()) return;
    const value = state.value;
    if (value.kind === 'ready') return install(value, prepare);
    if (value.kind === 'error' && value.retry) return install(value.retry, prepare);
    return startDownload();
  }

  return { release, state, setRelease, primaryAction, cancel };
}

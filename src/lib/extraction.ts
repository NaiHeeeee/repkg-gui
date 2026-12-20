import { computed, ref, shallowRef } from 'vue';
import { listen } from '@tauri-apps/api/event';
import { t } from '../i18n';
import { call, isDesktop } from './desktop';
import type { ExtractProgressEvent, ExtractionRecovery, ExtractionResult } from './desktop';
import { computeOverallExtractionPercent, isExtractionCancelledError } from './extraction-progress';
import type { ExtractionCardState } from './extraction-progress';
import { notify } from './notifications';
import { recordExtractedWallpaper, refreshExtractedIndex, extractedPath } from './extracted-index';
import { defaultExtractPath, saveSetting, settings } from './settings';
import type { Wallpaper } from './workshop';
import { joinPath, normalizePath, steamappsFromPath } from './workshop';
import { beginTask, finishTask, updateTask } from './tasks';

export interface ResourceSelection { version: string; indices: number[]; mediaOnly?: boolean }
export const resourceSource = shallowRef<Wallpaper | PackageFile>();

function recordResourceExport(selection: ResourceSelection | undefined, result: ExtractionResult) {
  if (!selection || !result.publishedFiles) return;
  try { localStorage.setItem('resource-export:' + selection.version, result.output); }
  catch { /* A storage quota must not change the extraction result. */ }
}

export interface PackageFile {
  path: string;
  name: string;
  size: number;
}

type ExtractPathKey = 'extract-path' | 'extract-path-manual';
export const extracting = ref(false);
export const manualExtracting = ref(false);
export const extractionBusy = computed(() => extracting.value || manualExtracting.value);
export const importing = ref(false);
export const extractionCard = shallowRef<ExtractionCardState>(null);
type ConflictChoice = 'copy' | 'replace' | 'cancel';
export const importConflict = shallowRef<{ path: string; canReplace: boolean; choose: (choice: ConflictChoice) => void }>();

let activeJobId: string | null = null;
let batchCancelled = false;
let lastTaskbarKey = '';

function syncTaskbar(status: 'none' | 'indeterminate' | 'normal' | 'error', progress?: number) {
  if (!isDesktop()) return;
  const rounded = progress === undefined ? undefined : Math.min(100, Math.max(0, Math.round(progress)));
  const key = `${status}:${rounded ?? ''}`;
  if (key === lastTaskbarKey) return;
  lastTaskbarKey = key;
  void call('set_extraction_taskbar_progress', { status, progress: rounded }).catch(() => undefined);
}

export function dismissExtractionCard() {
  if (extractionCard.value?.kind === 'done') {
    extractionCard.value = null;
  }
}

export function cancelExtraction() {
  const current = extractionCard.value;
  if (current?.kind !== 'running' || current.cancelling) return;
  batchCancelled = true;
  const jobId = activeJobId ?? current.jobId;
  extractionCard.value = { ...current, cancelling: true };
  if (isDesktop() && jobId) {
    void call('cancel_extraction', { jobId }).catch(() => undefined);
  }
}

export function openExtractionDetails() {
  const current = extractionCard.value;
  if (current?.kind !== 'done') return;
  const body = current.details ? `${current.summary}\n\n${current.details}` : current.summary;
  void result(body, [], current.recoveryPath);
}

export function retryExtractionCardRecovery() {
  const current = extractionCard.value;
  if (current?.kind !== 'done' || !current.recoveryPath) return;
  void retryRecovery(current.recoveryPath);
}

function nextJobId() {
  return typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
    ? crypto.randomUUID()
    : `extract-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`;
}

async function listenExtractProgress(onProgress: (event: ExtractProgressEvent) => void): Promise<() => void> {
  if (!isDesktop()) return () => undefined;
  try {
    return await listen<ExtractProgressEvent>('extract-progress', event => {
      onProgress(event.payload);
    });
  } catch {
    return () => undefined;
  }
}
const result = (message: string, warnings: readonly string[] = [], recoveryPath?: string) => notify(
  [message, ...warnings].join('\n\n'),
  {
    titleKey: 'messages.extract_result',
    duration: warnings.length || recoveryPath ? 0 : 3000,
    action: recoveryPath ? { labelKey: 'buttons.retry_extract_recovery', run: () => { void retryRecovery(recoveryPath); } } : undefined
  }
);

function extractionWarnings(recovery?: ExtractionRecovery, skippedPaths: Iterable<string> = []) {
  const cleanups = new Set(recovery?.cleanupWarnings);
  const skipped = new Set(skippedPaths);
  const conflicts = new Map((recovery?.recoveryConflicts ?? [])
    .map(conflict => [conflict.target + '\n' + conflict.backup, conflict] as const));
  const unreadable = new Map((recovery?.unreadableLogs ?? [])
    .map(issue => [issue.path, issue] as const));
  const warnings: string[] = [];
  if (conflicts.size) {
    const details = [...conflicts.values()].map(({ target, backup, message }) =>
      [target, message, ...(backup ? [t('messages.recovery_backup', { path: backup })] : [])].join('\n'));
    warnings.push([t('messages.recovery_pending'), ...details].join('\n'));
  }
  if (unreadable.size) {
    const details = [...unreadable.values()].map(({ path, message, blockedPaths }) =>
      [path, message, ...(blockedPaths === null
        ? [t('messages.recovery_scope_unknown')]
        : blockedPaths)].join('\n'));
    warnings.push([t('messages.recovery_unreadable'), ...details].join('\n'));
  }
  if (skipped.size) warnings.push([t('messages.recovery_skipped'), ...skipped].join('\n'));
  if (cleanups.size) warnings.push([t('messages.recovery_cleanup'), ...cleanups].join('\n'));
  return warnings;
}

function needsRecovery(result: ExtractionRecovery) {
  return result.recoveryConflicts.length || result.cleanupWarnings.length || result.unreadableLogs.length;
}

function blockedByRecovery(result: ExtractionResult) {
  return !result.publishedFiles && (
    result.skippedPaths.length > 0 || result.unreadableLogs.some(issue => issue.blockedPaths === null)
  );
}

async function retryRecovery(path: string) {
  try {
    const recovery = await call('retry_extract_recovery', { path: normalizePath(path) });
    const warnings = extractionWarnings(recovery);
    await result(t('messages.recovery_checked'), warnings, warnings.length ? path : undefined);
  } catch (error) {
    await result(t('messages.recovery_retry_failed', { error: String(error) }), [], path);
  }
}
const extractOptions = (mediaOnly = false) => ({
  only_images: settings['only-images'],
  filter_mode: settings['extract-filter-mode'],
  filter_exts: settings['extract-filter-exts'],
  keep_raw_tex: !mediaOnly && settings['keep-raw-tex'],
  write_tex_json: !mediaOnly && settings['write-tex-json'],
  copy_project: settings['copy-project-files'],
  use_project_name: settings['use-project-name'],
  no_tex_convert: !mediaOnly && settings['no-tex-convert'],
  single_dir: settings['ignore-dir-structure'],
  overwrite: settings['overwrite-files']
});

export async function chooseFolder() {
  try {
    return await call('select_folder');
  } catch (error) {
    void notify(t('messages.select_folder_error', { error: String(error) }));
  }
}

export async function chooseExtractPath(key: ExtractPathKey) {
  const path = await chooseFolder();
  if (path) await saveSetting(key, path);
}

export async function restoreExtractPaths(keys: ExtractPathKey[], automatic = false) {
  const path = await defaultExtractPath();
  await Promise.all(keys.filter(key => !automatic || !settings[key])
    .map(key => saveSetting(key, path, automatic ? 'automatic' : undefined)));
}

export async function openFolder(path: string | undefined, duration = 0) {
  if (!path) return notify(t('messages.empty_path'));
  if (!isDesktop()) return notify(t('messages.desktop_only'));
  try {
    await call('open_folder', { path: normalizePath(path) });
  } catch (error) {
    await notify(t('messages.open_folder_error', { error: String(error) }), { duration });
  }
}

export async function openExtractPath(path: string) {
  if (path.trim()) return openFolder(path.trim());
  return notify(t('messages.set_extract_path_first'));
}

export async function openLastExtraction(wallpaper: Wallpaper) {
  await refreshExtractedIndex();
  const path = extractedPath(wallpaper);
  if (path) await openFolder(path);
}

async function trackExtraction(wallpaper: Wallpaper, output: string, warnings: string[]) {
  if (!wallpaper.key || !wallpaper.path) return;
  try {
    await recordExtractedWallpaper(wallpaper, output);
  } catch (error) {
    warnings.push(t('library.index_write_failed', { error: String(error) }));
  }
}

async function openAfterExtraction(path: string | undefined) {
  if (path && settings['auto-open-extract-folder']) await openFolder(path, 3000);
}

export async function extractWallpaper(wallpaper: Wallpaper, selection?: ResourceSelection) {
  if (extractionBusy.value) return;
  if (!isDesktop()) return notify(t('messages.desktop_only'));
  if (!wallpaper.path) return notify(t('messages.no_wallpaper_selected'));
  if (wallpaper.pkgSize === null) return notify(t('library.no_scene_package'));
  const path = settings['extract-path'].trim();
  if (!path) return notify(t('messages.set_extract_path_first'));
  extracting.value = true;
  batchCancelled = false;
  const jobId = nextJobId();
  activeJobId = jobId;
  const fileName = wallpaper.name || wallpaper.id || 'scene.pkg';
  const task = beginTask('extract', fileName, () => extractWallpaper(wallpaper, selection), cancelExtraction);
  extractionCard.value = {
    kind: 'running',
    jobId,
    fileIndex: 1,
    totalFiles: 1,
    fileName,
    currentEntry: 0,
    totalEntries: 0,
    entryPath: '',
    stage: 'extracting',
    percent: null,
    cancelling: false,
  };
  syncTaskbar('indeterminate');
  const unlisten = await listenExtractProgress(event => {
    if (event.jobId !== jobId) return;
    const current = extractionCard.value;
    if (current?.kind !== 'running' || current.jobId !== jobId) return;
    const percent = computeOverallExtractionPercent(1, 1, event.current, event.total);
    extractionCard.value = {
      ...current,
      currentEntry: event.current,
      totalEntries: event.total,
      entryPath: event.entryPath,
      stage: event.stage,
      percent,
    };
    if (percent !== null) syncTaskbar('normal', percent);
    updateTask(task, { progress: percent ?? undefined, details: event.entryPath });
  });
  try {
    const extraction = await call('extract_pkg', {
      input: joinPath(wallpaper.path, 'scene.pkg'),
      options: {
        ...extractOptions(selection?.mediaOnly), selection, output: normalizePath(path),
        folder_name: settings['create-folder-per-wallpaper'] ? wallpaper.id : null
      },
      jobId,
    });
    recordResourceExport(selection, extraction);
    const blocked = blockedByRecovery(extraction);
    const warnings = extractionWarnings(extraction, extraction.skippedPaths);
    if (!blocked && !selection) await trackExtraction(wallpaper, extraction.output, warnings);
    const retryPath = needsRecovery(extraction) ? path : undefined;
    const summary = t(blocked ? 'messages.recovery_no_output' : 'messages.extract_success');
    extractionCard.value = {
      kind: 'done',
      tone: blocked || warnings.length || retryPath ? 'warning' : 'success',
      summary,
      details: warnings.join('\n\n'),
      outputPath: blocked ? undefined : extraction.output,
      recoveryPath: retryPath,
    };
    finishTask(task, extractionCard.value.tone, [summary, ...warnings].join('\n'), extractionCard.value.outputPath);
    if (!blocked) await openAfterExtraction(extraction.output);
  } catch (error) {
    if (batchCancelled || isExtractionCancelledError(error)) {
      extractionCard.value = {
        kind: 'done',
        tone: 'cancelled',
        summary: t('messages.extract_cancelled'),
        details: '',
      };
    } else {
      extractionCard.value = {
        kind: 'done',
        tone: 'error',
        summary: t('messages.extract_failed', { error: String(error) }),
        details: String(error),
      };
    }
  } finally {
    const card = extractionCard.value;
    if (card?.kind === 'done') finishTask(task, card.tone, [card.summary, card.details].filter(Boolean).join('\n'), card.outputPath);
    unlisten();
    activeJobId = null;
    batchCancelled = false;
    syncTaskbar('none');
    extracting.value = false;
  }
}

export async function extractWallpapers(items: readonly Wallpaper[]) {
  if (extractionBusy.value) return;
  if (!isDesktop()) return notify(t('messages.desktop_only'));
  if (items.length && items.every(wallpaper => wallpaper.pkgSize === null)) {
    return notify(t('library.no_scene_package'));
  }
  const wallpapers = items.filter(wallpaper => wallpaper.path && wallpaper.pkgSize !== null);
  await extractBatch(wallpapers.map(wallpaper => ({
    path: joinPath(wallpaper.path!, 'scene.pkg'), name: wallpaper.name, size: wallpaper.pkgSize ?? 0,
  })), undefined, wallpapers);
}

export async function extractPackages(files: readonly PackageFile[], selection?: ResourceSelection) {
  await extractBatch(files, selection);
}

async function extractBatch(files: readonly PackageFile[], selection?: ResourceSelection, wallpapers?: readonly Wallpaper[]) {
  if (extractionBusy.value) return;
  if (!files.length) return notify(t('messages.select_pkg_files'));
  const path = settings[wallpapers ? 'extract-path' : 'extract-path-manual'].trim();
  if (!path) return notify(t('messages.set_extract_path_first'));
  if (!isDesktop()) return notify(t('messages.desktop_only'));

  const busy = wallpapers ? extracting : manualExtracting;
  const task = beginTask('extract', files.map(file => file.name).join(', '), () => extractBatch(files, selection, wallpapers), cancelExtraction);
  busy.value = true;
  batchCancelled = false;
  let currentFileIndex = 1;
  syncTaskbar('indeterminate');
  const unlisten = await listenExtractProgress(event => {
    if (!activeJobId || event.jobId !== activeJobId) return;
    const current = extractionCard.value;
    if (current?.kind !== 'running' || current.jobId !== activeJobId) return;
    const percent = computeOverallExtractionPercent(currentFileIndex, files.length, event.current, event.total);
    extractionCard.value = {
      ...current,
      currentEntry: event.current,
      totalEntries: event.total,
      entryPath: event.entryPath,
      stage: event.stage,
      percent,
    };
    if (percent !== null) syncTaskbar('normal', percent);
    updateTask(task, { progress: percent ?? undefined, details: event.entryPath });
  });
  try {
    const options = extractOptions(selection?.mediaOnly);
    const separate = settings['create-folder-per-wallpaper'];
    const usedNames = new Set<string>();
    const outputs = new Set<string>();
    const skippedPaths = new Set<string>();
    let latestRecovery: ExtractionRecovery | undefined;
    const indexWarnings: string[] = [];
    let success = 0;
    let blocked = 0;
    let firstError: string | undefined;

    for (let index = 0; index < files.length; index++) {
      if (batchCancelled) break;
      const file = files[index];
      currentFileIndex = index + 1;
      const jobId = nextJobId();
      activeJobId = jobId;
      const initialPercent = computeOverallExtractionPercent(currentFileIndex, files.length, 0, 0);
      extractionCard.value = {
        kind: 'running',
        jobId,
        fileIndex: currentFileIndex,
        totalFiles: files.length,
        fileName: file.name,
        currentEntry: 0,
        totalEntries: 0,
        entryPath: '',
        stage: 'extracting',
        percent: initialPercent,
        cancelling: batchCancelled,
      };
      if (initialPercent !== null) syncTaskbar('normal', initialPercent);

      let folderName = null;
      if (separate) {
        const stem = wallpapers?.[index].id ?? (file.name.replace(/\.(pkg|mpkg|tex)$/i, '') || file.name);
        folderName = stem;
        for (let suffix = 1; options.overwrite && usedNames.has(folderName.toLowerCase()); suffix++) {
          folderName = stem + '_' + suffix;
        }
        usedNames.add(folderName.toLowerCase());
      }
      try {
        const extraction = await call('extract_pkg', {
          input: file.path,
          options: { ...options, selection, output: normalizePath(path), folder_name: folderName },
          jobId,
        });
        recordResourceExport(selection, extraction);
        latestRecovery = extraction;
        extraction.skippedPaths.forEach(skipped => skippedPaths.add(skipped));
        if (blockedByRecovery(extraction)) {
          blocked++;
        } else {
          outputs.add(extraction.output);
          success++;
          const wallpaper = wallpapers?.[index];
          if (wallpaper) await trackExtraction(wallpaper, extraction.output, indexWarnings);
        }
      } catch (error) {
        if (batchCancelled || isExtractionCancelledError(error)) {
          batchCancelled = true;
          break;
        }
        firstError ??= String(error);
      }
    }

    const warnings = [...extractionWarnings(latestRecovery, skippedPaths), ...indexWarnings];
    const retryPath = latestRecovery && needsRecovery(latestRecovery) ? path : undefined;
    const outputTarget = outputs.size > 1 ? path : outputs.values().next().value;
    if (batchCancelled) {
      const summary = success > 0
        ? t('messages.extract_cancelled_partial', { success })
        : t('messages.extract_cancelled');
      extractionCard.value = {
        kind: 'done',
        tone: warnings.length || retryPath ? 'warning' : 'cancelled',
        summary,
        details: warnings.join('\n\n'),
        outputPath: outputTarget,
        recoveryPath: retryPath,
      };
    } else {
      const failed = files.length - success - blocked;
      const summaryLines = [t('messages.extract_complete', { success, error: failed })];
      if (blocked) summaryLines.push(t('messages.recovery_blocked_packages', { count: blocked }));
      const detailParts = [...warnings];
      if (firstError) detailParts.unshift(t('messages.extract_failed', { error: firstError }));
      const tone = failed > 0 ? 'error' : (blocked || warnings.length || retryPath ? 'warning' : 'success');
      extractionCard.value = {
        kind: 'done',
        tone,
        summary: summaryLines.join(' '),
        details: detailParts.join('\n\n'),
        outputPath: outputTarget,
        recoveryPath: retryPath,
      };
      finishTask(task, tone, [extractionCard.value.summary, extractionCard.value.details].filter(Boolean).join('\n'), outputTarget);
      await openAfterExtraction(outputTarget);
    }
  } finally {
    const card = extractionCard.value;
    if (card?.kind === 'done') finishTask(task, card.tone, [card.summary, card.details].filter(Boolean).join('\n'), card.outputPath);
    else finishTask(task, 'error');
    unlisten();
    activeJobId = null;
    batchCancelled = false;
    syncTaskbar('none');
    busy.value = false;
  }
}

export async function importWallpaper(wallpaper: Wallpaper) {
  if (importing.value) return;
  if (!isDesktop()) return notify(t('messages.desktop_only'));
  if (!wallpaper.path) return notify(t('messages.no_wallpaper_selected'));
  importing.value = true;
  const task = beginTask('import', wallpaper.name, () => importWallpaper(wallpaper));
  try {
    const candidates = [wallpaper.path, ...settings['workshop-paths'], settings['extract-path']]
      .map(steamappsFromPath).filter((path): path is string => !!path);
    const steamapps = await call('find_wallpaper_engine_steamapps', { candidates });
    if (!steamapps) {
      finishTask(task, 'error', t('messages.steam_not_found'));
      await notify(t('messages.steam_not_found'));
      return;
    }
    let options: Record<string, unknown> = {
      workshop_id: wallpaper.id, steamapps_path: steamapps,
      scene_pkg_path: joinPath(wallpaper.path, 'scene.pkg'), overwrite: false
    };
    let output: string;
    while (true) {
      try {
        output = await call('import_to_wallpaper_editor', { options });
        break;
      } catch (error) {
        const conflict = String(error);
        if (!conflict.startsWith('PROJECT_EXISTS:')) throw error;
        const [path, version = ''] = conflict.slice('PROJECT_EXISTS:'.length).split('\n');
        const choice = await new Promise<ConflictChoice>(choose => {
          importConflict.value = { path, canReplace: Boolean(version), choose };
        });
        importConflict.value = undefined;
        if (choice === 'cancel') { finishTask(task, 'cancelled'); return; }
        options = {
          ...options,
          overwrite: choice === 'replace',
          save_copy: choice === 'copy',
          replace_target: choice === 'replace' ? path : undefined,
          replace_version: choice === 'replace' && version ? version : undefined
        };
      }
    }
    await notify(t('messages.import_success') + '\n' + output);
    finishTask(task, 'success', t('messages.import_success'), output);
    if (settings['auto-open-import-folder']) await openFolder(output, 3000);
  } catch (error) {
    finishTask(task, 'error', String(error));
    await notify(t('messages.import_failed') + '\n' + error);
  } finally {
    importing.value = false;
  }
}

export async function openWorkshop(wallpaper: Wallpaper) {
  if (!isDesktop()) return notify(t('messages.desktop_only'));
  if (!wallpaper.path) return notify(t('messages.no_wallpaper_selected'));
  const id = wallpaper.workshopId;
  if (!id || !/^\d+$/.test(id)) return notify(t('messages.no_workshop_url'));
  try {
    await call('open_shell', { path: 'steam://url/CommunityFilePage/' + id });
  } catch (error) {
    await notify(t('messages.open_workshop_failed', { error: String(error) }));
  }
}

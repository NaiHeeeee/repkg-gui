import { ref, shallowRef } from 'vue';
import { t } from '../i18n';
import { call, isDesktop } from './desktop';
import type { ExtractionRecovery, ExtractionResult } from './desktop';
import { notify } from './notifications';
import { saveSetting, settings } from './settings';
import type { Wallpaper } from './workshop';
import { joinPath, normalizePath, steamappsFromPath } from './workshop';

export interface PackageFile {
  path: string;
  name: string;
  size: number;
}

type ExtractPathKey = 'extract-path' | 'extract-path-manual';
export const extracting = ref(false);
export const manualExtracting = ref(false);
export const importing = ref(false);
type ConflictChoice = 'copy' | 'replace' | 'cancel';
export const importConflict = shallowRef<{ path: string; canReplace: boolean; choose: (choice: ConflictChoice) => void }>();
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
const extractOptions = () => ({
  only_images: settings['only-images'],
  filter_mode: settings['extract-filter-mode'],
  filter_exts: settings['extract-filter-exts'],
  keep_raw_tex: settings['keep-raw-tex'],
  write_tex_json: settings['write-tex-json'],
  copy_project: settings['copy-project-files'],
  use_project_name: settings['use-project-name'],
  no_tex_convert: settings['no-tex-convert'],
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
  const home = isDesktop() ? await call('get_home_dir').catch(() => '') : '';
  const path = home ? joinPath(home, 'Desktop', 'RePKG-GUI') : 'C:\\RePKG-GUI';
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

async function openAfterExtraction(path: string | undefined) {
  if (path && settings['auto-open-extract-folder']) await openFolder(path, 3000);
}

export async function extractWallpaper(wallpaper: Wallpaper) {
  if (extracting.value) return;
  if (!isDesktop()) return notify(t('messages.desktop_only'));
  if (!wallpaper.path) return notify(t('messages.no_wallpaper_selected'));
  const path = settings['extract-path'].trim();
  if (!path) return notify(t('messages.set_extract_path_first'));
  extracting.value = true;
  try {
    const extraction = await call('extract_pkg', {
      input: joinPath(wallpaper.path, 'scene.pkg'),
      options: {
        ...extractOptions(), output: normalizePath(path),
        folder_name: settings['create-folder-per-wallpaper'] ? wallpaper.id : null
      }
    });
    const blocked = blockedByRecovery(extraction);
    const retryPath = needsRecovery(extraction) ? path : undefined;
    await result(t(blocked ? 'messages.recovery_no_output' : 'messages.extract_success'), extractionWarnings(extraction, extraction.skippedPaths), retryPath);
    if (!blocked) await openAfterExtraction(extraction.output);
  } catch (error) {
    await result(t('messages.extract_failed', { error: String(error) }));
  } finally {
    extracting.value = false;
  }
}

export async function extractPackages(files: readonly PackageFile[]) {
  if (manualExtracting.value) return;
  if (!files.length) return notify(t('messages.select_pkg_files'));
  const path = settings['extract-path-manual'].trim();
  if (!path) return notify(t('messages.set_extract_path_first'));
  if (!isDesktop()) return notify(t('messages.desktop_only'));

  manualExtracting.value = true;
  try {
    const options = extractOptions();
    const separate = settings['create-folder-per-wallpaper'];
    const usedNames = new Set<string>();
    const outputs = new Set<string>();
    const skippedPaths = new Set<string>();
    let latestRecovery: ExtractionRecovery | undefined;
    let success = 0;
    let blocked = 0;
    let firstError: string | undefined;

    for (const file of files) {
      let folderName = null;
      if (separate) {
        const stem = file.name.replace(/\.(pkg|tex)$/i, '') || file.name;
        folderName = stem;
        for (let suffix = 1; options.overwrite && usedNames.has(folderName.toLowerCase()); suffix++) {
          folderName = stem + '_' + suffix;
        }
        usedNames.add(folderName.toLowerCase());
      }
      try {
        const extraction = await call('extract_pkg', {
          input: file.path, options: { ...options, output: normalizePath(path), folder_name: folderName }
        });
        latestRecovery = extraction;
        extraction.skippedPaths.forEach(path => skippedPaths.add(path));
        if (blockedByRecovery(extraction)) {
          blocked++;
        } else {
          outputs.add(extraction.output);
          success++;
        }
      } catch (error) {
        firstError ??= String(error);
      }
    }

    const summary = [t('messages.extract_complete', { success, error: files.length - success - blocked })];
    if (blocked) summary.push(t('messages.recovery_blocked_packages', { count: blocked }));
    if (firstError) summary.push(t('messages.extract_failed', { error: firstError }));
    const retryPath = latestRecovery && needsRecovery(latestRecovery) ? path : undefined;
    await result(summary.join('\n'), extractionWarnings(latestRecovery, skippedPaths), retryPath);
    await openAfterExtraction(outputs.size > 1 ? path : outputs.values().next().value);
  } finally {
    manualExtracting.value = false;
  }
}

export async function importWallpaper(wallpaper: Wallpaper) {
  if (importing.value) return;
  if (!isDesktop()) return notify(t('messages.desktop_only'));
  if (!wallpaper.path) return notify(t('messages.no_wallpaper_selected'));
  importing.value = true;
  try {
    const candidates = [wallpaper.path, ...settings['workshop-paths'], settings['extract-path']]
      .map(steamappsFromPath).filter((path): path is string => !!path);
    const steamapps = await call('find_wallpaper_engine_steamapps', { candidates });
    if (!steamapps) {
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
        if (choice === 'cancel') return;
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
    if (settings['auto-open-import-folder']) await openFolder(output, 3000);
  } catch (error) {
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

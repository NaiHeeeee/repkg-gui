import { ref } from 'vue';
import { t } from '../i18n';
import { call, isDesktop } from './desktop';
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
export const importing = ref(false);
const result = (message: string) => notify(message, { titleKey: 'messages.extract_result', duration: 3000 });
const extractOptions = () => ({
  only_images: settings['only-images'],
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
  if (path) await saveSetting(key, normalizePath(path));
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
    const output = await call('extract_pkg', {
      input: joinPath(wallpaper.path, 'scene.pkg'),
      options: {
        ...extractOptions(), output: normalizePath(path),
        folder_name: settings['create-folder-per-wallpaper'] ? wallpaper.id : null
      }
    });
    await result(t('messages.extract_success'));
    await openAfterExtraction(output);
  } catch (error) {
    await result(t('messages.extract_failed', { error: String(error) }));
  } finally {
    extracting.value = false;
  }
}

export async function extractPackages(files: readonly PackageFile[]) {
  if (!files.length) return notify(t('messages.select_pkg_files'));
  const path = settings['extract-path-manual'].trim();
  if (!path) return notify(t('messages.set_extract_path_first'));
  if (!isDesktop()) return notify(t('messages.desktop_only'));

  const options = extractOptions();
  const separate = settings['create-folder-per-wallpaper'];
  const usedNames = new Set<string>();
  const outputs = new Set<string>();
  let success = 0;
  let firstError: string | undefined;

  for (const file of files) {
    let folderName = null;
    if (separate) {
      const stem = file.name.replace(/\.pkg$/i, '') || file.name;
      folderName = stem;
      for (let suffix = 1; options.overwrite && usedNames.has(folderName.toLowerCase()); suffix++) {
        folderName = stem + '_' + suffix;
      }
      usedNames.add(folderName.toLowerCase());
    }
    try {
      const output = await call('extract_pkg', {
        input: file.path, options: { ...options, output: path, folder_name: folderName }
      });
      outputs.add(output);
      success++;
    } catch (error) {
      firstError ??= String(error);
    }
  }

  const summary = t('messages.extract_complete', { success, error: files.length - success });
  await result(firstError ? summary + '\n' + t('messages.extract_failed', { error: firstError }) : summary);
  await openAfterExtraction(outputs.size > 1 ? path : outputs.values().next().value);
}

export async function importWallpaper(wallpaper: Wallpaper) {
  if (importing.value) return;
  if (!isDesktop()) return notify(t('messages.desktop_only'));
  if (!wallpaper.path) return notify(t('messages.no_wallpaper_selected'));
  importing.value = true;
  try {
    const candidates = [wallpaper.path, ...settings['workshop-paths'], settings['workshop-path'], settings['extract-path']]
      .map(steamappsFromPath).filter((path): path is string => !!path);
    const steamapps = await call('find_wallpaper_engine_steamapps', { candidates });
    if (!steamapps) {
      await notify(t('messages.steam_not_found'));
      return;
    }
    const options = {
      workshop_id: wallpaper.id, steamapps_path: steamapps,
      scene_pkg_path: joinPath(wallpaper.path, 'scene.pkg'), overwrite: true
    };
    const output = await call('import_to_wallpaper_editor', { options });
    await notify(t('messages.import_success') + '\n' + output);
    if (settings['auto-open-import-folder']) await call('open_folder', { path: output }).catch(() => undefined);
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

import { invoke } from '@tauri-apps/api/core';
import type { InvokeArgs } from '@tauri-apps/api/core';

export { isTauri as isDesktop, convertFileSrc } from '@tauri-apps/api/core';

export interface FileInfo {
  name: string;
  size: number;
  modified: string | null;
  is_dir: boolean;
}

export interface ProjectInfo {
  title?: unknown;
  contentrating?: unknown;
  workshopurl?: unknown;
}

export interface BackgroundFile {
  filePath: string;
  fileName: string;
  fileSize: number;
}

interface WorkshopFolderEntry {
  name: string;
  path: string;
  modified: string | null;
  project: ProjectInfo | null;
}

interface CommandResults {
  read_settings_file: { status: 'missing' } | { status: 'ready'; value: Record<string, unknown> } | { status: 'invalid'; revision: string };
  write_settings_file: void;
  get_home_dir: string;
  select_folder: string | null;
  check_file_exists: boolean;
  discover_workshop_paths: string[];
  read_workshop_directories: { generation: number; folders: WorkshopFolderEntry[] };
  read_workshop_directory: { generation: number; folders: WorkshopFolderEntry[] };
  resolve_workshop_preview: boolean | null;
  get_file_info: FileInfo;
  open_folder: void;
  open_shell: void;
  extract_pkg: string;
  find_wallpaper_engine_steamapps: string | null;
  import_to_wallpaper_editor: string;
  select_background_file: BackgroundFile | null;
  resolve_background_file: string | null;
  refresh_background_webview: boolean;
  get_latest_release_tag: string;
  is_window_maximized: boolean;
  minimize_window: void;
  maximize_window: void;
  unmaximize_window: void;
  close_window: void;
}

export function call<K extends keyof CommandResults>(command: K, args?: InvokeArgs) {
  return invoke<CommandResults[K]>(command, args);
}

export function selectFiles(extensions: string[], multiple = false) {
  return invoke<string | string[] | null>('plugin:dialog|open', {
    options: { multiple, filters: [{ name: extensions.join(', '), extensions }] }
  });
}


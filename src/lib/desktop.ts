import { invoke } from '@tauri-apps/api/core';
import type { InvokeArgs } from '@tauri-apps/api/core';

export { isTauri as isDesktop, convertFileSrc } from '@tauri-apps/api/core';

interface FileInfo {
  size: number;
  is_dir: boolean;
}

export interface ExtractFileEntry {
  name: string;
  path: string;
  size: number;
}

interface ProjectInfo {
  title?: unknown;
  contentrating?: unknown;
  type?: unknown;
  tags?: unknown;
  author?: string | null;
  category?: string | null;
  description?: string | null;
  file?: string | null;
  version?: string | null;
}

export interface BackgroundCandidate {
  kind?: 'scene' | 'image' | 'video' | 'web';
  source?: BackgroundFile;
  version?: string;
  name: string;
  extension: string;
  width: number;
  height: number;
  size: number;
  thumbnail: number[];
}

export interface BackgroundFile {
  filePath: string;
  fileName: string;
  fileSize: number;
}

interface WorkshopFolderEntry {
  key: string;
  name: string;
  path: string;
  workshopId: string | null;
  modified: string | null;
  project: ProjectInfo | null;
  pkgSize?: number | null;
  sizeBytes?: number | null;
}

export interface WorkshopPathError {
  path: string;
  message: string;
}

interface WorkshopListing {
  myProjectPaths?: string[];
  generation: number;
  folders: WorkshopFolderEntry[];
  errors: WorkshopPathError[];
}

export interface ExtractionRecovery {
  recoveryConflicts: { target: string; backup: string | null; message: string }[];
  cleanupWarnings: string[];
  unreadableLogs: { path: string; message: string; blockedPaths: string[] | null }[];
}

export interface ExtractionResult extends ExtractionRecovery {
  output: string;
  skippedPaths: string[];
  publishedFiles: number;
}

export interface LatestReleaseInfo {
  tag: string;
  version: string;
  releaseUrl: string;
  platform: string;
  assetName: string | null;
  assetSize: number | null;
  downloadUrl: string | null;
  sha256: string | null;
  checksumFetchFailed: boolean;
  releaseNotes: string;
  distributionKind: 'installer' | 'portable' | 'other';
  inAppSupported: boolean;
}

export interface UpdateDownloadProgress {
  downloadId: string;
  downloaded: number;
  total: number | null;
  percent: number | null;
  stage: 'downloading' | 'verifying';
}

export interface ExtractProgressEvent {
  jobId: string;
  current: number;
  total: number;
  entryPath: string;
  stage: 'extracting' | 'publishing';
}

export interface ExtractedWallpaper {
  name: string;
  sourcePath: string;
  outputPath: string;
  extractedAt: string;
  pkgSize?: number | null;
  sizeBytes?: number | null;
}
export type ExtractedIndex = Record<string, ExtractedWallpaper>;

interface CommandResults {
  read_extracted_index: ExtractedIndex;
  record_extracted_wallpaper: ExtractedIndex;
  read_settings_file: { status: 'missing' } | { status: 'ready'; value: Record<string, unknown> }
    | { status: 'invalid'; revision: string } | { status: 'migration_blocked'; path: string; message: string };
  write_settings_file: void;
  get_home_dir: string;
  select_folder: string | null;
  check_file_exists: boolean;
  discover_workshop_paths: string[];
  resolve_workshop_author: string | null;
  read_workshop_directories: WorkshopListing;
  resolve_workshop_preview: boolean | null;
  get_file_info: FileInfo;
  collect_extract_files: ExtractFileEntry[];
  list_resources: { version: string; entries: { path: string; size: number; kind: string }[] };
  open_resource_media: boolean;
  close_resource_media: void;
  preview_resource: ArrayBuffer | number[];
  open_tex_preview: boolean;
  close_tex_preview: void;
  render_extract_preview: ArrayBuffer | number[];
  open_folder: void;
  open_shell: void;
  open_release_notes_link: void;
  extract_pkg: ExtractionResult;
  cancel_extraction: void;
  set_extraction_taskbar_progress: void;
  retry_extract_recovery: ExtractionRecovery;
  find_wallpaper_engine_steamapps: string | null;
  import_to_wallpaper_editor: string;
  open_dynamic_scene: Record<string, unknown> | null;
  close_dynamic_scene: void;
  collect_pack_media: { path: string; size: number }[];
  inspect_pack_directory: { fileCount: number; totalBytes: number; hasSceneJson: boolean; hasProjectJson: boolean };
  verify_package: { magic: string; entries: number; bytes: number; sha256: string };
  analyze_package: {
    magic: string;
    totalEntries: number;
    totalBytes: number;
    hasSceneJson: boolean;
    sizeByKind: { kind: string; count: number; bytes: number }[];
    largestEntries: { index: number; path: string; kind: string; size: number }[];
    textures: {
      index: number;
      path: string;
      size: number;
      width: number;
      height: number;
      textureWidth: number;
      textureHeight: number;
      format: string;
      isGif: boolean;
      isVideo: boolean;
      mipmapCount: number;
    }[];
    dependencies: { source: string; target: string; resolved: boolean; targetIndex: number | null }[];
    unusedEntries: { index: number; path: string; kind: string; size: number }[];
    unusedBytes: number;
  };
  pack_tex_files: { completed: number; skipped: number; errors: string[]; cancelled: boolean; inputBytes: number; outputBytes: number };
  pack_package_directory: { magic: string; entries: number; payload_bytes: number; output_bytes: number; verified: boolean };
  repack_package: { magic: string; entries: number; payload_bytes: number; output_bytes: number; verified: boolean };
  cancel_pack: void;
  open_web_background: string;
  close_web_background: void;
  inspect_background: BackgroundCandidate[];
  cache_wallpaper_background: BackgroundFile;
  cache_resource_background: BackgroundFile;
  select_background_file: BackgroundFile | null;
  resolve_background_file: string | null;
  get_system_theme_dark: boolean | null;
  set_window_backdrop: 'unsupported' | 'solid' | 'active';
  refresh_background_webview: boolean;
  has_active_tasks: boolean;
  check_latest_release: LatestReleaseInfo | null;
  download_update_package: string;
  cancel_update_download: void;
  install_downloaded_update: void;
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

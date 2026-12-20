import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { createServer } from 'vite';

test('an offline configured library can be retried and legacy settings import only selected fields', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const path = 'X:\\steamapps\\workshop\\content\\431960';
  let offline = true;
  const writes = [];
  const calls = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    calls.push(command);
    if (command === 'read_settings_file') return { status: 'missing' };
    if (command === 'discover_workshop_paths') return [];
    if (command === 'read_workshop_directories') {
      assert.deepEqual(args.paths, [path]);
      return { generation: 1, folders: [], errors: offline ? [{ path, message: 'offline' }] : [] };
    }
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const workshop = await server.ssrLoadModule('/lib/workshop.ts');
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    const customLibrary = 'X:\\steamapps\\common\\wallpaper_engine\\projects\\myprojects';
    assert.equal(await workshop.completeWorkshopPath(customLibrary), customLibrary);
    await workshop.loadWallpapers();
    assert.equal(workshop.status.value, 'ready');
    assert.deepEqual(workshop.wallpapers.value, []);
    assert.equal(workshop.loadError.value, '');
    assert.deepEqual(calls.splice(0), ['read_settings_file', 'discover_workshop_paths']);
    settings.settings['workshop-paths'] = [path];
    await workshop.loadWallpapers();
    assert.equal(workshop.status.value, 'error');
    assert.deepEqual(workshop.scanErrors.value, [{ path, message: 'offline' }]);
    assert.deepEqual(calls.splice(0), ['read_workshop_directories', 'discover_workshop_paths']);
    offline = false;
    await workshop.loadWallpapers();
    assert.equal(workshop.status.value, 'ready');
    assert.equal(workshop.loadError.value, '');
    assert.deepEqual(workshop.scanErrors.value, []);
    const legacy = new File(['{"theme":"claude-dark"}'], 'settings.json');
    assert.equal(await settings.importLegacySettings(legacy), true);
    assert.deepEqual(writes, [{ theme: 'dark' }]);
    assert.deepEqual(settings.settings['workshop-paths'], [path]);
    assert.equal(settings.backgroundImported.value, 0);
    const clearBackground = new File(['{"custom-background":null}'], 'settings.json');
    assert.equal(await settings.importLegacySettings(clearBackground), true);
    assert.equal(settings.backgroundImported.value, 1);

    // Malformed fields must be rejected without resetting valid settings or writing to disk.
    const writesBeforeInvalid = writes.length;
    for (const [payload, expectedField] of [
      ['{"theme":123}', 'theme'],
      ['{"workshop-paths":true}', 'workshop-paths'],
      ['{"workshop-paths":[123]}', 'workshop-paths'],
      ['{"workshop-path":123}', 'workshop-path'],
      ['{"workshop-path":null,"workshop-paths":[]}', 'workshop-path'],
      ['{"custom-background":"invalid"}', 'custom-background'],
    ]) {
      await assert.rejects(
        settings.importLegacySettings(new File([payload], 'settings.json')),
        error => error instanceof Error && error.message.includes(expectedField),
      );
    }
    assert.equal(writes.length, writesBeforeInvalid);
    assert.equal(settings.settings.theme, 'dark');
    assert.deepEqual(settings.settings['workshop-paths'], [path]);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('a partial workshop scan keeps available results or discovers a replacement for an empty library', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const offlinePath = 'X:\\steamapps\\workshop\\content\\431960';
  const availablePath = 'Y:\\SteamLibrary\\steamapps\\workshop\\content\\431960';
  const fallbackPath = 'D:\\SteamLibrary\\steamapps\\workshop\\content\\431960';
  const configured = [availablePath, offlinePath];
  const offline = { path: offlinePath, message: 'offline' };
  let populated = true;
  let discoveries = 0;
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') return { status: 'ready', value: { 'workshop-paths': configured } };
    if (command === 'discover_workshop_paths') {
      discoveries++;
      return [offlinePath.toUpperCase(), fallbackPath];
    }
    if (command === 'read_workshop_directories') {
      if (args.paths.includes(offlinePath)) {
        assert.deepEqual(args.paths, configured);
        return {
          generation: 1,
          folders: populated ? [{ key: 'workshop:12', name: '12', path: availablePath + '\\12', workshopId: '12', modified: null, project: { title: 'Available' } }] : [],
          errors: [offline],
        };
      }
      assert.deepEqual(args.paths, [fallbackPath]);
      return {
        generation: 2,
        folders: [{ key: 'workshop:42', name: '42', path: fallbackPath + '\\42', workshopId: '42', modified: null, project: { title: 'Fallback' } }],
        errors: [],
      };
    }
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const workshop = await server.ssrLoadModule('/lib/workshop.ts');
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    await workshop.loadWallpapers();
    assert.equal(workshop.status.value, 'ready');
    assert.equal(workshop.wallpapers.value[0].name, 'Available');
    assert.deepEqual(workshop.scanErrors.value, [offline]);
    assert.equal(discoveries, 0);
    populated = false;
    await workshop.loadWallpapers();
    assert.equal(workshop.status.value, 'ready');
    assert.equal(workshop.wallpapers.value.length, 1);
    assert.equal(workshop.wallpapers.value[0].name, 'Fallback');
    assert.equal(workshop.wallpapers.value[0].previewKey, '2-0');
    assert.deepEqual(workshop.scanErrors.value, [offline]);
    assert.equal(discoveries, 1);
    assert.deepEqual(settings.settings['workshop-paths'], configured);
    assert.deepEqual(writes, []);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('in-flight scan does not overwrite workshop paths imported via legacy settings', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const initialRoot = 'C:\\OldSteam';
  const completedOld = 'C:\\OldSteam\\steamapps\\workshop\\content\\431960';
  const importedNew = 'D:\\NewSteam\\steamapps\\workshop\\content\\431960';
  const writes = [];
  let releaseOldScan;
  const oldScanGate = new Promise(resolve => { releaseOldScan = resolve; });
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke: async (command, args) => {
    if (command === 'read_settings_file') return { status: 'ready', value: { 'workshop-paths': [initialRoot] } };
    if (command === 'check_file_exists') return args.path === completedOld;
    if (command === 'read_workshop_directories') {
      await oldScanGate;
      return { generation: 1, folders: [], errors: [] };
    }
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const workshop = await server.ssrLoadModule('/lib/workshop.ts');
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    const scanPromise = workshop.loadWallpapers();
    await new Promise(resolve => setTimeout(resolve, 20));
    const importPromise = settings.importLegacySettings(new File([JSON.stringify({ 'workshop-paths': [importedNew] })], 'settings.json'));
    releaseOldScan();
    await Promise.all([scanPromise, importPromise]);
    await settings.flushSettings();
    assert.deepEqual(settings.settings['workshop-paths'], [importedNew]);
    assert.deepEqual(writes, [{ 'workshop-paths': [importedNew] }]);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('blocked settings migration can be retried before choosing a new configuration', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const reads = [];
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') {
      reads.push(args?.useNewSettings ?? false);
      return args?.useNewSettings
        ? { status: 'ready', value: {} }
        : { status: 'migration_blocked', path: 'C:\\old\\settings.json', message: 'file in use' };
    }
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    const loading = settings.initializeSettings();
    await new Promise(setImmediate);
    assert.equal(settings.legacyMigrationPrompt.value?.path, 'C:\\old\\settings.json');
    settings.legacyMigrationPrompt.value.choose('retry');
    await new Promise(setImmediate);
    settings.legacyMigrationPrompt.value.choose('new');
    assert.equal(await loading, true);
    assert.equal(settings.legacyMigrationPrompt.value, undefined);
    assert.deepEqual(reads, [false, false, true]);
    assert.equal(await settings.saveSetting('theme', 'light'), true);
    assert.deepEqual(writes, [{ theme: 'light' }]);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('committed extraction shows recovery warnings and can retry without re-extracting', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const calls = [];
  const output = 'C:\\extracted';
  const backup = 'C:\\extracted\\.repkg-backup-fixture\\item-0';
  const log = 'C:\\private\\fixture.jsonl';
  let unknownScope = false;
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'set_extraction_taskbar_progress' || command.startsWith('plugin:event|')) return null;
    calls.push([command, args]);
    if (command === 'extract_pkg') {
      if (unknownScope) {
        return {
          output, publishedFiles: 0, skippedPaths: [], cleanupWarnings: [], recoveryConflicts: [],
          unreadableLogs: [{ path: log, message: 'file is locked', blockedPaths: null }],
        };
      }
      return {
        output, publishedFiles: 1, skippedPaths: [output + '\\asset.png'],
        cleanupWarnings: ['backup is in use'],
        recoveryConflicts: [{ target: output + '\\asset.png', backup, message: 'file changed' }],
        unreadableLogs: [],
      };
    }
    if (command === 'retry_extract_recovery') return { recoveryConflicts: [], cleanupWarnings: [], unreadableLogs: [] };
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const { setLanguage } = await server.ssrLoadModule('/i18n/index.ts');
    const { settings } = await server.ssrLoadModule('/lib/settings.ts');
    const { notification } = await server.ssrLoadModule('/lib/notifications.ts');
    const { extractionCard, extractWallpaper, retryExtractionCardRecovery } = await server.ssrLoadModule('/lib/extraction.ts');
    setLanguage('en-US');
    settings['extract-path'] = output;
    await extractWallpaper({ id: '42', path: 'C:\\workshop\\42' });
    const card = extractionCard.value;
    assert.equal(card.kind, 'done');
    assert.equal(card.tone, 'warning');
    assert.match(card.summary, /^Extraction completed/);
    assert.ok(card.details.includes(backup));
    assert.ok(card.details.includes('backup is in use'));
    assert.equal(card.recoveryPath, output);
    retryExtractionCardRecovery();
    await new Promise(setImmediate);
    assert.equal(notification.value.message, 'Recovery check complete.');
    notification.value.finish();
    assert.deepEqual(calls.map(([command]) => command), ['extract_pkg', 'retry_extract_recovery']);
    assert.deepEqual(calls[1][1], { path: output });

    unknownScope = true;
    await extractWallpaper({ id: '42', path: 'C:\\workshop\\42' });
    const blockedCard = extractionCard.value;
    assert.equal(blockedCard.kind, 'done');
    assert.equal(blockedCard.tone, 'warning');
    assert.match(blockedCard.summary, /prevented any files from being written/);
    assert.match(blockedCard.details, /no files were written/);
    assert.ok(blockedCard.details.includes(log));
    assert.equal(blockedCard.recoveryPath, output);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('batch extraction keeps skipped files and shows only the latest returned recovery state', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const output = 'C:\\extracted';
  const skipped = output + '\\skipped.png';
  const oldLog = 'C:\\private\\resolved.jsonl';
  const oldBackup = output + '\\old-backup';
  let extracts = 0;
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'set_extraction_taskbar_progress' || command.startsWith('plugin:event|')) return null;
    assert.equal(command, 'extract_pkg');
    assert.equal(args.options.output, output);
    extracts++;
    if (extracts === 1) {
      return {
        output, publishedFiles: 1, skippedPaths: [skipped],
        recoveryConflicts: [{ target: skipped, backup: oldBackup, message: 'old conflict' }],
        cleanupWarnings: ['old cleanup warning'],
        unreadableLogs: [{ path: oldLog, message: 'old read error', blockedPaths: [skipped] }],
      };
    }
    if (extracts === 2) {
      return { output, publishedFiles: 1, skippedPaths: [], recoveryConflicts: [], cleanupWarnings: [], unreadableLogs: [] };
    }
    throw new Error('third package failed');
  } } };
  try {
    const { setLanguage } = await server.ssrLoadModule('/i18n/index.ts');
    const { settings } = await server.ssrLoadModule('/lib/settings.ts');
    const { extractionCard, extractPackages } = await server.ssrLoadModule('/lib/extraction.ts');
    setLanguage('en-US');
    settings['extract-path-manual'] = output;
    await extractPackages(['first.pkg', 'second.pkg', 'third.pkg']
      .map(name => ({ name, path: name, size: 1 })));
    assert.equal(extracts, 3);
    const card = extractionCard.value;
    assert.equal(card.kind, 'done');
    assert.equal(card.tone, 'error');
    assert.ok(card.details.includes(skipped));
    assert.ok(card.details.includes('third package failed'));
    assert.ok(!card.details.includes(oldBackup));
    assert.ok(!card.details.includes(oldLog));
    assert.ok(!card.details.includes('old cleanup warning'));
    assert.equal(card.recoveryPath, undefined);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('batch extraction strips .mpkg extension and deduplicates colliding folder names', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const output = 'C:\\extracted';
  const calls = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'set_extraction_taskbar_progress' || command.startsWith('plugin:event|')) return null;
    assert.equal(command, 'extract_pkg');
    calls.push({ input: args.input, folderName: args.options.folder_name });
    return { output: output + '\\' + args.options.folder_name, publishedFiles: 1, skippedPaths: [], recoveryConflicts: [], cleanupWarnings: [], unreadableLogs: [] };
  } } };
  try {
    const { settings } = await server.ssrLoadModule('/lib/settings.ts');
    const { extractionCard, extractPackages } = await server.ssrLoadModule('/lib/extraction.ts');
    settings['extract-path-manual'] = output;
    settings['create-folder-per-wallpaper'] = true;
    settings['overwrite-files'] = true;
    await extractPackages([
      { name: 'mobile.mpkg', path: 'D:\\a\\mobile.mpkg', size: 10 },
      { name: 'scene.pkg', path: 'D:\\b\\scene.pkg', size: 20 },
      { name: 'scene.MPKG', path: 'D:\\c\\scene.MPKG', size: 30 },
      { name: 'icon.tex', path: 'D:\\d\\icon.tex', size: 40 },
    ]);
    assert.equal(extractionCard.value.kind, 'done');
    assert.equal(extractionCard.value.tone, 'success');
    assert.deepEqual(calls, [
      { input: 'D:\\a\\mobile.mpkg', folderName: 'mobile' },
      { input: 'D:\\b\\scene.pkg', folderName: 'scene' },
      { input: 'D:\\c\\scene.MPKG', folderName: 'scene_1' },
      { input: 'D:\\d\\icon.tex', folderName: 'icon' },
    ]);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('flushSettings retries pending edits after a failed save and reports retry outcome', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  let shouldFail = true;
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') return { status: 'missing' };
    if (command === 'write_settings_file') {
      if (shouldFail) throw new Error('disk busy');
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await settings.saveSetting('theme', 'dark'), false);
    assert.equal(writes.length, 0);
    assert.equal(await settings.flushSettings(), false);
    shouldFail = false;
    assert.equal(await settings.flushSettings(), true);
    assert.deepEqual(writes, [{ theme: 'dark' }]);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('flushSettings serializes close retry with newer saveSetting writes', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  let failFirst = true;
  let releaseRetryWrite;
  const retryGate = new Promise(resolve => { releaseRetryWrite = resolve; });
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke: async (command, args) => {
    if (command === 'read_settings_file') return { status: 'missing' };
    if (command === 'write_settings_file') {
      if (failFirst) {
        failFirst = false;
        throw new Error('temporary error');
      }
      if (args.changes.theme === 'light') await retryGate;
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await settings.saveSetting('theme', 'light'), false);
    const flushPromise = settings.flushSettings();
    await new Promise(resolve => setTimeout(resolve, 10));
    const newerSave = settings.saveSetting('theme', 'dark');
    releaseRetryWrite();
    const [flushed, saved] = await Promise.all([flushPromise, newerSave]);
    assert.equal(flushed, true);
    assert.equal(saved, true);
    assert.deepEqual(writes, [{ theme: 'light' }, { theme: 'dark' }]);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('mid-session settings corruption triggers re-reading revision and recovery', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  let corrupted = false;
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') {
      return corrupted
        ? { status: 'invalid', revision: 'rev-mid-session' }
        : { status: 'ready', value: { theme: 'light' } };
    }
    if (command === 'write_settings_file') {
      if (corrupted && !args.revision) throw new Error('SETTINGS_CORRUPT:rev-mid-session');
      writes.push({ revision: args.revision, changes: args.changes });
      corrupted = false;
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await settings.initializeSettings(), true);
    corrupted = true;
    assert.equal(await settings.saveSetting('theme', 'dark'), true);
    assert.equal(writes.length, 1);
    assert.equal(writes[0].revision, 'rev-mid-session');
    assert.equal(Object.hasOwn(writes[0].changes, 'workshop-path'), false);
    assert.equal(writes[0].changes.theme, 'dark');
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('saveBackgroundPreference sends only modified fields without clobbering sibling preference', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') {
      return {
        status: 'ready',
        value: { 'custom-background': { enabled: false, opacity: 0.3, url: 'https://example.com/a.jpg', type: 'image', isLocalFile: false, fileName: null, fileSize: null, fileType: null, filePath: null } },
      };
    }
    if (command === 'write_settings_file') {
      writes.push({ changes: args.changes, backgroundPreferencesOnly: args.backgroundPreferencesOnly });
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await settings.initializeSettings(), true);
    assert.equal(await settings.saveBackgroundPreference({ opacity: 0.75 }), true);
    assert.deepEqual(writes[0], {
      changes: { 'custom-background': { opacity: 0.75 } },
      backgroundPreferencesOnly: true,
    });
    assert.equal(settings.settings['custom-background']?.enabled, false);
    assert.equal(settings.settings['custom-background']?.opacity, 0.75);
    assert.equal(await settings.saveBackgroundPreference({ soundEnabled: true, volume: 0.35 }), true);
    assert.deepEqual(writes[1], {
      changes: { 'custom-background': { soundEnabled: true, volume: 0.35 } },
      backgroundPreferencesOnly: true,
    });
    assert.equal(settings.settings['custom-background']?.opacity, 0.75);
    assert.equal(settings.settings['custom-background']?.url, 'https://example.com/a.jpg');
    assert.equal(settings.settings['custom-background']?.volume, 0.35);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('recovery uses full imported background instead of reapplying an older opacity patch', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const writes = [];
  let corrupted = true;
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') {
      return corrupted
        ? { status: 'invalid', revision: 'rev-corrupt' }
        : { status: 'ready', value: {} };
    }
    if (command === 'write_settings_file') {
      writes.push({ revision: args.revision, changes: args.changes });
      corrupted = false;
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    await settings.initializeSettings();
    const prefPromise = settings.saveBackgroundPreference({ opacity: 0.8 });
    const imported = new File([JSON.stringify({
      'custom-background': {
        enabled: true, opacity: 0.2, url: 'https://example.com/new.jpg', type: 'image',
        isLocalFile: false, fileName: null, fileSize: null, fileType: null, filePath: null,
      },
    })], 'settings.json');
    const [prefOk, importOk] = await Promise.all([prefPromise, settings.importLegacySettings(imported)]);
    assert.equal(prefOk, true);
    assert.equal(importOk, true);
    assert.equal(writes.length, 1);
    assert.equal(writes[0].revision, 'rev-corrupt');
    assert.equal(writes[0].changes['custom-background'].opacity, 0.2);
    assert.equal(writes[0].changes['custom-background'].url, 'https://example.com/new.jpg');
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('concurrent background preference patch during failed background replacement survives retry', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  let failFirst = true;
  let releaseFirstWrite;
  const firstWriteGate = new Promise(resolve => { releaseFirstWrite = resolve; });
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke: async (command, args) => {
    if (command === 'read_settings_file') return { status: 'missing' };
    if (command === 'write_settings_file') {
      if (failFirst) {
        failFirst = false;
        await firstWriteGate;
        throw new Error('disk busy');
      }
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    await settings.initializeSettings();
    const bgReplacement = {
      enabled: true, opacity: 0.3, url: 'https://example.com/bg.jpg', type: 'image',
      isLocalFile: false, fileName: null, fileSize: null, fileType: null, filePath: null,
    };
    const savePromise = settings.saveSetting('custom-background', bgReplacement);
    await new Promise(resolve => setTimeout(resolve, 280));
    const concurrentPref = settings.saveBackgroundPreference({ opacity: 0.77 });
    releaseFirstWrite();
    const [firstSaved, prefSaved] = await Promise.all([savePromise, concurrentPref]);
    assert.equal(firstSaved, false);
    if (!prefSaved) {
      assert.equal(await settings.flushSettings(), true);
    }
    assert.equal(writes.length, 1);
    assert.equal(writes[0]['custom-background'].url, 'https://example.com/bg.jpg');
    assert.equal(writes[0]['custom-background'].opacity, 0.77);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('adjusting opacity after clearing background to null persists the new opacity', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') {
      return {
        status: 'ready',
        value: {
          'custom-background': {
            enabled: true, opacity: 0.4, url: 'https://example.com/a.jpg', type: 'image',
            isLocalFile: false, fileName: null, fileSize: null, fileType: null, filePath: null,
          },
        },
      };
    }
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    await settings.initializeSettings();
    const clearFile = new File(['{"custom-background":null}'], 'settings.json');
    const clearPromise = settings.importLegacySettings(clearFile);
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(settings.settings['custom-background'], null);
    assert.equal(settings.backgroundImported.value, 1);
    assert.equal(writes.length, 0);
    const opacityPromise = settings.saveBackgroundPreference({ opacity: 0.65 });
    const [cleared, adjusted] = await Promise.all([clearPromise, opacityPromise]);
    assert.equal(cleared, true);
    assert.equal(adjusted, true);
    assert.equal(settings.settings['custom-background']?.opacity, 0.65);
    assert.equal(writes.length, 1);
    assert.equal(writes[0]['custom-background'].opacity, 0.65);
    assert.equal(writes[0]['custom-background'].enabled, false);
    assert.equal(writes[0]['custom-background'].url, null);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('newer opacity adjustment queued during settings recovery is preserved in UI and on disk', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  let reads = 0;
  let releaseSecondRead;
  const secondReadGate = new Promise(resolve => { releaseSecondRead = resolve; });
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke: async (command, args) => {
    if (command === 'read_settings_file') {
      reads++;
      if (reads === 1) throw new Error('temporary read failure');
      await secondReadGate;
      return {
        status: 'ready',
        value: {
          'custom-background': {
            enabled: true, opacity: 0.3, url: 'https://example.com/a.jpg', type: 'image',
            isLocalFile: false, fileName: null, fileSize: null, fileType: null, filePath: null,
          },
        },
      };
    }
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settings = await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await settings.initializeSettings(), false);
    const firstSave = settings.saveBackgroundPreference({ opacity: 0.5 });
    await new Promise(resolve => setTimeout(resolve, 280));
    const secondSave = settings.saveBackgroundPreference({ opacity: 0.8 });
    releaseSecondRead();
    const [ok1, ok2] = await Promise.all([firstSave, secondSave]);
    assert.equal(ok1, true);
    assert.equal(ok2, true);
    assert.equal(settings.settings['custom-background']?.opacity, 0.8);
    assert.equal(writes.at(-1)['custom-background'].opacity, 0.8);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('version-manager stages all release versions and preserves dependency versions', async () => {
  const { updateAllVersions } = await import('../scripts/version-manager.js');
  const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'repkg-ver-stage-'));
  const prevCwd = process.cwd();
  try {
    const dependency = '[[package]]\nname = "dependency"\nversion = "0.9.0"\n';
    const gradleBefore = 'android {\n    defaultConfig {\n        versionCode = 2\n        versionName = "0.9.0"\n    }\n}\n';
    const gradleAfter = 'android {\n    defaultConfig {\n        versionCode = 3\n        versionName = "0.9.1"\n    }\n}\n';
    const files = [
      ['package.json', '', '{"version": "0.9.0"}\n'],
      ['src-tauri/tauri.conf.json', '', '{"version": "0.9.0"}\n'],
      ['src-tauri/Cargo.toml', '', '[package]\nversion = "0.9.0"\n'],
      ['src-tauri/Cargo.lock', dependency + '\n', '[[package]]\nname = "repkg-gui"\nversion = "0.9.0"\n'],
      ['installer/src-tauri/tauri.conf.json', '', '{"version": "0.9.0"}\n'],
      ['installer/src-tauri/Cargo.toml', '', '[package]\nversion = "0.9.0"\n'],
      ['installer/src-tauri/Cargo.lock', dependency + '\n', '[[package]]\r\nname = "repkg-gui-installer"\r\nversion = "0.9.0"\r\n'],
      ['android/app/build.gradle.kts', '', gradleBefore],
    ];
    for (const [file, prefix, versionEntry] of files) {
      const fixture = path.join(tempRoot, file);
      fs.mkdirSync(path.dirname(fixture), { recursive: true });
      fs.writeFileSync(fixture, prefix + versionEntry);
    }

    process.chdir(tempRoot);
    const failingIo = {
      writeFileSync: (p, data, enc) => {
        if (p.startsWith('installer/src-tauri/Cargo.lock.ver-tmp-')) {
          fs.writeFileSync(p, String(data).slice(0, 12), enc);
          throw new Error('simulated ENOSPC during staged write');
        }
        fs.writeFileSync(p, data, enc);
      },
    };

    await assert.rejects(() => updateAllVersions('0.9.1', { ...fs, ...failingIo }), /ENOSPC/);
    for (const [file, prefix, versionEntry] of files) {
      assert.equal(fs.readFileSync(file, 'utf8'), prefix + versionEntry, file);
      assert.equal(fs.readdirSync(path.dirname(file)).some(name => name.includes('.ver-tmp-')), false);
    }

    await updateAllVersions('0.9.1');
    for (const [file, prefix, versionEntry] of files) {
      const expected = file === 'android/app/build.gradle.kts'
        ? gradleAfter
        : prefix + versionEntry.replace('0.9.0', '0.9.1');
      assert.equal(fs.readFileSync(file, 'utf8'), expected, file);
    }

    // Scoped android-only bump leaves desktop versions untouched and increments versionCode again
    await updateAllVersions('0.9.2', fs, { scope: 'android' });
    assert.equal(fs.readFileSync('package.json', 'utf8'), '{"version": "0.9.1"}\n');
    assert.equal(
      fs.readFileSync('android/app/build.gradle.kts', 'utf8'),
      'android {\n    defaultConfig {\n        versionCode = 4\n        versionName = "0.9.2"\n    }\n}\n'
    );
  } finally {
    process.chdir(prevCwd);
    fs.rmSync(tempRoot, { recursive: true, force: true });
  }
});

test('version-manager exits non-zero and leaves all files unchanged when any version file is missing', () => {
  const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'repkg-ver-'));
  try {
    const pkgPath = path.join(tempRoot, 'package.json');
    const tauriDir = path.join(tempRoot, 'src-tauri');
    const tauriConfPath = path.join(tauriDir, 'tauri.conf.json');
    fs.mkdirSync(tauriDir, { recursive: true });
    const pkgOriginal = JSON.stringify({ name: 'repkg-gui', version: '0.9.0' }, null, 2);
    const tauriOriginal = JSON.stringify({ productName: 'repkg-gui', version: '0.9.0' }, null, 2);
    fs.writeFileSync(pkgPath, pkgOriginal, 'utf8');
    fs.writeFileSync(tauriConfPath, tauriOriginal, 'utf8');

    const scriptPath = path.resolve('scripts/version-manager.js');
    const result = spawnSync(process.execPath, [scriptPath, '--build'], {
      cwd: tempRoot,
      input: '0.9.1\n',
      encoding: 'utf8',
    });

    assert.notEqual(result.status, 0);
    assert.equal(fs.readFileSync(pkgPath, 'utf8'), pkgOriginal);
    assert.equal(fs.readFileSync(tauriConfPath, 'utf8'), tauriOriginal);
  } finally {
    fs.rmSync(tempRoot, { recursive: true, force: true });
  }
});

test('legacy extraction filters migrate and new modes mirror the legacy flag', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') return { status: 'ready', value: { 'only-images': true } };
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const { initializeSettings, importLegacySettings, saveSetting, settings } = await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await initializeSettings(), true);
    assert.equal(settings['extract-filter-mode'], 'media');
    assert.equal(settings['extract-filter-exts'], '');
    assert.equal(settings['keep-raw-tex'], false);
    assert.equal(settings['write-tex-json'], false);
    assert.equal(settings['copy-project-files'], false);
    assert.equal(settings['use-project-name'], false);
    assert.deepEqual(writes, []);

    assert.equal(await saveSetting('extract-filter-mode', 'only_exts'), true);
    assert.deepEqual(writes.at(-1), { 'extract-filter-mode': 'only_exts', 'only-images': false });

    const legacy = new File(['{"only-images":"true"}'], 'settings.json');
    assert.equal(await importLegacySettings(legacy), true);
    assert.deepEqual(writes.at(-1), { 'extract-filter-mode': 'media', 'only-images': true });

    const modern = new File(['{"only-images":true,"extract-filter-mode":"ignore_exts","extract-filter-exts":"png, mp3"}'], 'settings.json');
    assert.equal(await importLegacySettings(modern), true);
    assert.deepEqual(writes.at(-1), {
      'extract-filter-mode': 'ignore_exts', 'extract-filter-exts': 'png, mp3', 'only-images': false,
    });
    assert.equal(settings['extract-filter-mode'], 'ignore_exts');
    assert.equal(settings['only-images'], false);

    const invalid = new File(['{"extract-filter-mode":"unexpected"}'], 'settings.json');
    await assert.rejects(importLegacySettings(invalid), /Invalid setting: extract-filter-mode/);
    assert.equal(writes.length, 3);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});


test('desktop reset replaces all settings after an in-flight preference write', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const home = 'C:\\Users\\Fixture';
  const original = {
    language: 'ja-JP',
    theme: 'dark',
    'glass-effect': true,
    'auto-check-updates': false,
    'auto-open-extract-folder': true,
    'auto-open-import-folder': true,
    'create-folder-per-wallpaper': true,
    'only-images': true,
    'use-project-name': true,
    'extract-filter-mode': 'media',
    'extract-filter-exts': 'png',
    'keep-raw-tex': true,
    'write-tex-json': true,
    'copy-project-files': true,
    'no-tex-convert': true,
    'ignore-dir-structure': true,
    'overwrite-files': true,
    'extract-path': 'C:\\custom-extract',
    'extract-path-manual': 'C:\\custom-manual',
    'workshop-path': 'D:\\old-library',
    'workshop-paths': ['D:\\old-library'],
    'library-sort-by': 'name',
    'library-sort-order': 'asc',
    'custom-background': { enabled: true, opacity: 0.8, url: 'https://example.com/image.png', type: 'image' },
  };
  const disk = { ...original, 'other-version-setting': true };
  const writes = [];
  let finishFirst;
  const firstWrite = new Promise(resolve => { finishFirst = resolve; });
  let started;
  const firstStarted = new Promise(resolve => { started = resolve; });
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') return { status: 'ready', value: disk };
    if (command === 'get_home_dir') return home;
    if (command === 'write_settings_file') {
      writes.push(args);
      if (writes.length === 1) {
        started();
        return firstWrite.then(() => Object.assign(disk['custom-background'], args.changes['custom-background']));
      }
      Object.assign(disk, args.changes);
      if (Array.isArray(disk['workshop-paths'])) delete disk['workshop-path'];
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const settingsModule = await server.ssrLoadModule('/lib/settings.ts');
    const { detectLanguage } = await server.ssrLoadModule('/i18n/index.ts');
    const { initializeSettings, resetSettingsToDefaults, saveBackgroundPreference, settings, backgroundImported, getWorkshopPathRevision } = settingsModule;
    assert.equal(await initializeSettings(), true);
    const revision = getWorkshopPathRevision();
    const previousSave = saveBackgroundPreference({ opacity: 0.7 });
    await firstStarted;
    const resetting = resetSettingsToDefaults();
    finishFirst();
    assert.equal(await previousSave, true);
    assert.equal(await resetting, true);
    const output = home + '\\Desktop\\RePKG-GUI';
    const expected = {
      language: detectLanguage(),
      theme: 'system',
      'glass-effect': false,
      'glass-strength': 'standard',
      'window-backdrop': 'mica',
      'auto-check-updates': true,
      'auto-open-extract-folder': false,
      'auto-open-import-folder': false,
      'create-folder-per-wallpaper': false,
      'only-images': false,
      'use-project-name': false,
      'extract-filter-mode': 'all',
      'extract-filter-exts': '',
      'keep-raw-tex': false,
      'write-tex-json': false,
      'copy-project-files': false,
      'no-tex-convert': false,
      'ignore-dir-structure': false,
      'overwrite-files': false,
      'extract-path': output,
      'extract-path-manual': output,
      'workshop-paths': [],
      'library-sort-by': 'date',
      'library-sort-order': 'desc',
      'custom-background': null,
    };
    assert.equal(writes.length, 2);
    assert.deepEqual(writes[0].changes, { 'custom-background': { opacity: 0.7 } });
    assert.deepEqual(writes[1], { changes: expected, revision: undefined, backgroundPreferencesOnly: false });
    assert.deepEqual({ ...settings }, expected);
    assert.deepEqual(disk, { ...expected, 'other-version-setting': true });
    assert.equal(backgroundImported.value, 1);
    assert.equal(getWorkshopPathRevision(), revision + 1);
  } finally {
    finishFirst();
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('desktop reads a legacy workshop path and imports only the normalized array', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') {
      return { status: 'ready', value: { 'workshop-path': '  D:/old-library/  ' } };
    }
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  const settingsFile = value => new File([JSON.stringify(value)], 'settings.json');

  try {
    const { initializeSettings, importLegacySettings, saveSetting, settings } =
      await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await initializeSettings(), true);
    assert.deepEqual(settings['workshop-paths'], ['D:\\old-library']);
    assert.equal(Object.hasOwn(settings, 'workshop-path'), false);
    assert.deepEqual(writes, []);

    assert.equal(await saveSetting('theme', 'dark'), true);
    assert.equal(await importLegacySettings(settingsFile({ 'workshop-path': ' X:/imported/ ' })), true);
    assert.deepEqual(settings['workshop-paths'], ['X:\\imported']);
    assert.equal(await importLegacySettings(settingsFile({
      'workshop-path': 'D:/stale',
      'workshop-paths': [],
    })), true);
    assert.deepEqual(settings['workshop-paths'], []);
    assert.deepEqual(writes, [{ theme: 'dark' }, { 'workshop-paths': ['X:\\imported'] }, { 'workshop-paths': [] }]);
  } finally {
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('browser migrates a legacy workshop path and rolls back a failed save and cleanup', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const storage = new Map([['repkg-workshop-path', ' D:/old-library/ ']]);
  const before = new Map(storage);
  let failWrite = true;
  let failRemoval = true;
  globalThis.isTauri = false;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = {};
  const localStorageDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      getItem: key => storage.get(key) ?? null,
      setItem(key, value) {
        if (key === 'repkg-workshop-paths' && failWrite) {
          failWrite = false;
          throw new Error('Browser storage unavailable');
        }
        storage.set(key, value);
      },
      removeItem(key) {
        if (key === 'repkg-workshop-path' && failRemoval) {
          failRemoval = false;
          throw new Error('Browser storage unavailable');
        }
        storage.delete(key);
      },
    },
  });
  try {
    const { initializeSettings, saveSetting, settings } = await server.ssrLoadModule('/lib/settings.ts');
    assert.equal(await initializeSettings(), true);
    assert.deepEqual(settings['workshop-paths'], ['D:\\old-library']);
    assert.equal(Object.hasOwn(settings, 'workshop-path'), false);
    assert.deepEqual(storage, before);

    for (const replacement of [['X:/new-library'], []]) {
      assert.equal(await saveSetting('workshop-paths', replacement), false);
      assert.deepEqual(settings['workshop-paths'], ['D:\\old-library']);
      assert.deepEqual(storage, before);
    }
    assert.equal(await saveSetting('workshop-paths', []), true);
    assert.deepEqual(settings['workshop-paths'], []);
    assert.deepEqual(storage, new Map([['repkg-workshop-paths', '[]']]));
  } finally {
    if (localStorageDescriptor) Object.defineProperty(globalThis, 'localStorage', localStorageDescriptor);
    else delete globalThis.localStorage;
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('browser reset writes every default key and restores previous storage after a failed write', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const storage = new Map([
    ['repkg-theme', 'dark'],
    ['repkg-language', 'ja-JP'],
    ['repkg-glass-effect', 'true'],
    ['repkg-workshop-path', 'D:\\old-library'],
    ['repkg-workshop-paths', '[]'],
    ['repkg-only-images', 'true'],
    ['repkg-custom-background', JSON.stringify({ enabled: true, type: 'image', url: 'https://example.com/background.png' })],
    ['unrelated-local-storage', 'keep'],
  ]);
  const before = new Map(storage);
  let failKey = 'repkg-extract-filter-exts';
  globalThis.isTauri = false;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = {};
  const localStorageDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'localStorage');
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      getItem: key => storage.get(key) ?? null,
      setItem(key, value) {
        if (key === failKey) {
          failKey = undefined;
          throw new Error('Browser storage unavailable');
        }
        storage.set(key, value);
      },
      removeItem(key) {
        if (key === failKey) {
          failKey = undefined;
          throw new Error('Browser storage unavailable');
        }
        storage.delete(key);
      },
    },
  });
  try {
    const { initializeSettings, resetSettingsToDefaults, settings, backgroundImported } = await server.ssrLoadModule('/lib/settings.ts');
    const { detectLanguage } = await server.ssrLoadModule('/i18n/index.ts');
    assert.equal(await initializeSettings(), true);
    const beforeSettings = { ...settings };
    assert.deepEqual(beforeSettings['workshop-paths'], []);
    assert.equal(await resetSettingsToDefaults(), false);
    assert.deepEqual(storage, before);
    assert.deepEqual({ ...settings }, beforeSettings);
    assert.equal(backgroundImported.value, 0);

    failKey = 'repkg-workshop-path';
    assert.equal(await resetSettingsToDefaults(), false);
    assert.deepEqual(storage, before);
    assert.deepEqual({ ...settings }, beforeSettings);
    assert.equal(backgroundImported.value, 0);

    assert.equal(await resetSettingsToDefaults(), true);
    assert.equal(settings.theme, 'system');
    assert.equal(settings.language, detectLanguage());
    assert.equal(settings['glass-effect'], false);
    assert.equal(settings['extract-filter-mode'], 'all');
    assert.equal(settings['only-images'], false);
    assert.equal(settings['extract-path'], 'C:\\RePKG-GUI');
    assert.equal(settings['extract-path-manual'], 'C:\\RePKG-GUI');
    assert.equal(Object.hasOwn(settings, 'workshop-path'), false);
    assert.equal(storage.has('repkg-workshop-path'), false);
    assert.deepEqual(settings['workshop-paths'], []);
    assert.equal(settings['custom-background'], null);
    assert.equal(backgroundImported.value, 1);
    for (const [key, value] of Object.entries(settings)) {
      assert.equal(storage.get('repkg-' + key), typeof value === 'object' ? JSON.stringify(value) : String(value));
    }
    assert.equal(storage.get('unrelated-local-storage'), 'keep');
  } finally {
    if (localStorageDescriptor) Object.defineProperty(globalThis, 'localStorage', localStorageDescriptor);
    else delete globalThis.localStorage;
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});


test('reset prevents a pending Workshop path lookup from restoring old paths', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const steamapps = 'D:\\old\\steamapps';
  let finishLookup;
  const lookup = new Promise(resolve => { finishLookup = resolve; });
  let startLookup;
  const lookupStarted = new Promise(resolve => { startLookup = resolve; });
  const writes = [];
  globalThis.isTauri = true;
  globalThis.document = { documentElement: {}, createElement: () => ({}) };
  globalThis.window = { __TAURI_INTERNALS__: { invoke(command, args) {
    if (command === 'read_settings_file') return { status: 'ready', value: { 'workshop-paths': [steamapps] } };
    if (command === 'get_home_dir') return '';
    if (command === 'check_file_exists') {
      startLookup();
      return lookup;
    }
    if (command === 'write_settings_file') {
      writes.push(args.changes);
      return;
    }
    throw new Error('Unexpected command ' + command);
  } } };
  try {
    const { initializeSettings, resetSettingsToDefaults, settings } = await server.ssrLoadModule('/lib/settings.ts');
    const { saveWorkshopPaths } = await server.ssrLoadModule('/lib/workshop.ts');
    assert.equal(await initializeSettings(), true);
    const oldSave = saveWorkshopPaths([steamapps]);
    await lookupStarted;
    assert.equal(await resetSettingsToDefaults(), true);
    finishLookup(true);
    assert.equal(await oldSave, false);
    assert.equal(writes.length, 1);
    assert.deepEqual(writes[0]['workshop-paths'], []);
    assert.equal(Object.hasOwn(writes[0], 'workshop-path'), false);
    assert.equal(settings['extract-path'], 'C:\\RePKG-GUI');
    assert.deepEqual(settings['workshop-paths'], []);
  } finally {
    finishLookup(false);
    delete globalThis.window;
    delete globalThis.document;
    delete globalThis.isTauri;
    await server.close();
  }
});

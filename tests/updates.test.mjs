import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { composeReleaseNotes } from '../scripts/build-release-notes.mjs';
import { createServer } from 'vite';
import vue from '@vitejs/plugin-vue';
import { createSSRApp } from 'vue';
import { renderToString } from 'vue/server-renderer';

test('parseReleaseTag and selectLatestRelease enforce platform, arch, and asset rules', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  try {
    const updates = await server.ssrLoadModule('/lib/updates.ts');

    assert.deepEqual(updates.parseReleaseTag('v1.2.3'), {
      rawTag: 'v1.2.3',
      platform: null,
      version: { major: 1, minor: 2, patch: 3 },
      prerelease: false,
    });
    assert.deepEqual(updates.parseReleaseTag('android-v1.3.0'), {
      rawTag: 'android-v1.3.0',
      platform: 'android',
      version: { major: 1, minor: 3, patch: 0 },
      prerelease: false,
    });
    assert.equal(updates.parseReleaseTag('darwin-v2.0.0')?.platform, 'macos');
    assert.equal(updates.parseReleaseTag('harmonyos-v1.0.0')?.platform, 'harmonyos');
    assert.equal(updates.parseReleaseTag('v1.4.0-beta.1')?.prerelease, true);
    assert.equal(updates.parseReleaseTag('nightly'), null);
    assert.equal(updates.parseReleaseTag('android-1.3.0'), null);

    assert.equal(updates.isNewer('android-v1.3.0', 'v1.2.0'), true);
    assert.equal(updates.isNewer('v1.3.0-rc.1', 'v1.2.0'), false);
    assert.equal(updates.isNewer('v1.2.0', 'v1.2.0'), false);

    const releases = [
      { tag_name: 'android-v1.5.0', assets: [{ name: 'repkg-gui_1.5.0_android-arm64-v8a.apk' }] },
      { tag_name: 'v1.4.5', assets: [{ name: 'repkg-gui_1.4.5_android-arm64-v8a.apk' }] },
      { tag_name: 'v1.4.2', assets: [{ name: 'repkg-gui_1.4.2_arm64-installer.exe' }] },
      { tag_name: 'v1.4.1', prerelease: true, assets: [{ name: 'repkg-gui_1.4.1_x64-installer.exe' }] },
      { tag_name: 'v1.4.0', draft: true, assets: [{ name: 'repkg-gui_1.4.0_x64-installer.exe' }] },
      {
        tag_name: 'v1.3.0',
        assets: [
          { name: 'repkg-gui_1.3.0_x64.zip' },
          { name: 'repkg-gui_1.3.0_x64-installer.exe' },
          { name: 'repkg-gui_1.3.0_macos-arm64.dmg' },
          { name: 'repkg-gui_1.3.0_linux-x64.AppImage' },
          { name: 'repkg-gui_1.3.0_x64.zip.sha256' },
        ],
      },
      {
        tag_name: 'android-v1.3.2',
        assets: [
          { name: 'repkg-gui_1.3.2_android-universal.apk' },
          { name: 'repkg-gui_1.3.2_android-arm64-v8a.apk' },
        ],
      },
    ];

    // Windows x64 ignores android-only, arm64-only, draft, and prerelease releases
    const win = updates.selectLatestRelease(releases, 'v1.2.0', { platform: 'windows', arches: ['x64'] });
    assert.deepEqual(win, {
      tag: 'v1.3.0',
      version: 'v1.3.0',
      releaseUrl: 'https://github.com/naiheeeee/repkg-gui/releases/tag/v1.3.0',
      platform: 'windows',
      assetName: 'repkg-gui_1.3.0_x64-installer.exe',
    });

    // Future macOS arm64 matches .dmg, while macOS x64 has no compatible asset
    const macArm = updates.selectLatestRelease(releases, 'v1.2.0', { platform: 'macos', arches: ['arm64'] });
    assert.equal(macArm?.assetName, 'repkg-gui_1.3.0_macos-arm64.dmg');
    assert.equal(updates.selectLatestRelease(releases, 'v1.2.0', { platform: 'macos', arches: ['x64'] }), null);

    // Future Linux x64 matches .AppImage
    const linux = updates.selectLatestRelease(releases, 'v1.2.0', { platform: 'linux', arches: ['x64'] });
    assert.equal(linux?.assetName, 'repkg-gui_1.3.0_linux-x64.AppImage');

    // Android arm64-v8a picks highest compatible release (android-v1.5.0) and normalizes display version
    const android = updates.selectLatestRelease(releases, 'v1.2.0', {
      platform: 'android',
      arches: ['arm64-v8a', 'armeabi-v7a'],
    });
    assert.deepEqual(android, {
      tag: 'android-v1.5.0',
      version: 'v1.5.0',
      releaseUrl: 'https://github.com/naiheeeee/repkg-gui/releases/tag/android-v1.5.0',
      platform: 'android',
      assetName: 'repkg-gui_1.5.0_android-arm64-v8a.apk',
    });

    // Android armeabi-v7a skips arm64-only releases and falls back to universal APK on android-v1.3.2
    const androidArm32 = updates.selectLatestRelease(releases, 'v1.2.0', {
      platform: 'android',
      arches: ['armeabi-v7a'],
    });
    assert.equal(androidArm32?.tag, 'android-v1.3.2');
    assert.equal(androidArm32?.assetName, 'repkg-gui_1.3.2_android-universal.apk');
  } finally {
    await server.close();
  }
});

test('desktop checkForUpdates delegates to check_latest_release command', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  const calls = [];
  globalThis.isTauri = true;
  globalThis.window = {
    __TAURI_INTERNALS__: {
      invoke(command, args) {
        calls.push({ command, args });
        if (command === 'plugin:app|version') return '1.2.0';
        if (command === 'check_latest_release') {
          return {
            tag: 'windows-v1.3.0',
            version: 'v1.3.0',
            releaseUrl: 'https://github.com/naiheeeee/repkg-gui/releases/tag/windows-v1.3.0',
            platform: 'windows',
            assetName: 'repkg-gui_1.3.0_x64-installer.exe',
          };
        }
        throw new Error('Unexpected command ' + command);
      },
    },
  };
  try {
    const updates = await server.ssrLoadModule('/lib/updates.ts');
    await updates.checkForUpdates(false);
    assert.equal(updates.availableVersion.value, 'v1.3.0');
    assert.equal(updates.releaseUrl.value, 'https://github.com/naiheeeee/repkg-gui/releases/tag/windows-v1.3.0');
    assert.deepEqual(updates.updateStatus.value, {
      key: 'about.update_available',
      params: { latest: 'v1.3.0' },
    });
    assert.equal(calls.some(entry => entry.command === 'check_latest_release'), true);
    updates.openUpdateDialog();
    assert.equal(updates.updateDialogOpen.value, true);
  } finally {
    delete globalThis.window;
    delete globalThis.isTauri;
    await server.close();
  }
});

const portableRelease = {
  checksumFetchFailed: false,
  tag: 'windows-v1.3.0',
  version: 'v1.3.0',
  assetName: 'repkg-gui_1.3.0_x64.zip',
  assetSize: 100,
  sha256: '0'.repeat(64),
  distributionKind: 'portable',
  inAppSupported: true,
};

test('update flow downloads once, reports progress, and installs only on an explicit action', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  try {
    const { createUpdateFlow } = await server.ssrLoadModule('/lib/update-flow.ts');
    const path = String.raw`C:\updates\windows-v1.3.0_repkg-gui_1.3.0_x64.zip`;
    const calls = [];
    let report;
    let finish;
    let downloadId;
    let installAttempts = 0;
    const transfer = new Promise(resolve => { finish = resolve; });
    const flow = createUpdateFlow({
      async listen(callback) { report = callback; return () => calls.push('unlisten'); },
      async download(release, id) { downloadId = id; calls.push(['download', release.tag]); return transfer; },
      async install(release, stagedPath) {
        calls.push(['install', release.sha256, stagedPath]);
        if (++installAttempts === 1) throw 'update_active_tasks';
      },
    });
    assert.deepEqual(flow.state.value, { kind: 'idle' });
    flow.setRelease({ ...portableRelease, inAppSupported: false, sha256: null });
    await flow.primaryAction();
    assert.deepEqual(flow.state.value, { kind: 'available' });
    assert.deepEqual(calls, []);

    flow.setRelease(portableRelease);
    const download = flow.primaryAction();
    await flow.primaryAction();
    report({ downloadId, downloaded: 25, total: 100, percent: 25, stage: 'downloading' });
    assert.deepEqual(flow.state.value, {
      kind: 'downloading', downloadId, downloaded: 25, total: 100, percent: 25, stage: 'downloading', cancelling: false,
    });
    finish(path);
    await download;
    assert.deepEqual(flow.state.value, { kind: 'ready', stagedPath: path, release: portableRelease });
    assert.deepEqual(calls, [['download', portableRelease.tag], 'unlisten']);

    await flow.primaryAction();
    assert.equal(flow.state.value.kind, 'error');
    assert.equal(flow.state.value.reason, 'update_active_tasks');
    await flow.primaryAction();
    assert.equal(flow.state.value.kind, 'installing');
    assert.deepEqual(calls.slice(2), [
      ['install', portableRelease.sha256, path], ['install', portableRelease.sha256, path],
    ]);
  } finally {
    await server.close();
  }
});

test('cancel before listener registration uses the same ID and ignores stale progress during retry', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  try {
    const { createUpdateFlow } = await server.ssrLoadModule('/lib/update-flow.ts');
    let report;
    let register;
    let finishRetry;
    let unlistens = 0;
    const ids = [];
    const cancellations = [];
    const registered = new Promise(resolve => { register = resolve; });
    const retry = new Promise(resolve => { finishRetry = resolve; });
    const flow = createUpdateFlow({
      async listen(callback) {
        report = callback;
        await registered;
        return () => { unlistens++; };
      },
      async download(_release, id) {
        ids.push(id);
        if (cancellations.includes(id)) throw 'update_cancelled';
        return retry;
      },
      async cancel(id) { cancellations.push(id); },
    });
    flow.setRelease(portableRelease);
    const first = flow.primaryAction();
    const firstId = flow.state.value.downloadId;
    flow.cancel();
    assert.equal(flow.state.value.cancelling, true);
    assert.deepEqual(cancellations, [firstId]);
    assert.deepEqual(ids, []);
    register();
    await first;
    assert.deepEqual(ids, [firstId]);
    assert.deepEqual(flow.state.value, { kind: 'available' });

    const second = flow.primaryAction();
    const secondId = flow.state.value.downloadId;
    assert.notEqual(secondId, firstId);
    report({ downloadId: firstId, downloaded: 99, total: 100, percent: 99, stage: 'verifying' });
    assert.equal(flow.state.value.downloaded, 0);
    assert.equal(flow.state.value.stage, 'downloading');
    finishRetry('verified.zip');
    await second;
    assert.deepEqual(ids, [firstId, secondId]);
    assert.deepEqual(flow.state.value, { kind: 'ready', stagedPath: 'verified.zip', release: portableRelease });
    assert.equal(unlistens, 2);
  } finally {
    await server.close();
  }
});

test('desktop rechecks missing checksums and excludes concurrent checks, downloads, and installs', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  let checks = 0;
  let downloads = 0;
  let finishCheck;
  let finishDownload;
  let finishInstall;
  const check = new Promise(resolve => { finishCheck = resolve; });
  const download = new Promise(resolve => { finishDownload = resolve; });
  const install = new Promise(resolve => { finishInstall = resolve; });
  globalThis.isTauri = true;
  globalThis.window = {
    __TAURI_EVENT_PLUGIN_INTERNALS__: { unregisterListener() {} },
    __TAURI_INTERNALS__: {
      transformCallback() { return 1; },
      async invoke(command, args) {
        if (command === 'plugin:app|version') return '1.2.0';
        if (command === 'check_latest_release') {
          if (++checks === 1) {
            return { ...portableRelease, sha256: null, checksumFetchFailed: true, inAppSupported: false };
          }
          if (checks === 2) return portableRelease;
          return check;
        }
        if (command === 'plugin:event|listen') return 1;
        if (command === 'plugin:event|unlisten') return;
        if (command === 'download_update_package') {
          downloads++;
          assert.equal(args.release.sha256, portableRelease.sha256);
          assert.match(args.release.downloadId, /^[0-9a-f-]{36}$/);
          return download;
        }
        if (command === 'has_active_tasks') return false;
        if (command === 'install_downloaded_update') return install;
        throw new Error('Unexpected command ' + command);
      },
    },
  };
  try {
    const updates = await server.ssrLoadModule('/lib/updates.ts');
    await updates.checkForUpdates();
    assert.equal(updates.updateRelease.value.sha256, null);
    assert.equal(updates.updateRelease.value.checksumFetchFailed, true);
    await updates.checkForUpdates();
    assert.equal(updates.updateRelease.value.sha256, portableRelease.sha256);
    assert.equal(updates.updateRelease.value.checksumFetchFailed, false);

    const checking = updates.checkForUpdates();
    await updates.runUpdateAction();
    assert.equal(updates.updateState.value.kind, 'available');
    assert.equal(downloads, 0);
    const installer = {
      ...portableRelease, distributionKind: 'installer', assetName: 'repkg-gui_1.3.0_x64-installer.exe',
      downloadUrl: 'https://github.com/NaiHeeeee/repkg-gui/releases/download/windows-v1.3.0/repkg-gui_1.3.0_x64-installer.exe',
    };
    assert.equal(updates.canDownloadInstaller.value, false);
    finishCheck(installer);
    await checking;

    assert.equal(updates.updateDialogOpen.value, true);
    updates.updateDialogOpen.value = false;
    assert.equal(updates.canDownloadInstaller.value, true);
    const downloading = updates.downloadInstaller();
    assert.equal(updates.updateDialogOpen.value, true);
    assert.equal(updates.canDownloadInstaller.value, false);
    await updates.downloadInstaller();
    await updates.checkForUpdates();
    assert.equal(checks, 3);
    finishDownload('verified.exe');
    await downloading;
    assert.equal(downloads, 1);
    await updates.downloadInstaller();
    assert.equal(updates.updateState.value.kind, 'ready');

    const installing = updates.runUpdateAction();
    await updates.checkForUpdates();
    assert.equal(checks, 3);
    assert.equal(updates.updateState.value.kind, 'installing');
    finishInstall();
    await installing;
  } finally {
    delete globalThis.window;
    delete globalThis.isTauri;
    await server.close();
  }
});

test('release notes preserve changes and remove GitHub release presentation markup', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  try {
    const { cleanReleaseNotes } = await server.ssrLoadModule('/lib/updates.ts');
    const body = [
      '<div align="center">Banner</div>', '## Changes', '- Fix extraction',
      '<table><tr><td>Downloads</td></tr></table>',
      '<details open><summary>More</summary>', '- Add a setting', '</details>',
      '[![Download count](https://img.shields.io/github/downloads/org/repo/total)](release)',
      '---', '**Full Changelog**: https://github.com/example/compare',
    ].join('\r\n');
    assert.equal(cleanReleaseNotes(body), '## Changes\n- Fix extraction\n\nMore\n- Add a setting');
    const longNotes = '🌿'.repeat(8_001);
    assert.equal(cleanReleaseNotes(longNotes), '🌿'.repeat(8_000));
  } finally {
    await server.close();
  }
});

const generatedReleaseOptions = {
  tag: 'v1.4.0',
  zhChangelog: '## [1.4.0]\n\n### 修复\n- **下载** &amp; 校验\n  - `SHA256SUMS.txt`',
  enChangelog: '## [1.4.0]\n\n<div dir="ltr">\n\n### Fixes\n- [Guide](https://example.org/guide)\n\n<p>Use &lt;pkg&gt;&nbsp;&quot;now&quot; &#39;and&apos; later<br />Next line</p>\n\n</div>',
};

test('generated bilingual release notes preserve markdown and decode entities', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  try {
    const { cleanReleaseNotes } = await server.ssrLoadModule('/lib/updates.ts');
    const body = composeReleaseNotes(generatedReleaseOptions);
    const fixture = readFileSync(new URL('./fixtures/release-notes.generated.md', import.meta.url), 'utf8');
    assert.equal(fixture.replaceAll('\r\n', '\n'), body);
    assert.equal(cleanReleaseNotes(body), "### 修复\n- **下载** & 校验\n  - `SHA256SUMS.txt`\n\nEnglish Changelog\n\n### Fixes\n- [Guide](https://example.org/guide)\n\nUse <pkg> \"now\" 'and' later\nNext line");
  } finally {
    await server.close();
  }
});

test('release markdown parses headings, nested lists, and safe inline links', async () => {
  const server = await createServer({ configFile: false, root: 'src', server: { middlewareMode: true, hmr: false } });
  try {
    const { parseReleaseNotesMarkdown } = await server.ssrLoadModule('/lib/release-notes-markdown.ts');
    const blocks = parseReleaseNotesMarkdown([
      '## Updates', '### Details', '#### More',
      '- **Fix** `.tex`', '  * [Guide](https://example.org/guide_(notes))',
      '---', '<script>alert(1)</script> [Unsafe](javascript:alert(1)) [HTTP](http://example.org)',
    ].join('\n'));
    assert.deepEqual(blocks.slice(0, 3).map(block => [block.kind, block.level, block.content[0].text]), [
      ['heading', 2, 'Updates'], ['heading', 3, 'Details'], ['heading', 4, 'More'],
    ]);
    assert.deepEqual(blocks[3], { kind: 'list', items: [{
      content: [{ kind: 'bold', text: 'Fix' }, { kind: 'text', text: ' ' }, { kind: 'code', text: '.tex' }],
      children: [[{ kind: 'link', text: 'Guide', url: 'https://example.org/guide_(notes)' }]],
    }] });
    assert.deepEqual(blocks[4], { kind: 'divider' });
    assert.deepEqual(blocks[5], { kind: 'paragraph', content: [
      { kind: 'text', text: '<script>alert(1)</script> ' },
      { kind: 'text', text: 'Unsafe' },
      { kind: 'text', text: ' ' },
      { kind: 'text', text: 'HTTP' },
    ] });
  } finally {
    await server.close();
  }
});


test('release notes render markdown as semantic HTML and escape arbitrary markup', async () => {
  const server = await createServer({
    configFile: false, root: 'src', plugins: [vue()], server: { middlewareMode: true, hmr: false },
  });
  try {
    const { default: ReleaseNotes } = await server.ssrLoadModule('/components/ReleaseNotes.vue');
    const html = await renderToString(createSSRApp(ReleaseNotes, {
      markdown: '## Changes\n- **Fix** `.tex`\n  - [Guide](https://example.org/guide)\n\n<script>alert(1)</script> [Unsafe](javascript:alert(1))',
    }));
    assert.match(html, /<h4\b[^>]*>.*Changes.*<\/h4>/);
    assert.match(html, /<ul\b[^>]*>.*<li>.*<ul\b[^>]*>.*<li>/);
    assert.match(html, /<strong>Fix<\/strong>/);
    assert.match(html, /<code\b[^>]*>\.tex<\/code>/);
    assert.match(html, /href="https:\/\/example\.org\/guide"/);
    assert.match(html, /&lt;script&gt;alert\(1\)&lt;\/script&gt;/);
    assert.match(html, /<span>Unsafe<\/span>/);
    assert.doesNotMatch(html, /<script\b|href="javascript:/);
  } finally {
    await server.close();
  }
});

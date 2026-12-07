import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';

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
  } finally {
    delete globalThis.window;
    delete globalThis.isTauri;
    await server.close();
  }
});

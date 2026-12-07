import { execFileSync, execSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const appDir = path.join(rootDir, 'src-tauri');
const installerDir = path.join(rootDir, 'installer', 'src-tauri');
const { version } = JSON.parse(fs.readFileSync(path.join(appDir, 'tauri.conf.json'), 'utf8'));
const installedDir = path.join(appDir, 'target', 'installed');
const dynamicTarget = path.resolve(rootDir, process.env.CARGO_TARGET_DIR || installedDir);
const dynamicRelease = path.join(dynamicTarget, 'release');
const installerTarget = process.env.CARGO_TARGET_DIR
  ? dynamicTarget
  : path.join(installerDir, 'target');
const payloadDir = path.resolve(rootDir, process.env.REPKG_INSTALL_PAYLOAD_DIR || path.join(installedDir, 'payload'));

const lockedArgs = process.argv.includes('--locked') || process.env.CI === 'true' ? ['--locked'] : [];

if (!process.argv.includes('--skip-frontend')) {
  execSync('pnpm run build:frontend', { cwd: rootDir, stdio: 'inherit' });
}
console.log('[build-installer] Building the dynamic app and extraction DLL...');
execFileSync('cargo', [
  'build', '--release', ...lockedArgs, '--target-dir', dynamicTarget,
  '-p', 'repkg-gui', '-p', 'repkg-core', '--features', 'repkg-gui/dynamic-core',
], { cwd: appDir, stdio: 'inherit' });

const payload = [
  [path.join(dynamicRelease, 'repkg-gui.exe'), 'repkg-gui.exe'],
  [path.join(dynamicRelease, 'repkg_core.dll'), path.join('lib', 'repkg_core.dll')],
  [path.join(rootDir, 'LICENSE'), 'LICENSE'],
  [path.join(appDir, 'crates', 'repkg-core', 'THIRD-PARTY-NOTICES.txt'), 'THIRD-PARTY-NOTICES.txt'],
];
fs.mkdirSync(path.join(payloadDir, 'lib'), { recursive: true });
for (const [source, name] of payload) {
  fs.copyFileSync(source, path.join(payloadDir, name));
}

console.log('[build-installer] Compressing and embedding the installation payload...');
execFileSync('cargo', ['build', '--release', ...lockedArgs, '--target-dir', installerTarget], {
  cwd: installerDir,
  stdio: 'inherit',
  env: { ...process.env, REPKG_APP_VERSION: version, REPKG_INSTALL_PAYLOAD_DIR: payloadDir },
});

const outDir = path.join(appDir, 'target', 'release', 'bundle', 'installer');
const outExe = path.join(outDir, 'repkg-gui_' + version + '_x64-installer.exe');
fs.mkdirSync(outDir, { recursive: true });
fs.copyFileSync(path.join(installerTarget, 'release', 'repkg-gui-installer.exe'), outExe);
for (const [source, name] of payload) console.log('[build-installer] ' + name + ': ' + fs.statSync(source).size + ' bytes');
console.log('[build-installer] Standalone installer: ' + outExe + ' (' + fs.statSync(outExe).size + ' bytes)');

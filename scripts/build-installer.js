import { execSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const rootDir = path.resolve(__dirname, '..');

const tauriConfPath = path.join(rootDir, 'src-tauri', 'tauri.conf.json');
const tauriConf = JSON.parse(fs.readFileSync(tauriConfPath, 'utf8'));
const version = tauriConf.version;

const mainExePath = path.join(rootDir, 'src-tauri', 'target', 'release', 'repkg-gui.exe');
const repkgBinPath = path.join(rootDir, 'src-tauri', 'bin', 'RePKG.exe');

const shouldRebuildApp = process.argv.includes('--build-app') || !fs.existsSync(mainExePath);

if (shouldRebuildApp) {
  console.log('[build-installer] Building frontend and main repkg-gui executable...');
  execSync('pnpm run build:frontend', { cwd: rootDir, stdio: 'inherit' });
  execSync('cargo build --release', { cwd: path.join(rootDir, 'src-tauri'), stdio: 'inherit' });
}

if (!fs.existsSync(mainExePath)) {
  throw new Error(`Main executable not found: ${mainExePath}`);
}
if (!fs.existsSync(repkgBinPath)) {
  throw new Error(`Bundled RePKG.exe not found: ${repkgBinPath}`);
}

const installerTauriDir = path.join(rootDir, 'installer', 'src-tauri');
console.log('[build-installer] Building standalone Rust installer...');
execSync('cargo build --release', {
  cwd: installerTauriDir,
  stdio: 'inherit',
  env: {
    ...process.env,
    REPKG_APP_VERSION: version,
    REPKG_MAIN_EXE_PATH: mainExePath,
    REPKG_BIN_EXE_PATH: repkgBinPath,
  },
});

const builtExe = path.join(installerTauriDir, 'target', 'release', 'repkg-gui-installer.exe');
const outDir = path.join(rootDir, 'src-tauri', 'target', 'release', 'bundle', 'installer');
const outExe = path.join(outDir, `repkg-gui_${version}_x64-installer.exe`);

fs.mkdirSync(outDir, { recursive: true });
fs.copyFileSync(builtExe, outExe);

const mainSizeMb = (fs.statSync(mainExePath).size / (1024 * 1024)).toFixed(2);
const outSizeMb = (fs.statSync(outExe).size / (1024 * 1024)).toFixed(2);

console.log(`[build-installer] Embedded repkg-gui.exe: ${mainSizeMb} MB`);
console.log(`[build-installer] Standalone installer: ${outExe} (${outSizeMb} MB)`);

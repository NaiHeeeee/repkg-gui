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

const innerSetupPath = path.join(
  rootDir,
  'src-tauri',
  'target',
  'release',
  'bundle',
  'nsis',
  `repkg-gui_${version}_x64-setup.exe`
);

const shouldRebuildInner = process.argv.includes('--build-inner') || !fs.existsSync(innerSetupPath);

if (shouldRebuildInner) {
  console.log('[build-installer] Building inner NSIS setup...');
  execSync('pnpm tauri build --bundles nsis', {
    cwd: rootDir,
    stdio: 'inherit',
  });
}

if (!fs.existsSync(innerSetupPath)) {
  throw new Error(`Inner NSIS setup not found: ${innerSetupPath}`);
}

const installerTauriDir = path.join(rootDir, 'installer', 'src-tauri');
console.log('[build-installer] Building custom installer shell...');
execSync('cargo build --release', {
  cwd: installerTauriDir,
  stdio: 'inherit',
  env: {
    ...process.env,
    REPKG_INNER_SETUP_PATH: innerSetupPath,
  },
});

const builtExe = path.join(installerTauriDir, 'target', 'release', 'repkg-gui-installer.exe');
const outDir = path.join(rootDir, 'src-tauri', 'target', 'release', 'bundle', 'installer');
const outExe = path.join(outDir, `repkg-gui_${version}_x64-installer.exe`);

fs.mkdirSync(outDir, { recursive: true });
fs.copyFileSync(builtExe, outExe);

const innerSizeMb = (fs.statSync(innerSetupPath).size / (1024 * 1024)).toFixed(2);
const outSizeMb = (fs.statSync(outExe).size / (1024 * 1024)).toFixed(2);

console.log(`[build-installer] Inner NSIS setup: ${innerSetupPath} (${innerSizeMb} MB)`);
console.log(`[build-installer] Custom installer: ${outExe} (${outSizeMb} MB)`);

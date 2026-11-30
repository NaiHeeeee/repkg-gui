const i18n = {
  zh: {
    tagline: 'Wallpaper Engine PKG 工具箱',
    stepSetup: '安装配置',
    stepInstalling: '正在安装',
    stepDone: '安装完成',
    windowCaption: '安装向导',
    welcomeTitle: '欢迎安装 repkg-gui',
    welcomeDesc: '用于 Wallpaper Engine 壁纸资源包解包、预览与管理的桌面工具。选择安装位置并确认选项即可开始。',
    scopeCurrentTitle: '仅为我安装',
    scopeCurrentSub: '个人用户（无需管理员权限）',
    scopeAllTitle: '为所有用户安装',
    scopeAllSub: '为这台电脑的任何人安装',
    installPathLabel: '安装目录',
    browseBtn: '浏览...',
    createShortcuts: '创建桌面和开始菜单快捷方式',
    agreeLicense: '我已阅读并同意 MIT 许可协议',
    viewLicense: '查看协议',
    cancelBtn: '取消',
    installBtn: '立即安装',
    stagePreparing: '正在准备安装文件...',
    stageExtracting: '正在释放安装程序...',
    stageInstalling: '正在静默安装 repkg-gui...',
    stageDone: '安装已完成',
    checkExtract: '释放内置安装包资源',
    checkWrite: '静默写入程序文件',
    checkShortcut: '配置系统快捷方式与卸载信息',
    targetDirLabel: '目标路径',
    doNotClose: '安装过程中请勿关闭窗口',
    doneTitle: '安装完成',
    doneDesc: 'repkg-gui 已成功安装到您的计算机。',
    installedToLabel: '安装位置',
    launchAfterDone: '立即启动 repkg-gui',
    finishAndLaunch: '完成并启动',
    finishOnly: '完成',
    errorTitle: '安装未能完成',
    closeBtn: '关闭',
    retryBtn: '返回重试',
    licenseModalTitle: 'MIT 许可协议',
    closeModalBtn: '我知道了',
    errEmptyPath: '请输入或选择有效的安装目录。',
    errInvalidPath: '路径格式无效，请检查是否包含非法字符（如 * ? " < > |）。',
    errLowSpace: (req, free) => `目标磁盘可用空间不足（需要 ${req}，当前可用 ${free}）。`,
    upgradeHint: (oldVer, newVer) => `检测到已安装版本 v${oldVer}，本次安装将升级至 v${newVer}。`,
    spaceText: (req, free) => `所需 ${req} · 可用 ${free}`,
  },
  en: {
    tagline: 'Wallpaper Engine PKG Toolkit',
    stepSetup: 'Configure',
    stepInstalling: 'Installing',
    stepDone: 'Completed',
    windowCaption: 'Setup Wizard',
    welcomeTitle: 'Install repkg-gui',
    welcomeDesc: 'A desktop tool for extracting, previewing, and managing Wallpaper Engine packages. Choose your destination folder to begin.',
    scopeCurrentTitle: 'Just for me',
    scopeCurrentSub: 'Current user (no elevation)',
    scopeAllTitle: 'For all users',
    scopeAllSub: 'Anyone using this computer',
    installPathLabel: 'Install Location',
    browseBtn: 'Browse...',
    createShortcuts: 'Create Desktop and Start Menu shortcuts',
    agreeLicense: 'I accept the MIT License agreement',
    viewLicense: 'View License',
    cancelBtn: 'Cancel',
    installBtn: 'Install Now',
    stagePreparing: 'Preparing installation...',
    stageExtracting: 'Extracting installer package...',
    stageInstalling: 'Installing repkg-gui silently...',
    stageDone: 'Installation complete',
    checkExtract: 'Extract bundled installer payload',
    checkWrite: 'Write application files silently',
    checkShortcut: 'Configure shortcuts & uninstall entry',
    targetDirLabel: 'Destination',
    doNotClose: 'Please keep this window open during installation',
    doneTitle: 'Installation Complete',
    doneDesc: 'repkg-gui has been successfully installed on your computer.',
    installedToLabel: 'Installed To',
    launchAfterDone: 'Launch repkg-gui now',
    finishAndLaunch: 'Finish & Launch',
    finishOnly: 'Finish',
    errorTitle: 'Installation Failed',
    closeBtn: 'Close',
    retryBtn: 'Back & Retry',
    licenseModalTitle: 'MIT License',
    closeModalBtn: 'Close',
    errEmptyPath: 'Please enter or select a valid destination folder.',
    errInvalidPath: 'Invalid path characters detected (* ? " < > |).',
    errLowSpace: (req, free) => `Insufficient disk space (requires ${req}, available ${free}).`,
    upgradeHint: (oldVer, newVer) => `Existing v${oldVer} detected. This setup will upgrade to v${newVer}.`,
    spaceText: (req, free) => `Req ~${req} · Free ${free}`,
  },
};

const FULL_MIT_LICENSE = `MIT License

Copyright (c) 2025 NaiHe

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.`;

const state = {
  lang: 'zh',
  version: '0.9.0',
  existingVersion: null,
  installScope: 'currentUser',
  currentUserDir: '',
  allUsersDir: '',
  requiredBytes: 28 * 1024 * 1024,
  freeBytes: 0,
  isInstalling: false,
  installedDir: '',
  currentStage: 'preparing',
  currentPercent: 0,
  lastFocusBeforeModal: null,
};

const tauriApi = window.__TAURI__;
const invoke = tauriApi?.core?.invoke;
const listen = tauriApi?.event?.listen;
const currentWindow = tauriApi?.window?.getCurrentWindow?.();

function formatBytes(bytes) {
  if (!bytes || bytes <= 0) return '0 MB';
  const gb = 1024 * 1024 * 1024;
  const mb = 1024 * 1024;
  if (bytes >= gb) {
    return `${(bytes / gb).toFixed(1)} GB`;
  }
  return `${Math.max(1, Math.round(bytes / mb))} MB`;
}

function validatePath(rawPath) {
  const dict = i18n[state.lang];
  const trimmed = rawPath.trim();
  if (!trimmed) {
    return dict.errEmptyPath;
  }
  const withoutDrive = trimmed.replace(/^[a-zA-Z]:/, '');
  if (/[*?"<>|:]/.test(withoutDrive)) {
    return dict.errInvalidPath;
  }
  if (state.freeBytes > 0 && state.freeBytes < state.requiredBytes) {
    return dict.errLowSpace(formatBytes(state.requiredBytes), formatBytes(state.freeBytes));
  }
  return '';
}

function updateFinishButtonLabel() {
  const dict = i18n[state.lang];
  const shouldLaunch = document.getElementById('chk-launch').checked;
  document.getElementById('btn-finish').textContent = shouldLaunch ? dict.finishAndLaunch : dict.finishOnly;
}

function applyTranslations() {
  const dict = i18n[state.lang];
  document.documentElement.lang = state.lang === 'zh' ? 'zh-CN' : 'en';

  document.querySelectorAll('[data-i18n]').forEach((el) => {
    const key = el.getAttribute('data-i18n');
    if (key && typeof dict[key] === 'string') {
      el.textContent = dict[key];
    }
  });

  document.querySelectorAll('.lang-seg-btn').forEach((btn) => {
    const active = btn.dataset.lang === state.lang;
    btn.classList.toggle('is-selected', active);
    btn.setAttribute('aria-pressed', active ? 'true' : 'false');
  });

  if (state.existingVersion) {
    const banner = document.getElementById('upgrade-banner');
    const text = document.getElementById('upgrade-banner-text');
    banner.hidden = false;
    text.textContent = dict.upgradeHint(state.existingVersion, state.version);
  }

  updateSpaceMeta();
  updateStageLabel(state.currentStage);
  updateFinishButtonLabel();
  syncInstallButtonState();
}

function updateSpaceMeta() {
  const dict = i18n[state.lang];
  const el = document.getElementById('space-meta');
  const reqStr = formatBytes(state.requiredBytes);
  const freeStr = state.freeBytes > 0 ? formatBytes(state.freeBytes) : '--';
  el.textContent = dict.spaceText(reqStr, freeStr);
}

function updateStageLabel(stage) {
  state.currentStage = stage;
  const dict = i18n[state.lang];
  const el = document.getElementById('progress-stage-text');
  if (stage === 'extracting') el.textContent = dict.stageExtracting;
  else if (stage === 'installing') el.textContent = dict.stageInstalling;
  else if (stage === 'done') el.textContent = dict.stageDone;
  else el.textContent = dict.stagePreparing;
}

function updateProgressUI(percent, stage) {
  const pct = Math.max(0, Math.min(100, Number(percent) || 0));
  state.currentPercent = pct;

  const fill = document.getElementById('progress-fill');
  const track = document.getElementById('progress-track');
  fill.style.setProperty('--progress', (pct / 100).toFixed(4));
  track.setAttribute('aria-valuenow', String(pct));
  document.getElementById('progress-percent-text').textContent = `${pct}%`;

  if (stage) {
    updateStageLabel(stage);
  }

  const itemExtract = document.getElementById('stage-item-extract');
  const itemWrite = document.getElementById('stage-item-write');
  const itemFinish = document.getElementById('stage-item-finish');

  [itemExtract, itemWrite, itemFinish].forEach((el) => el.classList.remove('is-active', 'is-done'));

  if (pct < 25) {
    itemExtract.classList.add('is-active');
  } else if (pct < 85) {
    itemExtract.classList.add('is-done');
    itemWrite.classList.add('is-active');
  } else if (pct < 100) {
    itemExtract.classList.add('is-done');
    itemWrite.classList.add('is-done');
    itemFinish.classList.add('is-active');
  } else {
    itemExtract.classList.add('is-done');
    itemWrite.classList.add('is-done');
    itemFinish.classList.add('is-done');
  }
}

function setView(viewName) {
  document.querySelectorAll('.view').forEach((v) => v.classList.remove('is-active'));
  document.getElementById(`view-${viewName}`).classList.add('is-active');

  const stepOrder = ['setup', 'installing', 'done'];
  const activeIdx = viewName === 'error' ? 1 : stepOrder.indexOf(viewName);

  document.querySelectorAll('.step-item').forEach((item, idx) => {
    item.classList.remove('is-active', 'is-done');
    item.removeAttribute('aria-current');
    if (idx < activeIdx) {
      item.classList.add('is-done');
    } else if (idx === activeIdx) {
      item.classList.add('is-active');
      item.setAttribute('aria-current', 'step');
    }
  });
}

function syncInstallButtonState() {
  const input = document.getElementById('install-dir-input');
  const errorEl = document.getElementById('path-error');
  const agreed = document.getElementById('chk-license').checked;
  const pathErr = validatePath(input.value);

  if (pathErr) {
    errorEl.textContent = pathErr;
    errorEl.hidden = false;
    input.classList.add('is-invalid');
  } else {
    errorEl.textContent = '';
    errorEl.hidden = true;
    input.classList.remove('is-invalid');
  }

  document.getElementById('btn-install').disabled = !agreed || Boolean(pathErr) || state.isInstalling;
}

async function refreshDiskFreeSpace(path) {
  if (!invoke || !path.trim()) return;
  try {
    state.freeBytes = await invoke('get_disk_free_space', { path: path.trim() });
    updateSpaceMeta();
    syncInstallButtonState();
  } catch {
    // ignore invalid path typing
  }
}

function openLicenseModal() {
  const modal = document.getElementById('license-modal');
  state.lastFocusBeforeModal = document.activeElement;
  modal.hidden = false;
  document.getElementById('btn-close-license').focus();
}

function closeLicenseModal() {
  const modal = document.getElementById('license-modal');
  if (modal.hidden) return;
  modal.hidden = true;
  if (state.lastFocusBeforeModal && typeof state.lastFocusBeforeModal.focus === 'function') {
    state.lastFocusBeforeModal.focus();
  } else {
    document.getElementById('btn-view-license').focus();
  }
}

function updateCopyrightYear() {
  const el = document.getElementById('copyright-text');
  if (!el) return;
  let endYear = 2026;
  try {
    const currentYear = new Date().getFullYear();
    if (Number.isInteger(currentYear) && currentYear >= 2024) {
      endYear = currentYear;
    }
  } catch {
    endYear = 2026;
  }
  el.textContent = `Copyright © 2024-${endYear} NaiHe`;
}

async function init() {
  updateCopyrightYear();
  applyTranslations();

  if (listen) {
    await listen('install-progress', (event) => {
      const payload = event.payload || {};
      updateProgressUI(payload.percent, payload.stage);
    });
  }

  if (invoke) {
    try {
      const info = await invoke('get_installer_info');
      state.version = info.version || state.version;
      state.existingVersion = info.existingVersion || null;
      state.currentUserDir = info.currentUserDir || info.defaultDir || '';
      state.allUsersDir = info.allUsersDir || 'C:\\Program Files\\repkg-gui';
      state.installScope = info.defaultScope === 'allUsers' ? 'allUsers' : 'currentUser';
      state.requiredBytes = info.requiredBytes || state.requiredBytes;
      state.freeBytes = info.freeBytes || 0;

      document.getElementById('app-version').textContent = `v${state.version}`;
      document.getElementById('scope-current-user').checked = state.installScope === 'currentUser';
      document.getElementById('scope-all-users').checked = state.installScope === 'allUsers';
      document.getElementById('install-uac-icon').hidden = state.installScope !== 'allUsers';
      document.getElementById('install-dir-input').value = info.defaultDir || state.currentUserDir;
      document.getElementById('license-content').textContent =
        info.licenseText && info.licenseText.trim() ? info.licenseText : FULL_MIT_LICENSE;
      applyTranslations();
    } catch (err) {
      document.getElementById('error-message-box').textContent = String(err);
      setView('error');
    }
  } else {
    // Browser preview fallback
    state.currentUserDir = 'C:\\Users\\User\\AppData\\Local\\repkg-gui';
    state.allUsersDir = 'C:\\Program Files\\repkg-gui';
    document.getElementById('install-dir-input').value = state.currentUserDir;
    document.getElementById('license-content').textContent = FULL_MIT_LICENSE;
    state.freeBytes = 128 * 1024 * 1024 * 1024;
    applyTranslations();

    const preview = new URLSearchParams(window.location.search).get('preview');
    if (preview === 'installing') {
      document.getElementById('installing-target-path').textContent = 'C:\\Users\\User\\AppData\\Local\\repkg-gui';
      updateProgressUI(62, 'installing');
      setView('installing');
    } else if (preview === 'done') {
      document.getElementById('done-target-path').textContent = 'C:\\Users\\User\\AppData\\Local\\repkg-gui';
      setView('done');
    } else if (preview === 'modal') {
      openLicenseModal();
    }
  }

  syncInstallButtonState();
}

document.querySelectorAll('.lang-seg-btn').forEach((btn) => {
  btn.addEventListener('click', () => {
    const nextLang = btn.dataset.lang;
    if (nextLang && nextLang !== state.lang) {
      state.lang = nextLang;
      applyTranslations();
    }
  });
});

document.getElementById('btn-minimize').addEventListener('click', () => {
  currentWindow?.minimize();
});

const closeApp = () => {
  if (!state.isInstalling) {
    currentWindow?.close();
  }
};

document.getElementById('btn-close').addEventListener('click', closeApp);
document.getElementById('btn-cancel').addEventListener('click', closeApp);
document.getElementById('btn-error-close').addEventListener('click', closeApp);

document.getElementById('chk-license').addEventListener('change', syncInstallButtonState);
document.getElementById('chk-launch').addEventListener('change', updateFinishButtonLabel);

document.querySelectorAll('input[name="install-scope"]').forEach((radio) => {
  radio.addEventListener('change', async (e) => {
    const nextScope = e.target.value === 'allUsers' ? 'allUsers' : 'currentUser';
    state.installScope = nextScope;
    document.getElementById('install-uac-icon').hidden = nextScope !== 'allUsers';
    const nextDir = nextScope === 'allUsers' ? state.allUsersDir : state.currentUserDir;
    if (nextDir) {
      document.getElementById('install-dir-input').value = nextDir;
      syncInstallButtonState();
      await refreshDiskFreeSpace(nextDir);
    }
  });
});

document.getElementById('install-dir-input').addEventListener('input', (e) => {
  syncInstallButtonState();
  refreshDiskFreeSpace(e.target.value);
});

document.getElementById('btn-browse').addEventListener('click', async () => {
  if (!invoke) return;
  const input = document.getElementById('install-dir-input');
  const picked = await invoke('pick_install_dir', { currentDir: input.value });
  if (picked) {
    input.value = picked;
    syncInstallButtonState();
    await refreshDiskFreeSpace(picked);
  }
});

const licenseModal = document.getElementById('license-modal');
document.getElementById('btn-view-license').addEventListener('click', openLicenseModal);
document.getElementById('btn-close-license').addEventListener('click', closeLicenseModal);
document.getElementById('btn-accept-license').addEventListener('click', closeLicenseModal);
licenseModal.addEventListener('click', (e) => {
  if (e.target === licenseModal) {
    closeLicenseModal();
  }
});

document.addEventListener('keydown', (e) => {
  if (licenseModal.hidden) return;
  if (e.key === 'Escape') {
    e.preventDefault();
    closeLicenseModal();
    return;
  }
  if (e.key === 'Tab') {
    const focusables = Array.from(
      licenseModal.querySelectorAll('button:not([disabled]), [tabindex]:not([tabindex="-1"])')
    );
    if (focusables.length === 0) return;
    const first = focusables[0];
    const last = focusables[focusables.length - 1];
    if (e.shiftKey && document.activeElement === first) {
      e.preventDefault();
      last.focus();
    } else if (!e.shiftKey && document.activeElement === last) {
      e.preventDefault();
      first.focus();
    }
  }
});

document.getElementById('btn-install').addEventListener('click', async () => {
  const installDir = document.getElementById('install-dir-input').value.trim();
  const createShortcuts = document.getElementById('chk-shortcuts').checked;
  if (!installDir || state.isInstalling || validatePath(installDir)) return;

  state.isInstalling = true;
  document.getElementById('btn-close').disabled = true;
  updateProgressUI(5, 'preparing');
  document.getElementById('installing-target-path').textContent = installDir;
  setView('installing');

  try {
    const result = await invoke('start_install', {
      installDir,
      createShortcuts,
      installScope: state.installScope,
    });
    state.installedDir = result?.installDir || installDir;
    document.getElementById('done-target-path').textContent = state.installedDir;
    setView('done');
  } catch (err) {
    document.getElementById('error-message-box').textContent = String(err);
    setView('error');
  } finally {
    state.isInstalling = false;
    document.getElementById('btn-close').disabled = false;
  }
});

document.getElementById('btn-retry').addEventListener('click', () => {
  setView('setup');
  syncInstallButtonState();
});

document.getElementById('btn-finish').addEventListener('click', async () => {
  const shouldLaunch = document.getElementById('chk-launch').checked;
  if (shouldLaunch && invoke && state.installedDir) {
    try {
      await invoke('launch_app', { installDir: state.installedDir });
    } catch {
      // ignore launch failure on exit
    }
  }
  currentWindow?.close();
});

init();

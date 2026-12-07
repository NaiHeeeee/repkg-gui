const i18n = {
  zh: {
    tagline: 'Wallpaper Engine PKG 工具箱',
    navSteps: '安装步骤',
    installScopeLabel: '安装范围',
    minimizeBtn: '最小化',
    stepSetup: '安装配置',
    stepInstalling: '正在安装',
    stepDone: '安装完成',
    welcomeTitle: '安装 repkg-gui',
    scopeCurrentTitle: '仅为我安装',
    scopeCurrentSub: '无需管理员权限',
    scopeAllTitle: '为所有用户安装',
    scopeAllSub: '需要管理员权限',
    installPathLabel: '安装目录',
    browseBtn: '浏览...',
    createShortcuts: '创建桌面和开始菜单快捷方式',
    agreeLicense: '我已阅读并同意 MIT 许可协议',
    viewLicense: '查看协议',
    cancelBtn: '取消',
    installBtn: '立即安装',
    stagePreparing: '正在准备安装...',
    stageInstalling: '正在安装 repkg-gui...',
    stageInstallingElevated: '正在以管理员权限安装 repkg-gui...',
    stageDone: '安装已完成',
    targetDirLabel: '目标路径',
    doNotClose: '安装过程中请勿关闭窗口',
    doneTitle: '安装完成',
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
    repairHint: (version) => `检测到已安装相同版本 v${version}，本次安装将覆盖修复现有文件。`,
    downgradeHint: (oldVer, newVer) => `检测到已安装更新版本 v${oldVer}，继续安装将降级至 v${newVer}。`,
    spaceText: (req, free) => `所需 ${req} · 可用 ${free}`,
  },
  en: {
    tagline: 'Wallpaper Engine PKG Toolkit',
    navSteps: 'Installation steps',
    installScopeLabel: 'Install scope',
    minimizeBtn: 'Minimize',
    stepSetup: 'Configure',
    stepInstalling: 'Installing',
    stepDone: 'Completed',
    welcomeTitle: 'Install repkg-gui',
    scopeCurrentTitle: 'Just for me',
    scopeCurrentSub: 'No admin required',
    scopeAllTitle: 'For all users',
    scopeAllSub: 'Requires admin',
    installPathLabel: 'Install Location',
    browseBtn: 'Browse...',
    createShortcuts: 'Create Desktop and Start Menu shortcuts',
    agreeLicense: 'I accept the MIT License agreement',
    viewLicense: 'View License',
    cancelBtn: 'Cancel',
    installBtn: 'Install Now',
    stagePreparing: 'Preparing installation...',
    stageInstalling: 'Installing repkg-gui...',
    stageInstallingElevated: 'Installing repkg-gui with administrator privileges...',
    stageDone: 'Installation complete',
    targetDirLabel: 'Destination',
    doNotClose: 'Please keep this window open during installation',
    doneTitle: 'Installation Complete',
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
    repairHint: (version) => `v${version} is already installed. This setup will replace the existing files to repair it.`,
    downgradeHint: (oldVer, newVer) => `Newer version v${oldVer} detected. Continuing will downgrade to v${newVer}.`,
    spaceText: (req, free) => `Req ~${req} · Free ${free}`,
  },
};

const state = {
  lang: 'zh',
  version: '',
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
  diskSpaceSeq: 0,
  targetTimer: null,
  versionSeq: 0,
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

function compareVersions(left, right) {
  const parse = (version) => {
    const [core] = version.trim().replace(/^[vV]/, '').split('+', 1);
    const match = /^(\d+(?:\.\d+){0,3})(?:-(.+))?$/.exec(core);
    return match ? { numbers: match[1].split('.').map(Number), pre: match[2]?.split('.') } : null;
  };
  const a = parse(left);
  const b = parse(right);
  if (!a || !b) return Number(Boolean(a)) - Number(Boolean(b));
  for (let index = 0; index < 4; index++) {
    const difference = (a.numbers[index] ?? 0) - (b.numbers[index] ?? 0);
    if (difference) return Math.sign(difference);
  }
  if (!a.pre || !b.pre) return Number(!a.pre) - Number(!b.pre);
  for (let index = 0; index < Math.min(a.pre.length, b.pre.length); index++) {
    const x = a.pre[index];
    const y = b.pre[index];
    if (x === y) continue;
    const xNumeric = /^\d+$/.test(x);
    const yNumeric = /^\d+$/.test(y);
    if (xNumeric !== yNumeric) return xNumeric ? -1 : 1;
    if (xNumeric && x.length !== y.length) return Math.sign(x.length - y.length);
    return x < y ? -1 : 1;
  }
  return Math.sign(a.pre.length - b.pre.length);
}

function updateUpgradeBanner() {
  const banner = document.getElementById('upgrade-banner');
  const text = document.getElementById('upgrade-banner-text');
  const existing = state.existingVersion;
  banner.hidden = !existing || !state.version;
  if (!existing || !state.version) {
    text.textContent = '';
    return;
  }
  const dict = i18n[state.lang];
  const order = compareVersions(existing, state.version);
  const message = order < 0 ? dict.upgradeHint : order > 0 ? dict.downgradeHint : dict.repairHint;
  text.textContent = message(existing, state.version);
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

  document.querySelectorAll('[data-i18n-aria]').forEach((el) => {
    const key = el.getAttribute('data-i18n-aria');
    if (key && typeof dict[key] === 'string') {
      el.setAttribute('aria-label', dict[key]);
    }
  });

  document.querySelectorAll('[data-i18n-title]').forEach((el) => {
    const key = el.getAttribute('data-i18n-title');
    if (key && typeof dict[key] === 'string') {
      el.setAttribute('title', dict[key]);
    }
  });

  document.querySelectorAll('.lang-seg-btn').forEach((btn) => {
    const active = btn.dataset.lang === state.lang;
    btn.classList.toggle('is-selected', active);
    btn.setAttribute('aria-pressed', active ? 'true' : 'false');
  });

  updateUpgradeBanner();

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
  if (stage === 'installing_elevated') el.textContent = dict.stageInstallingElevated;
  else if (stage === 'installing') el.textContent = dict.stageInstalling;
  else if (stage === 'done') el.textContent = dict.stageDone;
  else el.textContent = dict.stagePreparing;
}

function updateProgressUI(percent, stage) {
  const indeterminate = stage === 'installing_elevated';
  const pct = indeterminate ? 0 : Math.max(0, Math.min(100, Number(percent) || 0));
  state.currentPercent = pct;

  const fill = document.getElementById('progress-fill');
  const track = document.getElementById('progress-track');
  const percentEl = document.getElementById('progress-percent-text');

  fill.style.setProperty('--progress', indeterminate ? '0.45' : (pct / 100).toFixed(4));
  if (indeterminate) {
    track.removeAttribute('aria-valuenow');
    percentEl.textContent = '...';
  } else {
    track.setAttribute('aria-valuenow', String(pct));
    percentEl.textContent = `${pct}%`;
  }

  if (stage) {
    updateStageLabel(stage);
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
  const trimmed = path.trim();
  if (!invoke || !trimmed) return;
  const seq = ++state.diskSpaceSeq;
  try {
    const freeBytes = await invoke('get_disk_free_space', { path: trimmed });
    if (seq !== state.diskSpaceSeq) return;
    state.freeBytes = freeBytes;
    updateSpaceMeta();
    syncInstallButtonState();
  } catch {
    // ignore transient invalid path while typing
  }
}

async function refreshInstallVersion(path, scope, seq) {
  const installDir = path.trim();
  if (!invoke || !installDir) return;
  try {
    const version = await invoke('detect_install_version', { installDir, installScope: scope });
    if (seq !== state.versionSeq) return;
    state.existingVersion = version ?? null;
    updateUpgradeBanner();
  } catch {
    // The banner stays hidden if the current destination cannot be probed.
  }
}

function refreshInstallTarget(path, delay = 0) {
  clearTimeout(state.targetTimer);
  state.diskSpaceSeq++;
  const seq = ++state.versionSeq;
  const scope = state.installScope;
  state.existingVersion = null;
  updateUpgradeBanner();
  const refresh = () => {
    void refreshDiskFreeSpace(path);
    void refreshInstallVersion(path, scope, seq);
  };
  if (delay) state.targetTimer = setTimeout(refresh, delay);
  else refresh();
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

async function init() {
  const year = Math.max(2024, new Date().getFullYear());
  document.getElementById('copyright-text').textContent = `Copyright © 2024-${year} NaiHe`;
  applyTranslations();

  if (listen) {
    await listen('install-progress', (event) => {
      const payload = event.payload || {};
      updateProgressUI(payload.percent, payload.stage);
    });
  }

  if (invoke) {
    try {
      const seq = state.versionSeq;
      const info = await invoke('get_installer_info');
      state.version = info.version || state.version;
      state.currentUserDir = info.currentUserDir || info.defaultDir || '';
      state.allUsersDir = info.allUsersDir || 'C:\\Program Files\\repkg-gui';
      if (seq === state.versionSeq) {
        state.existingVersion = info.existingVersion || null;
        state.installScope = info.defaultScope === 'allUsers' ? 'allUsers' : 'currentUser';
        state.freeBytes = info.freeBytes || 0;
        document.getElementById('install-dir-input').value = info.defaultDir || state.currentUserDir;
      }
      state.requiredBytes = info.requiredBytes || state.requiredBytes;

      const versionPill = document.getElementById('app-version');
      if (state.version) {
        versionPill.textContent = `v${state.version}`;
        versionPill.hidden = false;
      } else {
        versionPill.textContent = '';
        versionPill.hidden = true;
      }
      document.getElementById('scope-current-user').checked = state.installScope === 'currentUser';
      document.getElementById('scope-all-users').checked = state.installScope === 'allUsers';
      document.getElementById('install-uac-icon').hidden = state.installScope !== 'allUsers';
      document.getElementById('license-content').textContent = info.licenseText || '';
      applyTranslations();
    } catch (err) {
      document.getElementById('error-message-box').textContent = String(err);
      setView('error');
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
  radio.addEventListener('change', (e) => {
    const nextScope = e.target.value === 'allUsers' ? 'allUsers' : 'currentUser';
    state.installScope = nextScope;
    document.getElementById('install-uac-icon').hidden = nextScope !== 'allUsers';
    const nextDir = nextScope === 'allUsers' ? state.allUsersDir : state.currentUserDir;
    const input = document.getElementById('install-dir-input');
    if (nextDir) input.value = nextDir;
    syncInstallButtonState();
    refreshInstallTarget(input.value);
  });
});

document.getElementById('install-dir-input').addEventListener('input', (e) => {
  syncInstallButtonState();
  refreshInstallTarget(e.target.value, 150);
});

document.getElementById('btn-browse').addEventListener('click', async () => {
  if (!invoke) return;
  const input = document.getElementById('install-dir-input');
  try {
    const picked = await invoke('pick_install_dir', { currentDir: input.value });
    if (picked) {
      input.value = picked;
      syncInstallButtonState();
      refreshInstallTarget(picked);
    }
  } catch (err) {
    document.getElementById('error-message-box').textContent = String(err);
    setView('error');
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
    } catch (err) {
      document.getElementById('error-message-box').textContent = String(err);
      setView('error');
      return;
    }
  }
  currentWindow?.close();
});

init();

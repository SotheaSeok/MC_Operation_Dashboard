// MC Operation Dashboard - Windows app
// Shows http://<server>/mc-dashboard full screen, keeps the display awake,
// and updates itself from http://<server>/mc-app/latest.json.
const { app, BrowserWindow, Menu, powerSaveBlocker, ipcMain, dialog, shell, net } = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { spawn } = require('child_process');
const { Readable } = require('stream');
const { pipeline } = require('stream/promises');

const DEFAULTS = { server: '192.168.1.39:3000', machine: '', fullscreen: true, autostart: false };
const UPDATE_EVERY_MS = 30 * 60 * 1000;     // check the server for a new version every 30 minutes
const RETRY_MS = 10 * 1000;                 // retry the dashboard every 10 s while the server is unreachable

let win = null, settingsWin = null, cfg = null;
let updating = false, updatePromptOpen = false, snoozeUntil = 0;

// ------------------------------------------------------------------ settings file
const cfgFile = () => path.join(app.getPath('userData'), 'config.json');
function loadCfg() {
  try { return { ...DEFAULTS, ...JSON.parse(fs.readFileSync(cfgFile(), 'utf8')) }; }
  catch (e) { return { ...DEFAULTS }; }
}
function saveCfg(c) {
  fs.mkdirSync(path.dirname(cfgFile()), { recursive: true });
  fs.writeFileSync(cfgFile(), JSON.stringify(c, null, 2));
}
// "192.168.1.39:3000", "http://host:3000/" -> "http://192.168.1.39:3000"
function baseUrl(server) {
  let s = String(server || DEFAULTS.server).trim().replace(/\/+$/, '');
  if (!/^https?:\/\//i.test(s)) s = 'http://' + s;
  return s;
}
function dashUrl() {
  const u = new URL('/mc-dashboard', baseUrl(cfg.server));
  u.searchParams.set('tv', '1');
  if (String(cfg.machine || '').trim()) u.searchParams.set('code', String(cfg.machine).trim());
  return u.toString();
}

// ------------------------------------------------------------------ windows
function loadDashboard() {
  if (!win) return;
  win.loadURL(dashUrl()).catch(() => {});   // failures are handled in did-fail-load
}
function showError(desc) {
  if (!win) return;
  win.loadFile(path.join(__dirname, 'error.html'), {
    query: { server: baseUrl(cfg.server), err: String(desc || ''), retry: String(RETRY_MS / 1000) }
  });
}

function createWindow() {
  win = new BrowserWindow({
    width: 1280, height: 800, minWidth: 640, minHeight: 400,
    backgroundColor: '#030a13',
    title: 'MC Operation Dashboard',
    icon: path.join(__dirname, 'icon.png'),
    fullscreen: !!cfg.fullscreen,
    autoHideMenuBar: true,
    show: false,
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, sandbox: true }
  });
  win.setMenuBarVisibility(false);
  win.once('ready-to-show', () => win.show());

  win.webContents.on('did-fail-load', (e, code, desc, url, isMainFrame) => {
    if (!isMainFrame || code === -3) return;               // -3 = aborted by a newer navigation
    showError(desc + ' (' + code + ')');
  });
  win.webContents.on('did-navigate', (e, url, status) => {
    if (status >= 400 && /^https?:/i.test(url)) showError('Server answered HTTP ' + status);
  });
  // Links to other hosts open in the normal browser; pages on the server stay in the app
  win.webContents.setWindowOpenHandler(({ url }) => { shell.openExternal(url); return { action: 'deny' }; });
  win.webContents.on('will-navigate', (e, url) => {
    try {
      if (url.startsWith('file:')) return;
      if (new URL(url).host !== new URL(baseUrl(cfg.server)).host) { e.preventDefault(); shell.openExternal(url); }
    } catch (err) {}
  });

  // Keyboard: F2 / Ctrl+, settings, F5 reload, F11 full screen, Esc leaves full screen, Ctrl+U check update
  win.webContents.on('before-input-event', (e, input) => {
    if (input.type !== 'keyDown') return;
    const k = input.key;
    if (k === 'F2' || (input.control && k === ',')) { e.preventDefault(); openSettings(); }
    else if (k === 'F5') { e.preventDefault(); loadDashboard(); }
    else if (k === 'F11') { e.preventDefault(); win.setFullScreen(!win.isFullScreen()); }
    else if (k === 'Escape' && win.isFullScreen()) { win.setFullScreen(false); }
    else if (input.control && (k === 'u' || k === 'U')) { e.preventDefault(); checkUpdate(true); }
    else if (input.control && input.shift && (k === 'I' || k === 'i')) { win.webContents.toggleDevTools(); }
  });
  // Right click (or long press on a touch screen) opens the app menu
  win.webContents.on('context-menu', () => appMenu().popup({ window: win }));

  win.on('closed', () => { win = null; });
  loadDashboard();
}

function appMenu() {
  return Menu.buildFromTemplate([
    { label: 'Settings...  (F2)', click: openSettings },
    { label: 'Reload  (F5)', click: loadDashboard },
    { label: 'Full screen  (F11)', type: 'checkbox', checked: !!(win && win.isFullScreen()), click: () => win && win.setFullScreen(!win.isFullScreen()) },
    { type: 'separator' },
    { label: 'Check for update  (Ctrl+U)', click: () => checkUpdate(true) },
    { label: 'Version ' + app.getVersion(), enabled: false },
    { type: 'separator' },
    { label: 'Exit', click: () => app.quit() }
  ]);
}

function openSettings() {
  if (settingsWin) { settingsWin.focus(); return; }
  settingsWin = new BrowserWindow({
    width: 520, height: 560, resizable: false, minimizable: false, maximizable: false,
    parent: win || undefined, modal: !!win,
    title: 'Settings', backgroundColor: '#0a192f', autoHideMenuBar: true,
    icon: path.join(__dirname, 'icon.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, sandbox: true }
  });
  settingsWin.setMenu(null);
  settingsWin.loadFile(path.join(__dirname, 'settings.html'));
  settingsWin.on('closed', () => { settingsWin = null; });
}

// ------------------------------------------------------------------ IPC (settings + error page)
const fromLocalPage = e => { try { return e.senderFrame && e.senderFrame.url.startsWith('file:'); } catch (err) { return false; } };

ipcMain.handle('cfg:get', () => ({ ...cfg, version: app.getVersion(), defaults: DEFAULTS }));
ipcMain.handle('cfg:save', (e, c) => {
  if (!fromLocalPage(e)) return { ok: false };
  cfg = {
    ...cfg,
    server: String(c.server || '').trim() || DEFAULTS.server,
    machine: String(c.machine || '').replace(/[^0-9]/g, ''),
    fullscreen: !!c.fullscreen,
    autostart: !!c.autostart
  };
  saveCfg(cfg);
  try { app.setLoginItemSettings({ openAtLogin: cfg.autostart }); } catch (err) {}
  if (win) { win.setFullScreen(cfg.fullscreen); loadDashboard(); }
  if (settingsWin) settingsWin.close();
  return { ok: true };
});
ipcMain.handle('cfg:test', async (e, server) => {
  try {
    const r = await net.fetch(new URL('/mc-dashboard', baseUrl(server)).toString(), { cache: 'no-store', signal: AbortSignal.timeout(6000) });
    return { ok: r.ok, status: r.status };
  } catch (err) { return { ok: false, error: err.message }; }
});
ipcMain.handle('app:retry', () => { loadDashboard(); });
ipcMain.handle('app:settings', () => { openSettings(); });
ipcMain.handle('app:update', () => checkUpdate(true));

// ------------------------------------------------------------------ self update
// latest.json on the server:  { "windows": { "version": "1.0.5", "file": "windows/MC_Operation_Dashboard-Setup-1.0.5.exe", "notes": "" }, "android": {...} }
function isNewer(a, b) {
  const pa = String(a).split('.').map(n => parseInt(n, 10) || 0), pb = String(b).split('.').map(n => parseInt(n, 10) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    if ((pa[i] || 0) !== (pb[i] || 0)) return (pa[i] || 0) > (pb[i] || 0);
  }
  return false;
}

async function checkUpdate(manual) {
  if (updating || updatePromptOpen) return;
  if (!manual && Date.now() < snoozeUntil) return;
  const parent = win || undefined;
  let info;
  try {
    const r = await net.fetch(new URL('/mc-app/latest.json', baseUrl(cfg.server)).toString(), { cache: 'no-store', signal: AbortSignal.timeout(8000) });
    if (!r.ok) throw new Error('HTTP ' + r.status);
    info = (await r.json()).windows;
    if (!info || !info.version || !info.file) throw new Error('No Windows version published on the server yet');
  } catch (err) {
    if (manual) dialog.showMessageBox(parent, { type: 'warning', title: 'Update', message: 'Could not check for updates.', detail: err.message });
    return;
  }
  if (!isNewer(info.version, app.getVersion())) {
    if (manual) dialog.showMessageBox(parent, { type: 'info', title: 'Update', message: 'You have the latest version (' + app.getVersion() + ').' });
    return;
  }
  updatePromptOpen = true;
  const ans = await dialog.showMessageBox(parent, {
    type: 'info', title: 'Update available',
    message: 'A new version ' + info.version + ' is available.',
    detail: 'Installed: ' + app.getVersion() + (info.notes ? '\n\n' + info.notes : '') + '\n\nThe app will close, update and start again.',
    buttons: ['Update now', 'Later'], defaultId: 0, cancelId: 1
  });
  updatePromptOpen = false;
  if (ans.response !== 0) { snoozeUntil = Date.now() + 6 * 60 * 60 * 1000; return; }
  await downloadAndInstall(info);
}

async function downloadAndInstall(info) {
  updating = true;
  const url = new URL(info.file, new URL('/mc-app/', baseUrl(cfg.server))).toString();
  const file = path.join(os.tmpdir(), 'MC_Operation_Dashboard-Setup-' + info.version + '.exe');
  try {
    const r = await net.fetch(url, { cache: 'no-store' });
    if (!r.ok || !r.body) throw new Error('HTTP ' + r.status);
    const total = Number(r.headers.get('content-length')) || 0;
    let got = 0;
    const body = Readable.fromWeb(r.body);
    body.on('data', chunk => {
      got += chunk.length;
      if (win && total) win.setProgressBar(got / total);
      if (win && total) win.setTitle('Downloading update... ' + Math.round(got * 100 / total) + '%');
    });
    await pipeline(body, fs.createWriteStream(file));
    if (total && got !== total) throw new Error('Download incomplete');
    if (win) { win.setProgressBar(-1); win.setTitle('MC Operation Dashboard'); }
    // Silent per-user install, then the installer starts the new version (--force-run)
    spawn(file, ['/S', '--force-run'], { detached: true, stdio: 'ignore' }).unref();
    setTimeout(() => app.quit(), 500);
  } catch (err) {
    updating = false;
    if (win) { win.setProgressBar(-1); win.setTitle('MC Operation Dashboard'); }
    dialog.showMessageBox(win || undefined, { type: 'error', title: 'Update', message: 'Update failed.', detail: err.message + '\n' + url });
  }
}

// ------------------------------------------------------------------ start
if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
  app.whenReady().then(() => {
    cfg = loadCfg();
    Menu.setApplicationMenu(null);
    powerSaveBlocker.start('prevent-display-sleep');   // screen stays on while the app is open
    createWindow();
    setTimeout(() => checkUpdate(false), 15 * 1000);
    setInterval(() => checkUpdate(false), UPDATE_EVERY_MS);
  });
  app.on('window-all-closed', () => app.quit());
}

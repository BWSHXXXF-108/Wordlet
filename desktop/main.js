'use strict';
const { app, BrowserWindow, Tray, Menu, ipcMain, screen, nativeImage, nativeTheme, dialog, clipboard } = require('electron');
const path = require('path');
const fs = require('fs');
const { Store } = require('./store');

const R = (...p) => path.join(__dirname, 'renderer', ...p);
const PRELOAD = path.join(__dirname, 'preload.js');
const startHidden = process.argv.includes('--hidden');
const SIZES = [46, 54, 62];
const MARGIN = 24; // transparent room around the search window for its shadow

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) app.quit();

let store, main, bubble, panel, tray;
let quitting = false;
let panelOpen = false;
let drag = null;
let snapTimer = null;

function log(msg) {
  try {
    const f = path.join(app.getPath('userData'), 'wordlet.log');
    try { if (fs.statSync(f).size > 200000) fs.writeFileSync(f, ''); } catch (e) { /* no file yet */ }
    fs.appendFileSync(f, new Date().toISOString() + '  ' + msg + '\n');
  } catch (e) { /* ignore */ }
}
const bubbleSend = (ch) => { if (bubble && !bubble.isDestroyed()) bubble.webContents.send(ch); };
const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
function resolved() {
  const t = store.get('theme');
  if (t === 'light') return 'light';
  if (t === 'auto') return nativeTheme.shouldUseDarkColors ? 'dark' : 'light';
  return 'dark';
}
// Accent hue shift in degrees: 0 is the default blue, the slider runs -180..180.
const accentHue = () => clamp(Math.round(Number(store.get('accentHue')) || 0), -180, 180);
// Window chrome (title-bar overlay + background) follows the same hue shift.
const hslHex = (h, s, l) => {
  h = (((h % 360) + 360) % 360) / 360; s /= 100; l /= 100;
  const f = n => {
    const k = (n + h * 12) % 12, a = s * Math.min(l, 1 - l);
    return Math.round(255 * (l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1)))).toString(16).padStart(2, '0');
  };
  return '#' + f(0) + f(8) + f(4);
};
const chromeColors = dark => dark
  ? { bg: hslHex(226 + accentHue(), 74, 8), symbol: hslHex(217 + accentHue(), 100, 97) }
  : { bg: hslHex(213 + accentHue(), 100, 94), symbol: hslHex(220 + accentHue(), 72, 14) };
const overlay = dark => ({ color: chromeColors(dark).bg, symbolColor: chromeColors(dark).symbol, height: 38 });
// Tray + window icons are image assets, so rotate their pixels by the same hue.
const iconCache = {};
function rotatedIcon(file, size) {
  const key = file + ':' + size;
  if (!iconCache[key]) {
    const img = nativeImage.createFromPath(file).resize({ width: size, height: size });
    iconCache[key] = { size: img.getSize(), bitmap: Buffer.from(img.getBitmap()) };
  }
  const { size: sz, bitmap } = iconCache[key];
  const out = Buffer.from(bitmap);
  const a = accentHue() * Math.PI / 180, c = Math.cos(a), n = Math.sin(a);
  const m = [
    0.213 + c * 0.787 - n * 0.213, 0.715 - c * 0.715 - n * 0.715, 0.072 - c * 0.072 + n * 0.928,
    0.213 - c * 0.213 + n * 0.143, 0.715 + c * 0.285 + n * 0.140, 0.072 - c * 0.072 - n * 0.283,
    0.213 - c * 0.213 - n * 0.787, 0.715 - c * 0.715 + n * 0.715, 0.072 + c * 0.928 + n * 0.072
  ];
  for (let i = 0; i < out.length; i += 4) { // bitmap is BGRA
    const b = bitmap[i], g = bitmap[i + 1], r = bitmap[i + 2];
    out[i]     = Math.max(0, Math.min(255, m[6] * r + m[7] * g + m[8] * b));
    out[i + 1] = Math.max(0, Math.min(255, m[3] * r + m[4] * g + m[5] * b));
    out[i + 2] = Math.max(0, Math.min(255, m[0] * r + m[1] * g + m[2] * b));
  }
  return nativeImage.createFromBitmap(out, { width: sz.width, height: sz.height });
}
function broadcast(ch, data) {
  for (const w of [main, bubble, panel]) if (w && !w.isDestroyed()) w.webContents.send(ch, data);
}
function snapshot() {
  return {
    theme: resolved(), version: app.getVersion(),
    settings: { theme: store.get('theme'), accentHue: accentHue(), idle: store.get('idle'), size: store.get('size'), bubbleOn: store.get('bubbleOn'), openAtLogin: store.get('openAtLogin'), refinePrompt: store.get('refinePrompt') || '', refinePromptVersion: store.get('refinePromptVersion') || 0, lastPanelTab: store.get('lastPanelTab') === 1 ? 1 : 0 }
  };
}
function whenLoaded(win, fn) {
  if (win.webContents.isLoading()) win.webContents.once('did-finish-load', fn); else fn();
}

// ───────────── main window ─────────────
function createMain() {
  const dark = resolved() === 'dark';
  const wa = screen.getPrimaryDisplay().workArea;
  main = new BrowserWindow({
    width: 480, height: Math.min(780, wa.height - 24), minWidth: 400, minHeight: 540, show: false,
    backgroundColor: chromeColors(dark).bg, title: 'Wordlet', icon: rotatedIcon(R('assets', 'logo.png'), 64),
    titleBarStyle: 'hidden', titleBarOverlay: overlay(dark),
    webPreferences: { preload: PRELOAD, contextIsolation: true, webviewTag: true }
  });
  main.loadFile(R('app.html'));
  main.once('ready-to-show', () => { if (!startHidden) main.show(); });
  main.on('close', e => { if (!quitting) { e.preventDefault(); main.hide(); } });
  main.on('closed', () => { main = null; });
}
function showMain() {
  if (!main || main.isDestroyed()) createMain();
  main.show();
  main.focus();
}

// ───────────── tray ─────────────
function createTray() {
  tray = new Tray(rotatedIcon(R('assets', 'tray.png'), 16));
  tray.setToolTip('Wordlet');
  tray.on('click', showMain);
  updateTray();
}
function updateTray() {
  if (!tray) return;
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Open Wordlet', click: showMain },
    { label: store.get('bubbleOn') ? 'Turn bubble off' : 'Turn bubble on', click: () => setBubble(!store.get('bubbleOn')) },
    { type: 'separator' },
    { label: 'Quit Wordlet', click: () => { quitting = true; app.quit(); } }
  ]));
}

// ───────────── floating bubble ─────────────
const bubbleWin = () => SIZES[store.get('size')] + 32; // bubble + room for its glow
function onScreen(x, y, s) {
  return screen.getAllDisplays().some(d => {
    const a = d.workArea;
    return x >= a.x - 4 && y >= a.y - 4 && x + s <= a.x + a.width + 4 && y + s <= a.y + a.height + 4;
  });
}
function createBubble() {
  const s = bubbleWin();
  const wa = screen.getPrimaryDisplay().workArea;
  let x = store.get('bx');
  let y = store.get('by');
  if (x < 0 || y < 0 || !onScreen(x, y, s)) { x = wa.x + wa.width - s; y = wa.y + Math.round(wa.height * 0.4); }
  bubble = new BrowserWindow({
    width: s, height: s, x, y, show: false, frame: false, transparent: true, resizable: false,
    alwaysOnTop: true, skipTaskbar: true, focusable: false, hasShadow: false,
    webPreferences: { preload: PRELOAD, contextIsolation: true, backgroundThrottling: false }
  });
  bubble.setAlwaysOnTop(true, 'screen-saver');
  bubble.loadFile(R('bubble.html'));
  bubble.once('ready-to-show', () => bubble && bubble.showInactive());
  bubble.on('closed', () => { bubble = null; });
}
function setBubble(on) {
  store.set('bubbleOn', on);
  if (on) {
    if (!bubble || bubble.isDestroyed()) createBubble(); else bubbleSend('bubble:pop');
  } else {
    closePanelNow();
    if (bubble && !bubble.isDestroyed()) bubble.destroy();
    bubble = null;
  }
  broadcast('state', snapshot());
  updateTray();
}
function stopSnap() { if (snapTimer) { clearInterval(snapTimer); snapTimer = null; } }
function snap() {
  if (!bubble) return;
  const b = bubble.getBounds();
  const a = screen.getDisplayMatching(b).workArea;
  const tx = b.x + b.width / 2 < a.x + a.width / 2 ? a.x : a.x + a.width - b.width;
  const ty = clamp(b.y, a.y, a.y + a.height - b.height);
  const x0 = b.x, y0 = b.y, t0 = Date.now();
  stopSnap();
  snapTimer = setInterval(() => {
    if (!bubble || bubble.isDestroyed()) { stopSnap(); return; }
    let k = Math.min(1, (Date.now() - t0) / 240);
    k = 1 - Math.pow(1 - k, 3);
    bubble.setBounds({ x: Math.round(x0 + (tx - x0) * k), y: Math.round(y0 + (ty - y0) * k), width: b.width, height: b.height });
    if (k >= 1) { stopSnap(); store.set('bx', tx); store.set('by', ty); }
  }, 16);
}
ipcMain.on('bubble:down', () => {
  if (!bubble) return;
  const b = bubble.getBounds();
  drag = { x: b.x, y: b.y, w: b.width, h: b.height };
  stopSnap();
});
ipcMain.on('bubble:move', (_e, d) => {
  if (bubble && drag) bubble.setBounds({ x: Math.round(drag.x + d.dx), y: Math.round(drag.y + d.dy), width: drag.w, height: drag.h });
});
ipcMain.on('bubble:up', (_e, moved) => {
  drag = null;
  if (!bubble) return;
  if (moved) snap(); else togglePanel();
});

// ───────────── search window ─────────────
function panelSize() {
  const wa = screen.getPrimaryDisplay().workArea;
  return { w: 460 + MARGIN * 2, h: Math.min(720, wa.height - 40) + MARGIN * 2 };
}
function ensurePanel() {
  if (panel && !panel.isDestroyed()) return;
  const s = panelSize();
  panel = new BrowserWindow({
    width: s.w, height: s.h, show: false, frame: false, transparent: true, resizable: false,
    alwaysOnTop: true, skipTaskbar: true, hasShadow: false,
    webPreferences: { preload: PRELOAD, contextIsolation: true, webviewTag: true, backgroundThrottling: false }
  });
  panel.setAlwaysOnTop(true, 'screen-saver');
  panel.loadFile(R('panel.html'));
  panel.on('closed', () => { panel = null; panelOpen = false; });
  // Clicking anywhere outside dismisses the panel; the click itself
  // still lands on the app underneath (blur, not a blocking layer).
  panel.on('blur', () => {
    if (panelOpen && panel && !panel.isDestroyed() && panel.isVisible()) panel.webContents.send('panel:request-close');
  });
}
let prepTimer = null;
function openPanel() {
  ensurePanel();
  if (panelOpen && panel.isVisible()) return;
  panelOpen = false; // a previous open that never finished must not block a new one
  log('open panel');
  const s = panelSize();
  const b = bubble && !bubble.isDestroyed() ? bubble.getBounds() : null;
  const wa = (b ? screen.getDisplayMatching(b) : screen.getPrimaryDisplay()).workArea;
  const vw = s.w - MARGIN * 2;
  const vh = s.h - MARGIN * 2;
  let vx, vy;
  if (b) {
    const onRight = b.x + b.width / 2 > wa.x + wa.width / 2;
    vx = onRight ? b.x - vw - 10 : b.x + b.width + 10;
    vy = b.y + b.height / 2 - vh / 2;
  } else {
    vx = wa.x + (wa.width - vw) / 2;
    vy = wa.y + (wa.height - vh) / 2;
  }
  vx = clamp(vx, wa.x + 8, wa.x + wa.width - vw - 8);
  vy = clamp(vy, wa.y + 8, wa.y + wa.height - vh - 8);
  const wx = Math.round(vx - MARGIN);
  const wy = Math.round(vy - MARGIN);
  panel.setBounds({ x: wx, y: wy, width: s.w, height: s.h });
  const ox = b ? b.x + b.width / 2 - wx : s.w / 2;
  const oy = b ? b.y + b.height / 2 - wy : s.h / 2;
  panelOpen = true;
  whenLoaded(panel, () => panel.webContents.send('panel:prepare', { ox, oy, theme: resolved(), accentHue: accentHue(), margin: MARGIN, lastPanelTab: store.get('lastPanelTab') === 1 ? 1 : 0 }));
  // if the page never answers, show the window anyway instead of getting stuck
  clearTimeout(prepTimer);
  prepTimer = setTimeout(() => { log('prepare timeout'); showPanelNow(); }, 1500);
}
function showPanelNow() {
  clearTimeout(prepTimer);
  if (!panel || panel.isDestroyed() || !panelOpen || panel.isVisible()) return;
  panel.show();
  panel.focus();
  panel.webContents.send('panel:open');
  bubbleSend('bubble:hide');
}
// The window is only shown once the page inside is invisible, so nothing flashes.
ipcMain.on('panel:prepared', () => { log('panel prepared'); showPanelNow(); });
ipcMain.on('panel:hidden', () => {
  log('panel hidden');
  clearTimeout(prepTimer);
  if (panel && !panel.isDestroyed()) panel.hide();
  panelOpen = false;
  bubbleSend('bubble:pop');
});
function togglePanel() {
  log('bubble click, panel visible=' + !!(panel && !panel.isDestroyed() && panel.isVisible()));
  if (panelOpen && panel && !panel.isDestroyed() && panel.isVisible()) panel.webContents.send('panel:request-close');
  else openPanel();
}
function closePanelNow() {
  clearTimeout(prepTimer);
  if (panel && !panel.isDestroyed()) panel.hide();
  panelOpen = false;
  bubbleSend('bubble:pop');
}

// ───────────── web content safety ─────────────
app.on('web-contents-created', (_e, contents) => {
  contents.on('will-attach-webview', (_ev, webPreferences) => {
    delete webPreferences.preload;
    webPreferences.nodeIntegration = false;
    webPreferences.contextIsolation = true;
  });
  contents.on('did-attach-webview', (_ev, wc) => {
    wc.setWindowOpenHandler(({ url }) => { wc.loadURL(url); return { action: 'deny' }; });
  });
});

// ───────────── IPC ─────────────
ipcMain.handle('app:state', () => snapshot());
ipcMain.handle('settings:set', (_e, k, v) => {
  if (!['theme', 'accentHue', 'idle', 'size', 'openAtLogin', 'refinePrompt', 'lastPanelTab'].includes(k)) return snapshot();
  if (k === 'refinePrompt') { v = String(v || '').slice(0, 8000); store.set('refinePromptVersion', (store.get('refinePromptVersion') || 0) + 1); }
  if (k === 'accentHue') v = clamp(Math.round(Number(v) || 0), -180, 180);
  if (k === 'lastPanelTab') v = v === 1 ? 1 : 0;
  store.set(k, v);
  if (k === 'theme' || k === 'accentHue') {
    const dark = resolved() === 'dark';
    if (main && !main.isDestroyed()) {
      main.setBackgroundColor(chromeColors(dark).bg);
      try { main.setTitleBarOverlay(overlay(dark)); } catch (e) { /* ignore */ }
      if (k === 'accentHue') main.setIcon(rotatedIcon(R('assets', 'logo.png'), 64));
    }
    if (k === 'accentHue' && tray) tray.setImage(rotatedIcon(R('assets', 'tray.png'), 16));
  }
  if (k === 'size' && store.get('bubbleOn') && bubble) {
    closePanelNow();
    bubble.destroy();
    bubble = null;
    createBubble();
  }
  if (k === 'openAtLogin' && app.isPackaged) app.setLoginItemSettings({ openAtLogin: !!v, args: ['--hidden'] });
  broadcast('state', snapshot());
  return snapshot();
});
ipcMain.handle('clipboard:read', () => clipboard.readText());
ipcMain.handle('clipboard:write', (_e, t) => { clipboard.writeText(String(t || '')); return true; });
ipcMain.handle('bubble:toggle', () => { setBubble(!store.get('bubbleOn')); return store.get('bubbleOn'); });

ipcMain.handle('history:list', () => store.list());
ipcMain.handle('history:add', (_e, w) => { const rec = store.add(w); broadcast('history:changed'); return rec; });
ipcMain.handle('history:remove', (_e, w) => { store.remove(w); broadcast('history:changed'); return true; });
ipcMain.handle('history:clear', () => { store.clear(); broadcast('history:changed'); return true; });
ipcMain.handle('history:export', async () => {
  const n = store.list().length;
  if (!n) return { ok: false, empty: true };
  const stamp = new Date().toISOString().slice(0, 10);
  const r = await dialog.showSaveDialog(main, {
    title: 'Export history',
    defaultPath: path.join(app.getPath('documents'), 'wordlet-history-' + stamp + '.json'),
    filters: [{ name: 'Wordlet history', extensions: ['json'] }]
  });
  if (r.canceled || !r.filePath) return { ok: false, canceled: true };
  try { fs.writeFileSync(r.filePath, store.exportJson(), 'utf8'); } catch (e) { return { ok: false, error: 'write' }; }
  return { ok: true, count: n };
});
ipcMain.handle('history:import', async () => {
  const r = await dialog.showOpenDialog(main, {
    title: 'Import history', properties: ['openFile'],
    filters: [{ name: 'Wordlet history', extensions: ['json'] }, { name: 'All files', extensions: ['*'] }]
  });
  if (r.canceled || !r.filePaths[0]) return { ok: false, canceled: true };
  try {
    const file = r.filePaths[0];
    if (fs.statSync(file).size > 5000000) return { ok: false, error: 'big' };
    const res = store.importAny(fs.readFileSync(file, 'utf8'));
    if (!res) return { ok: false, error: 'format' };
    broadcast('history:changed');
    return Object.assign({ ok: true }, res);
  } catch (e) { return { ok: false, error: 'read' }; }
});

// ───────────── start ─────────────
app.on('second-instance', showMain);
app.on('before-quit', () => { quitting = true; });
app.on('window-all-closed', () => { /* stay in the tray */ });

app.whenReady().then(() => {
  if (!gotLock) return;
  Menu.setApplicationMenu(null);
  store = new Store(app.getPath('userData'));
  createMain();
  createTray();
  if (store.get('bubbleOn')) setBubble(true);
  nativeTheme.on('updated', () => { if (store.get('theme') === 'auto') broadcast('state', snapshot()); });
});

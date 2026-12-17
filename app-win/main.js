'use strict';
const { app, BrowserWindow, ipcMain, session, shell, clipboard, dialog } = require('electron');
const path = require('path');
const fs = require('fs');

const HOME = 'https://sprx.us.ci/';
let win = null;

const storePath = () => path.join(app.getPath('userData'), 'sprx-store.json');

function readStore() {
  try { return JSON.parse(fs.readFileSync(storePath(), 'utf8')) || {}; } catch (e) { return {}; }
}
function writeStore(obj) {
  try { fs.writeFileSync(storePath(), JSON.stringify(obj, null, 1)); } catch (e) {}
}
function mergeStore(patch) {
  const cur = readStore();
  const next = Object.assign({}, cur, patch || {});
  writeStore(next);
  return next;
}

function createWindow() {
  win = new BrowserWindow({
    width: 1200,
    height: 820,
    minWidth: 720,
    minHeight: 480,
    backgroundColor: '#ffffff',
    title: 'Sprx',
    autoHideMenuBar: true,
    icon: path.join(__dirname, 'assets', 'sprx_256.png'),
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      webviewTag: true,
      spellcheck: false
    }
  });

  win.loadFile(path.join(__dirname, 'ui', 'index.html'));

  win.webContents.setWindowOpenHandler(({ url }) => {
    if (win && !win.isDestroyed()) win.webContents.send('open-url', url);
    return { action: 'deny' };
  });

  win.on('closed', () => { win = null; });
}

// 权限询问 + 私有协议处理（对所有 webContents 生效，含 webview 标签）
const PERM_NAMES = {
  media: '摄像头 / 麦克风', geolocation: '地理位置', notifications: '通知',
  'clipboard-read': '读取剪贴板', 'clipboard-sanitized-write': '写入剪贴板',
  midi: 'MIDI 设备', midiSysex: 'MIDI 设备', openExternal: '打开外部应用',
  pointerLock: '鼠标锁定', fullscreen: '全屏', 'display-capture': '屏幕共享',
  'mediaKeySystem': '受保护媒体（DRM）'
};

app.on('web-contents-created', (ev, contents) => {
  const ses = contents.session;
  try {
    ses.setPermissionRequestHandler((wc, permission, callback, details) => {
      const label = PERM_NAMES[permission] || permission;
      const origin = (details && details.requestingUrl) || (wc && wc.getURL && wc.getURL()) || '';
      dialog.showMessageBox(win || BrowserWindow.getFocusedWindow(), {
        type: 'question',
        title: 'Sprx · 权限请求',
        message: '站点请求权限：' + label,
        detail: origin + '\n\n是否允许？',
        buttons: ['允许', '拒绝'],
        defaultId: 1,
        cancelId: 1,
        noLink: true
      }).then((r) => callback(r.response === 0)).catch(() => callback(false));
    });
    ses.setPermissionCheckHandler((wc, permission) => {
      return Object.prototype.hasOwnProperty.call(PERM_NAMES, permission);
    });
  } catch (e) {}

  // 非 http/https 协议（mailto: tel: weixin:// thunder:// 等）交给系统处理
  contents.on('will-navigate', (e, url) => {
    if (!/^(https?|file|about|data|blob|devtools):/i.test(url)) {
      e.preventDefault();
      try { shell.openExternal(url); } catch (err) {}
    }
  });
});

app.whenReady().then(() => {
  const ses = session.defaultSession;
  ses.setUserAgent(ses.getUserAgent().replace(/ Electron\/[\d.]+/, ''));
  const confirmedDl = new Set();
  const pendingName = new Map();
  ses.on('will-download', (event, item) => {
    const url = item.getURL();
    const dir = app.getPath('downloads');
    if (!confirmedDl.has(url)) {
      event.preventDefault();
      if (win && !win.isDestroyed()) win.webContents.send('dl-confirm', { url: url, filename: pendingName.get(url) || item.getFilename() });
      return;
    }
    confirmedDl.delete(url);
    const name = pendingName.get(url) || item.getFilename();
    pendingName.delete(url);
    const target = path.join(dir, name);
    item.setSavePath(target);
    item.once('done', (e, state) => {
      if (state === 'completed') {
        const st = readStore();
        const list = Array.isArray(st.downloads) ? st.downloads : [];
        list.unshift({ name: name, path: target, size: item.getTotalBytes(), at: Date.now(), url: url });
        mergeStore({ downloads: list.slice(0, 500) });
        if (win && !win.isDestroyed()) win.webContents.send('download-done', name);
      }
    });
  });
  ipcMain.handle('dl:confirm', (e, { url, name }) => {
    const u = String(url || '');
    if (!/^https?:\/\//i.test(u)) return { ok: false, error: '链接不合法' };
    if (name) pendingName.set(u, String(name).replace(/[\\/:*?"<>|]/g, '_'));
    confirmedDl.add(u);
    ses.downloadURL(u);
    return { ok: true };
  });
  ipcMain.handle('dl:new', (e, { url, name }) => {
    const u = String(url || '');
    if (!/^https?:\/\//i.test(u)) return { ok: false, error: '链接不合法' };
    if (name) pendingName.set(u, String(name).replace(/[\\/:*?"<>|]/g, '_'));
    confirmedDl.add(u);
    ses.downloadURL(u);
    return { ok: true };
  });
  ipcMain.handle('dl:deleteFile', (e, p0) => {
    try { fs.unlinkSync(String(p0 || '')); return { ok: true }; } catch (err) { return { ok: false, error: String(err.message || err) }; }
  });
  ipcMain.handle('dl:showInFolder', (e, p0) => { try { shell.showItemInFolder(String(p0 || '')); } catch (err) {} return true; });
  createWindow();
  app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });
});

app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });

ipcMain.handle('store:get', () => readStore());
ipcMain.handle('store:set', (e, patch) => mergeStore(patch));
ipcMain.handle('store:clear', () => { writeStore({}); return {}; });

ipcMain.handle('clipboard:write', (e, text) => { clipboard.writeText(String(text || '')); return true; });

ipcMain.handle('app:info', () => ({
  version: app.getVersion(),
  electron: process.versions.electron,
  chrome: process.versions.chrome,
  platform: process.platform
}));

ipcMain.handle('win:min', () => { if (win) win.minimize(); });
ipcMain.handle('win:max', () => { if (win) (win.isMaximized() ? win.unmaximize() : win.maximize()); });
ipcMain.handle('win:close', () => { if (win) win.close(); });

ipcMain.handle('open:external', (e, url) => {
  const s = String(url || '');
  if (/^https?:\/\//i.test(s)) shell.openExternal(s);
  return true;
});

ipcMain.handle('dialog:openFile', async (e, opts) => {
  const r = await dialog.showOpenDialog(win, opts || { properties: ['openFile'] });
  return r.canceled ? null : r.filePaths[0];
});

ipcMain.handle('api:fetch', async (e, { url, method, headers, body }) => {
  const s = String(url || '');
  if (!/^https?:\/\//i.test(s)) return { ok: false, error: 'url 不允许' };
  return new Promise((resolve) => {
    let u;
    try { u = new URL(s); } catch (err) { return resolve({ ok: false, error: 'bad url' }); }
    const mod = u.protocol === 'http:' ? require('http') : require('https');
    const payload = body != null ? (typeof body === 'string' ? body : JSON.stringify(body)) : null;
    const h = Object.assign({ 'user-agent': 'Sprx/1.0 (Windows)' }, headers || {});
    if (payload) h['content-length'] = Buffer.byteLength(payload);
    const req = mod.request({
      protocol: u.protocol,
      hostname: u.hostname,
      port: u.port || (u.protocol === 'http:' ? 80 : 443),
      path: u.pathname + (u.search || ''),
      method: method || 'GET',
      headers: h,
      timeout: 15000
    }, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8');
        let json = null;
        try { json = JSON.parse(text); } catch (err) {}
        resolve({ ok: res.statusCode >= 200 && res.statusCode < 300, status: res.statusCode, text, json });
      });
    });
    req.on('timeout', () => { req.destroy(); resolve({ ok: false, error: 'timeout' }); });
    req.on('error', (err) => resolve({ ok: false, error: String(err.message || err) }));
    if (payload) req.write(payload);
    req.end();
  });
});

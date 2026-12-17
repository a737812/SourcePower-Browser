'use strict';
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('sprx', {
  info: () => ipcRenderer.invoke('app:info'),
  getStore: () => ipcRenderer.invoke('store:get'),
  setStore: (patch) => ipcRenderer.invoke('store:set', patch),
  clearStore: () => ipcRenderer.invoke('store:clear'),
  copy: (t) => ipcRenderer.invoke('clipboard:write', t),
  fetch: (url, opts) => ipcRenderer.invoke('api:fetch', Object.assign({ url }, opts || {})),
  openExternal: (u) => ipcRenderer.invoke('open:external', u),
  openFile: (opts) => ipcRenderer.invoke('dialog:openFile', opts),
  winMin: () => ipcRenderer.invoke('win:min'),
  winMax: () => ipcRenderer.invoke('win:max'),
  winClose: () => ipcRenderer.invoke('win:close'),
  dlConfirm: (url, name) => ipcRenderer.invoke('dl:confirm', { url, name }),
  dlNew: (url, name) => ipcRenderer.invoke('dl:new', { url, name }),
  dlDeleteFile: (p) => ipcRenderer.invoke('dl:deleteFile', p),
  dlShowInFolder: (p) => ipcRenderer.invoke('dl:showInFolder', p),
  on: (ch, fn) => {
    if (ch === 'open-url') ipcRenderer.on('open-url', (e, u) => fn(u));
    if (ch === 'download-done') ipcRenderer.on('download-done', (e, n) => fn(n));
    if (ch === 'dl-confirm') ipcRenderer.on('dl-confirm', (e, info) => fn(info));
  }
});

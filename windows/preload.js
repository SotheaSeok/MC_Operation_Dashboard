const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('mcApp', {
  getConfig: () => ipcRenderer.invoke('cfg:get'),
  saveConfig: (c) => ipcRenderer.invoke('cfg:save', c),
  testServer: (server) => ipcRenderer.invoke('cfg:test', server),
  retry: () => ipcRenderer.invoke('app:retry'),
  openSettings: () => ipcRenderer.invoke('app:settings'),
  checkUpdate: () => ipcRenderer.invoke('app:update')
});

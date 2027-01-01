'use strict';
// Gives a page the same window.chrome.webview the Windows version has, so that its scripts run unchanged.
const { contextBridge, ipcRenderer, webFrame, webUtils } = require('electron');

const bridge = {
  post: (text) => { if (typeof text === 'string') ipcRenderer.send('page-message', text); },
  drop: (files) => {
    const paths = files.map((file) => { try { return webUtils.getPathForFile(file); } catch { return ''; } }).filter(Boolean);
    if (paths.length) ipcRenderer.send('page-drop', paths);
  },
  listen: (deliver) => { ipcRenderer.on('host-message', (event, message) => deliver(message)); },
};

// A page nobody sees gives the pictures back that it does not show.
ipcRenderer.on('host-rest', () => webFrame.clearCache());

contextBridge.executeInMainWorld({
  args: [bridge],
  func: ({ post, drop, listen }) => {
    const listeners = new Set();
    const webview = {
      postMessage: (text) => post(text),
      postMessageWithAdditionalObjects: (text, objects) => drop(Array.from(objects)),
      addEventListener: (name, listener) => { if (name === 'message') listeners.add(listener); },
      removeEventListener: (name, listener) => { listeners.delete(listener); },
    };
    listen((data) => { for (const listener of listeners) listener({ data }); });
    const chrome = window.chrome || {};
    Object.defineProperty(chrome, 'webview', { value: Object.freeze(webview) });
    if (!window.chrome) Object.defineProperty(window, 'chrome', { value: chrome, configurable: true, writable: true });
  },
});

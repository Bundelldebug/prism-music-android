'use strict';
const path = require('node:path');
const { BrowserWindow } = require('electron');
const { randomHex, sameText, parseObject, parseUrl } = require('./util');

const PARTITION = 'persist:players';
const pages = new Map();

/** Permissions a music page needs to play; nothing else is ever granted. */
const PLAYBACK_PERMISSIONS = ['mediaKeySystem', 'background-sync', 'storage-access', 'top-level-storage-access', 'speaker-selection'];

/**
 * A web page that plays music out of sight. Only `allowsPage` addresses may open in it, and only messages that carry the
 * secret given to its script are passed on.
 */
class HiddenPage {
  constructor({ width, height, allowsPage, allowsRequest, allowsHost, onMessage, onReady }) {
    Object.assign(this, { allowsPage, allowsRequest, allowsHost, onMessage, onReady });
    this.nonce = randomHex(16);
    this.window = new BrowserWindow({
      show: false, width, height, skipTaskbar: true, focusable: false,
      webPreferences: {
        partition: PARTITION, preload: path.join(__dirname, 'preload.js'), sandbox: true, contextIsolation: true, nodeIntegration: false,
        backgroundThrottling: false, autoplayPolicy: 'no-user-gesture-required', plugins: true, spellcheck: false,
      },
    });
    this.contents = this.window.webContents;
    this.id = this.contents.id;
    pages.set(this.id, this);
    this.window.on('closed', () => pages.delete(this.id));
    lockDown(this.contents, allowsPage);
    this.contents.on('dom-ready', () => this.ready());
    this.contents.on('did-finish-load', () => this.ready());
    // the developer tools answer only once there is a document
    this.opened = this.contents.loadURL('about:blank');
  }

  ready() {
    if (this.onReady && !this.isClosed()) this.onReady(this.contents.getURL());
  }

  isClosed() {
    return this.window.isDestroyed();
  }

  url() {
    return this.isClosed() ? '' : this.contents.getURL();
  }

  load(url) {
    if (!this.isClosed()) this.contents.loadURL(url).catch(() => {});
  }

  async run(script) {
    if (this.isClosed()) return null;
    try { return await this.contents.executeJavaScript(script); } catch { return null; }
  }

  setMuted(muted) {
    if (!this.isClosed()) this.contents.setAudioMuted(muted);
  }

  async devtools(method, params) {
    await this.opened;
    const { debugger: session } = this.contents;
    if (!session.isAttached()) {
      session.attach('1.3');
      await session.sendCommand('Page.enable');
    }
    return session.sendCommand(method, params);
  }

  /** Answers one address of the app's own site with `html`; the site exists nowhere else. */
  async serve(url, html) {
    this.contents.debugger.on('message', (event, method, { requestId, request }) => {
      if (method !== 'Fetch.requestPaused') return;
      const answer = request.url === url
        ? { responseCode: 200, responseHeaders: [{ name: 'Content-Type', value: 'text/html; charset=utf-8' }], body: Buffer.from(html).toString('base64') }
        : { responseCode: 404 };
      this.contents.debugger.sendCommand('Fetch.fulfillRequest', { requestId, ...answer }).catch(() => {});
    });
    await this.devtools('Fetch.enable', { patterns: [{ urlPattern: 'https://prism.local/*' }] });
  }

  /** Runs `script` in every document before the document's own scripts; a new one takes the place of the last. */
  async runAtStart(script) {
    if (this.startScript) await this.devtools('Page.removeScriptToEvaluateOnNewDocument', { identifier: this.startScript });
    this.startScript = (await this.devtools('Page.addScriptToEvaluateOnNewDocument', { source: script })).identifier;
  }

  close() {
    if (!this.isClosed()) this.window.destroy();
  }
}

/** No other sites, no new windows, no downloads. */
function lockDown(contents, allowsPage) {
  contents.setWindowOpenHandler(() => ({ action: 'deny' }));
  const check = (event) => { if (event.isMainFrame !== false && event.url !== 'about:blank' && !allowsPage(event.url)) event.preventDefault(); };
  contents.on('will-navigate', check);
  contents.on('will-redirect', check);
}

/** Connects the messages, requests and permissions of every hidden page. Call once, when the app is ready. */
function setUpHiddenPages(session, ipcMain) {
  const owner = (webContentsId) => pages.get(webContentsId);
  ipcMain.on('page-message', (event, text) => {
    const page = owner(event.sender.id);
    if (!page || !event.senderFrame || !page.allowsPage(event.senderFrame.url)) return;
    const { nonce, ...message } = parseObject(text);
    if (sameText(nonce, page.nonce)) page.onMessage(message);
  });
  session.webRequest.onBeforeRequest(({ webContentsId, url }, answer) => {
    const page = owner(webContentsId);
    answer({ cancel: !!page && !!page.allowsRequest && !page.allowsRequest(url) });
  });
  const mayUse = (webContentsId, permission, origin) => {
    const page = owner(webContentsId), address = parseUrl(origin);
    return !!page && PLAYBACK_PERMISSIONS.includes(permission) && !!address && address.protocol === 'https:' && page.allowsHost(address.hostname);
  };
  session.setPermissionRequestHandler((contents, permission, answer, details) => answer(mayUse(contents.id, permission, details.requestingUrl || details.securityOrigin)));
  session.setPermissionCheckHandler((contents, permission, origin) => !!contents && mayUse(contents.id, permission, origin));
  session.on('will-download', (event) => event.preventDefault());
}

module.exports = { HiddenPage, setUpHiddenPages, lockDown, PARTITION };

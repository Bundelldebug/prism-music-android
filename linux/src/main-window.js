'use strict';
const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');
const { BrowserWindow, Menu, Tray, globalShortcut, screen, session } = require('electron');
const { clamp, parseObject, num, writeFileAtomic, fileExists } = require('./util');
const { isJpeg } = require('./library');
const { T } = require('./texts');

const PAGE = 'https://prism.local/index.html';
const LIGHT = '#f5f6fa';
const DARK = '#000000';
const MIN_WIDTH = 620;
const MIN_HEIGHT = 480;
const APP_DIR = path.join(__dirname, '..', 'app');
const ICON = path.join(APP_DIR, 'assets', 'icon.png');
const HOTKEYS = { toggle: 'P', next: 'Right', prev: 'Left', louder: 'Up', quieter: 'Down', mini: 'W' };
const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.png': 'image/png', '.ico': 'image/x-icon', '.svg': 'image/svg+xml', '.json': 'application/json' };

/** The visible window: the same page as on Windows, in a window without a frame. */
class MainWindow {
  constructor({ dataDir, library, onClose, onVisibility, testSize }) {
    this.stateFile = path.join(dataDir, 'window.json');
    this.library = library;
    this.onVisibility = onVisibility;
    this.keepInTray = false;
    this.quitting = false;
    this.ready = new Promise((resolve) => { this.markReady = resolve; });
    this.isReady = false;

    const pageSession = session.fromPartition('persist:app');
    this.serveApp(pageSession);
    const window = this.window = new BrowserWindow({
      ...this.savedBounds(testSize), minWidth: MIN_WIDTH, minHeight: MIN_HEIGHT, show: false, frame: false, title: '프리즘', icon: ICON, backgroundColor: LIGHT,
      webPreferences: {
        session: pageSession, preload: path.join(__dirname, 'preload.js'), sandbox: true, contextIsolation: true, nodeIntegration: false,
        backgroundThrottling: false, autoplayPolicy: 'no-user-gesture-required', spellcheck: false,
      },
    });
    if (this.startMaximized && !testSize) window.maximize();
    const { webContents } = window;
    webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    webContents.on('will-navigate', (event) => { if (!event.url.startsWith('https://prism.local/')) event.preventDefault(); });
    webContents.on('did-finish-load', () => { this.isReady = true; this.markReady(); });
    webContents.setVisualZoomLevelLimits(1, 1).catch(() => {});
    pageSession.setPermissionRequestHandler((contents, permission, answer) => answer(permission === 'clipboard-sanitized-write'));
    pageSession.setPermissionCheckHandler((contents, permission) => permission === 'clipboard-sanitized-write');
    if (needsNativeDrag()) webContents.on('dom-ready', () => webContents.insertCSS(NATIVE_DRAG));

    window.once('ready-to-show', () => window.show());
    for (const event of ['maximize', 'unmaximize']) window.on(event, () => this.emit('window.state', { maximized: window.isMaximized() }));
    for (const event of ['show', 'hide', 'minimize', 'restore']) window.on(event, () => this.noteVisibility());
    window.on('app-command', (event, command) => {
      if (command === 'browser-backward') this.emit('nav.back', true);
      if (command === 'browser-forward') this.emit('nav.forward', true);
    });
    window.on('close', (event) => {
      this.saveBounds();
      onClose();
      if (!this.keepInTray || this.quitting) return;
      event.preventDefault();
      window.hide();
    });
    window.loadURL(PAGE);
  }

  // ---- the page and its pictures
  serveApp(pageSession) {
    const folders = { 'prism.local': APP_DIR, 'art.prism.local': this.library.artDir, 'covers.prism.local': this.library.coverDir };
    const staticCache = new Map();
    pageSession.protocol.handle('https', async (request) => {
      const address = new URL(request.url), folder = folders[address.hostname];
      if (!folder) return pageSession.fetch(request, { bypassCustomProtocolHandlers: true });
      const file = path.join(folder, decodeURIComponent(address.pathname));
      if (!file.startsWith(folder + path.sep)) return new Response('', { status: 404 });
      const isApp = address.hostname === 'prism.local';
      const isArt = address.hostname === 'art.prism.local';
      if (isApp && staticCache.has(file)) {
        const hit = staticCache.get(file);
        return new Response(hit.data, { headers: hit.headers });
      }
      let data;
      try { data = await fsp.readFile(file); } catch { return new Response('', { status: 404 }); }
      const type = isJpeg(data) ? 'image/jpeg' : TYPES[path.extname(file).toLowerCase()] || 'application/octet-stream';
      const cacheCtrl = isArt ? 'public, max-age=31536000, immutable' : (isApp ? 'no-cache' : 'public, max-age=300');
      const headers = { 'Content-Type': type, 'Cache-Control': cacheCtrl, 'Access-Control-Allow-Origin': 'https://prism.local' };
      if (isApp && data.length <= 2 * 1024 * 1024) {
        staticCache.set(file, { data, headers });
      }
      return new Response(data, { headers });
    });
  }

  post(message) {
    if (!this.window.isDestroyed()) this.window.webContents.send('host-message', message);
  }

  emit(event, data) {
    this.post({ event, data });
  }

  isPage(contents, frame) {
    return !this.window.isDestroyed() && contents === this.window.webContents && !!frame && frame.url.startsWith('https://prism.local/');
  }

  /** Any picture as a square JPEG of at most 640 pixels, drawn by the page's own engine. */
  async toJpeg(data, quality) {
    await this.ready;
    const script = `(async () => {
      const bytes = Uint8Array.from(atob(${JSON.stringify(data.toString('base64'))}), (c) => c.charCodeAt(0));
      const image = await createImageBitmap(new Blob([bytes]));
      const side = Math.min(image.width, image.height), size = Math.min(640, side);
      const canvas = new OffscreenCanvas(size, size), pen = canvas.getContext('2d');
      pen.fillStyle = '#fff'; pen.fillRect(0, 0, size, size); pen.imageSmoothingQuality = 'high';
      pen.drawImage(image, (image.width - side) / 2, (image.height - side) / 2, side, side, 0, 0, size, size);
      const jpeg = new Uint8Array(await (await canvas.convertToBlob({ type: 'image/jpeg', quality: ${quality} })).arrayBuffer());
      let text = ''; for (let i = 0; i < jpeg.length; i += 32768) text += String.fromCharCode(...jpeg.subarray(i, i + 32768));
      return btoa(text);
    })()`;
    return Buffer.from(await this.window.webContents.executeJavaScriptInIsolatedWorld(1001, [{ code: script }]), 'base64');
  }

  // ---- size and place
  savedBounds(testSize) {
    const { workArea } = screen.getPrimaryDisplay();
    const centred = (width, height) => ({ width, height, x: Math.round(workArea.x + (workArea.width - width) / 2), y: Math.round(workArea.y + (workArea.height - height) / 2) });
    if (testSize) return { ...centred(testSize.width, testSize.height) };
    let saved = {};
    try { saved = parseObject(fs.readFileSync(this.stateFile, 'utf8')); } catch {}
    this.startMaximized = saved.max === true;
    const width = num(saved, 'w'), height = num(saved, 'h');
    if (width < MIN_WIDTH || height < MIN_HEIGHT) return centred(Math.min(1280, workArea.width - 48), Math.min(840, workArea.height - 64));
    const bounds = { x: num(saved, 'x'), y: num(saved, 'y'), width, height }, area = screen.getDisplayMatching(bounds).workArea;
    return {
      width: Math.min(width, area.width), height: Math.min(height, area.height),
      x: clamp(bounds.x, area.x - width + 120, area.x + area.width - 120), y: clamp(bounds.y, area.y, area.y + area.height - 60),
    };
  }

  saveBounds() {
    const { x, y, width, height } = this.full ? this.full.bounds : this.window.getNormalBounds();
    try { writeFileAtomic(this.stateFile, JSON.stringify({ x, y, w: width, h: height, max: this.full ? this.full.maximized : this.window.isMaximized() }), 0o644); } catch {}
  }

  startDrag() {
    if (this.window.isMaximized()) return;
    this.drag = { cursor: screen.getCursorScreenPoint(), bounds: this.window.getBounds() };
  }

  moveDrag() {
    if (!this.drag) return;
    const { cursor, bounds } = this.drag, now = screen.getCursorScreenPoint();
    this.window.setBounds({ ...bounds, x: bounds.x + now.x - cursor.x, y: bounds.y + now.y - cursor.y });
  }

  startResize(edge) {
    if (this.window.isMaximized()) return;
    this.resize = { edge, cursor: screen.getCursorScreenPoint(), bounds: this.window.getBounds() };
  }

  moveResize() {
    if (!this.resize) return;
    const { edge, cursor, bounds } = this.resize, now = screen.getCursorScreenPoint();
    const dx = now.x - cursor.x, dy = now.y - cursor.y;
    let { x, y, width, height } = bounds;
    if (edge.includes('e')) width = Math.max(MIN_WIDTH, width + dx);
    if (edge.includes('s')) height = Math.max(MIN_HEIGHT, height + dy);
    if (edge.includes('w')) { width = Math.max(MIN_WIDTH, width - dx); x = bounds.x + bounds.width - width; }
    if (edge.includes('n')) { height = Math.max(MIN_HEIGHT, height - dy); y = bounds.y + bounds.height - height; }
    this.window.setBounds({ x, y, width, height });
  }

  endMove() {
    this.drag = this.resize = null;
  }

  /** A small window above other apps; switched off, the window is back where and how it was. */
  setMini(on) {
    if (on === !!this.full) return;
    const { window } = this;
    if (on) {
      this.full = { bounds: window.getNormalBounds(), maximized: window.isMaximized() };
      const { workArea } = screen.getDisplayMatching(window.getBounds()), width = 384, height = 88;
      if (this.full.maximized) window.unmaximize();
      window.setMinimumSize(width, height);
      window.setBounds({ width, height, x: workArea.x + workArea.width - width - 16, y: workArea.y + workArea.height - height - 16 });
      window.setAlwaysOnTop(true);
    } else {
      const { bounds, maximized } = this.full;
      this.full = null;
      window.setAlwaysOnTop(false);
      window.setMinimumSize(MIN_WIDTH, MIN_HEIGHT);
      window.setBounds(bounds);
      if (maximized) window.maximize();
    }
  }

  /** Ctrl + Alt keys that work while another app is in front; answers with those another app already holds. */
  setHotkeys(on) {
    globalShortcut.unregisterAll();
    if (!on) return [];
    return Object.keys(HOTKEYS).filter((name) => !globalShortcut.register(`Control+Alt+${HOTKEYS[name]}`, () => this.emit('hotkey', name)));
  }

  toggleMaximized() {
    if (this.window.isMaximized()) this.window.unmaximize();
    else this.window.maximize();
  }

  setDark(dark) {
    this.window.setBackgroundColor(dark ? DARK : LIGHT);
  }

  noteVisibility() {
    const visible = this.window.isVisible() && !this.window.isMinimized();
    if (visible === this.visible) return;
    this.visible = visible;
    this.emit('window.visibility', { hidden: !visible });
    if (!visible) this.window.webContents.send('host-rest');
    this.onVisibility(visible);
  }

  bringToFront() {
    if (this.window.isDestroyed()) return;
    if (this.window.isMinimized()) this.window.restore();
    this.window.show();
    this.window.focus();
  }

  quit() {
    this.quitting = true;
    this.window.close();
  }

  // ---- waiting for Override in the tray
  setKeepInTray(keep) {
    this.keepInTray = keep;
    if (!keep && this.tray) { this.tray.destroy(); this.tray = null; }
    if (!keep || this.tray) return;
    this.tray = new Tray(ICON);
    this.nameTray();
    this.tray.on('click', () => this.bringToFront());
  }

  /** The tray texts in the language of the app; again when the page changes it. */
  nameTray() {
    if (!this.tray) return;
    this.tray.setToolTip(T('프리즘 · 오버라이드 대기 중'));
    this.tray.setContextMenu(Menu.buildFromTemplate([
      { label: T('프리즘 열기'), click: () => this.bringToFront() },
      { label: T('끝내기'), click: () => this.quit() },
    ]));
  }
}

/** Without an X server a program can neither read the pointer nor place its windows: the desktop has to do the dragging. */
const needsNativeDrag = () => !process.env.DISPLAY;
const NATIVE_DRAG = '#win-drag-strip,#sb-brand,#top-chrome{-webkit-app-region:drag}'
  + 'button,input,select,a,.pg-surface,.inline-search-pill,.win-controls,.hdr-actions{-webkit-app-region:no-drag}.sidebar.pg-surface #sb-brand{-webkit-app-region:drag}';

module.exports = { MainWindow };

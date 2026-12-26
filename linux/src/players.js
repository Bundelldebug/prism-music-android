'use strict';
const path = require('node:path');
const { BrowserWindow, WebContentsView } = require('electron');
const { ApiError, sleep, clamp, isHostMatch, parseUrl, str, num, int, bool } = require('./util');
const { HiddenPage, lockDown, PARTITION } = require('./hidden-page');
const { parseCookies, joinCookies, hasGoogleSignIn } = require('./web-api');
const { computerName } = require('./device-names');
const { T } = require('./texts');
const scripts = require('./generated/page-scripts.json');

const js = JSON.stringify;
const ICON = path.join(__dirname, '..', 'app', 'assets', 'icon.png');

/** Is the address https and on one of these domains? */
const isOn = (url, ...domains) => {
  const address = parseUrl(url);
  return !!address && address.protocol === 'https:' && domains.some((domain) => isHostMatch(address.hostname, domain));
};

/** Media keys that a hidden page swallowed go to the app's own page; true when the message was one. */
function forwardMediaKey(message, emit) {
  if (message.type !== 'mediaKey') return false;
  if (message.cmd === 'seek') emit('media.seek', num(message, 'arg'));
  else emit('media.key', str(message, 'cmd'));
  return true;
}

/** Spotify's own web player in a page without a face. */
class SpotifyPlayer {
  constructor(emit) { this.emit = emit; }

  start(deviceName) {
    if (this.page && !this.page.isClosed()) return;
    const url = 'https://prism.local/__spotify_sdk.html';
    const page = this.page = new HiddenPage({
      width: 320, height: 180,
      allowsPage: (address) => address === url,
      allowsHost: (host) => host === 'prism.local' || ['scdn.co', 'spotify.com', 'spotifycdn.com'].some((domain) => isHostMatch(host, domain)),
      onMessage: (message) => { if (!forwardMediaKey(message, this.emit)) this.emit('spotify.sdk', message); },
    });
    const name = (deviceName || `Prism (${computerName()})`).replace(/[<>]/g, '').replace(/[\\']/g, '\\$&');
    const html = scripts.SPOTIFY_SDK_HTML.replace('__PRISM_SPOTIFY_NONCE__', page.nonce).replace('__PRISM_DEVICE_NAME__', () => name);
    page.serve(url, html).then(() => page.load(url)).catch((error) => console.error('spotify:', error.message));
  }

  run(script) {
    if (this.page) this.page.run(script);
  }

  stop() {
    const { page } = this;
    this.page = null;
    if (page) page.run('window.__sp&&window.__sp.disconnect()').finally(() => page.close());
  }

  giveToken(token) {
    this.run(`window.__resolveToken&&window.__resolveToken(${js(token)})`);
  }

  command(command, value) {
    const awake = 'if(window.__sp){try{window.__sp.activateElement&&window.__sp.activateElement();}catch(_){}';
    const script = {
      toggle: awake + 'window.__sp.togglePlay();}',
      resume: awake + 'window.__sp.resume();}',
      pause: 'window.__sp&&window.__sp.pause()',
      next: 'window.__sp&&window.__sp.nextTrack()',
      prev: 'window.__sp&&window.__sp.previousTrack()',
      seek: `window.__sp&&window.__sp.seek(${Math.max(0, Math.trunc(value))})`,
      vol: `window.__sp&&window.__sp.setVolume(${clamp(value, 0.0001, 1)})`,
    }[command];
    if (script) this.run(script);
  }

  silence() {
    this.run('if(window.__sp&&window.__sp.pause)window.__sp.pause();window.__setMeta&&window.__setMeta({hasTrack:false});');
  }
}

const YTM_HOSTS = ['youtube.com', 'google.com', 'googlevideo.com', 'gstatic.com', 'googleapis.com'];
const AD_HOSTS = ['doubleclick.net', 'googlesyndication.com', 'googleadservices.com'];

function isAdRequest(url) {
  const address = parseUrl(url);
  return !!address && (AD_HOSTS.some((host) => isHostMatch(address.hostname, host)) || address.hostname.startsWith('adservice.google.'));
}

/** The official YouTube Music page, out of sight. Each request carries a number (gen); answers to older ones are ignored. */
class YtmPlayer {
  constructor({ emit, vault, session }) {
    Object.assign(this, { emit, vault, session });
    this.adBlock = true;
    this.volume = 1;
    this.useOtherSite = false;
    this.forget();
  }

  forget() {
    Object.assign(this, { video: '', gen: -1, wanted: false, startedGen: -1, adShowing: false, seek: 0, retried: false });
  }

  async open() {
    if (this.page && !this.page.isClosed()) return;
    const page = this.page = new HiddenPage({
      width: 960, height: 540,
      allowsPage: (url) => isOn(url, ...YTM_HOSTS),
      allowsRequest: (url) => !(this.adBlock && isAdRequest(url)),
      allowsHost: (host) => isHostMatch(host, 'youtube.com'),
      onMessage: (message) => this.onMessage(message),
      onReady: (url) => {
        if (!isOn(url, 'youtube.com')) return;
        this.sync();
        this.saveCookies();
      },
    });
    this.scriptAdBlock = null;
    page.window.webContents.setWebRTCIPHandlingPolicy('disable_non_proxied_udp');
    await this.registerScript();
  }

  bridgeScript() {
    return scripts.YTM_BRIDGE_JS.replace('__PRISM_YTM_NONCE__', this.page.nonce).replace('__PRISM_YTM_ADBLOCK__', String(this.adBlock));
  }

  async registerScript() {
    if (this.scriptAdBlock === this.adBlock) return;
    this.scriptAdBlock = this.adBlock;
    await this.page.runAtStart(this.bridgeScript());
  }

  async sync() {
    await this.page.run(this.bridgeScript());
    await this.page.run(`window.__pSync&&window.__pSync(${js(this.video)},${this.seek},${this.gen},${this.wanted},${this.adBlock},${this.volume},false);`);
  }

  onMessage(message) {
    if (forwardMediaKey(message, this.emit)) return;
    const gen = int(message, 'gen');
    if (message.type === 'fallback' || message.type === 'needNav') {
      if (str(message, 'videoId') !== this.video || !this.isWanted(gen)) return;
      if (message.type === 'fallback') this.useOtherSite = true;
      this.loadPage();
      return;
    }
    if (gen <= 0 || gen !== this.gen) return;
    if (message.type === 'state') this.noteState(message, gen);
    this.emit('ytm.sdk', message);
  }

  noteState(message, gen) {
    const position = num(message, 'posMs');
    this.adShowing = bool(message, 'adShowing');
    if (!this.adShowing && bool(message, 'playing') && position > 100) this.startedGen = gen;
    if (!this.adShowing && position > 500) this.seek = 0;
    this.page.setMuted(this.adBlock && this.adShowing);
  }

  /** Still the song asked for, and not paused since? */
  isWanted(gen) {
    return gen === this.gen && this.wanted;
  }

  play(args) {
    if (this.idleTimer) { clearTimeout(this.idleTimer); this.idleTimer = null; }
    const video = str(args, 'videoId');
    if (!/^[A-Za-z0-9_-]{6,20}$/.test(video)) throw new ApiError('Invalid videoId');
    this.volume = clamp(num(args, 'volume', this.volume), 0, 1);
    this.adBlock = bool(args, 'adBlock');
    Object.assign(this, { video, gen: int(args, 'gen'), seek: num(args, 'seekSec'), wanted: true, startedGen: -1, retried: false, adShowing: false });
    this.startVideo(this.gen).catch((error) => console.error('ytm:', error.message));
  }

  async startVideo(gen) {
    await this.open();
    if (!this.isWanted(gen)) return;
    this.page.setMuted(false);
    await this.registerScript();
    if (!this.isWanted(gen)) return;
    if (!await this.switchInPage()) this.loadPage();
    this.retryLater(gen);
  }

  /** Asks the page that is already open to change songs; false when it has to be loaded instead. */
  async switchInPage() {
    if (!/^https:\/\/(music|www)\.youtube\.com\/watch/.test(this.page.url())) return false;
    const answer = await this.page.run(`window.__pLoad?window.__pLoad(${js(this.video)},${this.seek},${this.gen},${this.adBlock},${this.volume}):'NEED_NAV';`);
    return String(answer).includes('SPA');
  }

  loadPage() {
    this.page.load(`https://${this.useOtherSite ? 'www' : 'music'}.youtube.com/watch?v=${encodeURIComponent(this.video)}`);
  }

  /** Nothing plays after 6 s: try www.youtube.com. Nothing after 12 s: load the page once more. */
  async retryLater(gen) {
    const isStuck = () => this.isWanted(gen) && this.startedGen !== gen && !this.adShowing && !this.page.isClosed();
    await sleep(6000);
    if (isStuck() && !this.useOtherSite) { this.useOtherSite = true; this.loadPage(); }
    await sleep(6000);
    if (isStuck() && !this.retried) { this.retried = true; this.loadPage(); }
  }

  async command(command, value) {
    if (command === 'adblock') this.adBlock = value > 0.5;
    if (command === 'vol') this.volume = clamp(value, 0, 1);
    if (command === 'pause') this.wanted = false;
    if (command === 'play') this.wanted = true;
    if (command === 'stop') this.forget();
    if (!this.page || this.page.isClosed()) return;
    if (command === 'stop' || (command === 'adblock' && !this.adBlock)) this.page.setMuted(false);
    if (command === 'stop') {
      this.page.load('about:blank');
      if (this.idleTimer) clearTimeout(this.idleTimer);
      this.idleTimer = setTimeout(() => {
        this.idleTimer = null;
        if (!this.wanted && this.page && !this.page.isClosed()) {
          this.page.close();
          this.page = null;
        }
      }, 45000);
      return;
    }
    if (command === 'adblock') await this.registerScript();
    await this.page.run(`window.__pCmd&&window.__pCmd(${js(command)},${value});`);
  }

  setWindowHidden(hidden) {
    if (this.page) this.page.run(`window.__pWinBg=${hidden};`);
  }

  silence() {
    if (this.page) this.page.run("window.__pCmd&&window.__pCmd('pause');window.__setMeta&&window.__setMeta({hasTrack:false});");
  }

  // ---- the Google account
  async readCookies() {
    const jar = new Map();
    for (const url of ['https://www.youtube.com', 'https://music.youtube.com']) {
      for (const { name, value } of await this.session.cookies.get({ url })) jar.set(name, value);
    }
    return jar;
  }

  /** Keeps the saved sign-in in step with the page's; true when there is one. */
  async saveCookies() {
    const jar = parseCookies(this.vault.get('ytm_cookie'));
    for (const [name, value] of await this.readCookies()) jar.set(name, value);
    if (!hasGoogleSignIn(jar)) return false;
    this.vault.set('ytm_cookie', joinCookies(jar));
    return true;
  }

  /** Opens Google's own sign-in page in a window; done when it closes. The app never sees the password. */
  signIn(parent) {
    const trusted = ['google.com', 'youtube.com', 'youtu.be', 'gstatic.com', 'googleusercontent.com', 'googleapis.com', 'withgoogle.com', 'ytimg.com', 'ggpht.com'];
    const window = new BrowserWindow({
      parent, modal: false, width: 480, height: 680, title: T('YouTube Music · Google 로그인'), icon: ICON, autoHideMenuBar: true,
      webPreferences: { partition: PARTITION, sandbox: true, contextIsolation: true, nodeIntegration: false },
    });
    window.removeMenu();
    const { webContents } = window;
    lockDown(webContents, (url) => isOn(url, ...trusted) || /^https:\/\/accounts\.google\.[a-z.]+\//.test(url));
    let done = false;
    webContents.on('did-finish-load', async () => {
      if (done || !isOn(webContents.getURL(), 'music.youtube.com')) return;
      await sleep(700);
      const jar = await this.readCookies();
      if (done || !hasGoogleSignIn(jar)) return;
      done = true;
      this.vault.set('ytm_cookie', joinCookies(jar));
      this.emit('ytm.signedIn', { ok: true });
      if (!window.isDestroyed()) window.close();
    });
    webContents.loadURL('https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F').catch(() => {});
    return new Promise((resolve) => window.on('closed', () => resolve(this.vault.has('ytm_cookie'))));
  }

  async signOut() {
    this.vault.set('ytm_cookie', '');
    this.useOtherSite = false;
    for (const domain of ['youtube.com', 'google.com']) {
      for (const cookie of await this.session.cookies.get({ domain })) {
        await this.session.cookies.remove(`https://${cookie.domain.replace(/^\./, '')}${cookie.path}`, cookie.name).catch(() => {});
      }
    }
    if (this.page) this.page.load('about:blank');
  }
}

const TIDAL_SITE = /^https:\/\/(listen\.)?tidal\.com\//;

/** Only TIDAL's player package may come from the script servers. */
function isTidalSdkRequest(url) {
  const address = parseUrl(url), version = scripts.TIDAL_SDK_VER;
  if (!address) return true;
  const starts = (...beginnings) => beginnings.some((beginning) => address.pathname.startsWith(beginning));
  switch (address.hostname) {
    case 'cdn.jsdelivr.net': return starts(`/npm/@tidal-music/player@${version}/dist/`);
    case 'unpkg.com': return starts(`/@tidal-music/player@${version}/`);
    case 'esm.sh':
      return address.pathname === `/@tidal-music/player@${version}` || starts(`/@tidal-music/player@${version}/`, '/node/')
        || (starts('/@tidal-music/') && address.pathname.slice(1).includes('@')) || (starts('/v') && address.pathname.includes('/@tidal-music/'));
    default: return true;
  }
}

/** TIDAL, either its own web site (the account signed in there) or its player package (the developer account). */
class TidalPlayer {
  constructor({ emit, session }) {
    Object.assign(this, { emit, session });
    this.webMode = false;
    this.quality = 'LOSSLESS';
  }

  start(webMode, quality) {
    if (this.idleTimer) { clearTimeout(this.idleTimer); this.idleTimer = null; }
    if (quality) this.quality = quality;
    if (this.page && !this.page.isClosed() && this.webMode === webMode) return;
    this.stop();
    this.webMode = webMode;
    if (webMode) this.openSite();
    else this.openSdk();
  }

  openSite() {
    const page = this.page = new HiddenPage({
      width: 1024, height: 720,
      allowsPage: (url) => isOn(url, 'tidal.com'),
      allowsHost: (host) => isHostMatch(host, 'tidal.com'),
      onMessage: (message) => this.emit('tidal.sdk', message),
      onReady: (url) => { if (TIDAL_SITE.test(url)) page.run(scripts.TIDAL_WEB_BRIDGE_JS.replaceAll('__PRISM_TIDAL_NONCE__', page.nonce)); },
    });
    page.load('https://tidal.com/');
  }

  openSdk() {
    const url = 'https://prism.local/__tidal_sdk.html';
    const page = this.page = new HiddenPage({
      width: 320, height: 180,
      allowsPage: (address) => address === url,
      allowsRequest: isTidalSdkRequest,
      allowsHost: (host) => host === 'prism.local' || isHostMatch(host, 'tidal.com'),
      onMessage: (message) => this.emit('tidal.sdk', message),
    });
    const html = scripts.TIDAL_SDK_HTML.replaceAll('__PRISM_TIDAL_NONCE__', page.nonce).replaceAll('__PRISM_TIDAL_QUALITY__', this.quality.replace(/\W/g, ''));
    page.serve(url, html).then(() => page.load(url)).catch((error) => console.error('tidal:', error.message));
  }

  stop() {
    if (this.page) this.page.close();
    this.page = null;
  }

  run(script) {
    if (this.page) this.page.run(script);
  }

  giveCredentials(credentials) {
    this.run(`window.__resolveTidalCreds&&window.__resolveTidalCreds(${js(credentials)})`);
  }

  load({ trackId, albumId, seekMs, gen, webMode }) {
    this.start(webMode);
    this.run(`window.__tidalLoad&&window.__tidalLoad(${js(trackId)},${seekMs},${gen},${js(albumId)});`);
  }

  command(command, value, text) {
    if (command === 'quality' && text) this.quality = text;
    if (command === 'stop') {
      this.run("window.__tidalCmd&&window.__tidalCmd('stop',0,'');");
      if (this.idleTimer) clearTimeout(this.idleTimer);
      this.idleTimer = setTimeout(() => {
        this.idleTimer = null;
        this.stop();
      }, 45000);
      return;
    }
    this.run(`window.__tidalCmd&&window.__tidalCmd(${js(command)},${value},${js(text)});`);
  }

  async signOut() {
    for (const site of ['https://tidal.com', 'https://listen.tidal.com']) await this.session.cookies.remove(site, 'sessionId').catch(() => {});
    this.stop();
  }

  /** TIDAL's own pages in a window: signing in, settings, the developer account. A bar on top says when the user is done. */
  openWindow(parent, mode, url, title) {
    const address = parseUrl(url);
    if (!address || address.protocol !== 'https:' || !isHostMatch(address.hostname, 'tidal.com')) throw new ApiError('Disallowed TIDAL address');
    const window = new BrowserWindow({ parent, width: 980, height: 740, title: title || 'TIDAL', icon: ICON, autoHideMenuBar: true, backgroundColor: '#18181c' });
    window.removeMenu();
    const view = new WebContentsView({ webPreferences: { partition: PARTITION, sandbox: true, contextIsolation: true, nodeIntegration: false } });
    const { webContents } = view;
    const withBar = mode === 'webLogin' || mode === 'webSettings', barHeight = withBar ? 44 : 0;
    const fit = () => {
      const { width, height } = window.getContentBounds();
      view.setBounds({ x: 0, y: barHeight, width, height: Math.max(0, height - barHeight) });
    };
    window.contentView.addChildView(view);
    window.on('resize', fit);
    fit();
    webContents.setWindowOpenHandler(() => ({ action: 'deny' }));

    let done = false;
    const finish = (quality = '') => {
      if (done) return;
      done = true;
      if (mode !== 'oauth') this.emit('tidal.webDialogDone', { mode, quality });
      if (!window.isDestroyed()) window.close();
    };
    const askPage = (script) => webContents.executeJavaScript(script).catch(() => null);
    if (withBar) {
      window.webContents.on('will-navigate', async (event) => {
        event.preventDefault();
        if (event.url === 'https://prism.local/done') finish(mode === 'webSettings' ? String(await askPage(scripts.DETECT_TIDAL_QUALITY_JS) || '') : '');
      });
      window.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(barHtml(T(mode === 'webLogin' ? '로그인 완료' : '저장'))));
    }
    webContents.on('did-finish-load', async () => {
      const current = webContents.getURL();
      if (mode === 'oauth' && /^http:\/\/127\.0\.0\.1:\d+\/tidal-callback/.test(current)) { await sleep(400); finish(); return; }
      if (mode !== 'webLogin' || !TIDAL_SITE.test(current)) return;
      await sleep(800);
      if (!done && !window.isDestroyed() && await askPage(IS_SIGNED_IN) === true) finish();
    });
    window.on('closed', () => webContents.close());
    webContents.loadURL(address.href).catch(() => {});
  }
}

const IS_SIGNED_IN = `(function(){try{return !!(document.querySelector('[data-test^="profile-image-button"],[data-test^="header-profile-menu-button"],#footerPlayer')&&!document.querySelector('a[href*="login.tidal.com"]'));}catch(e){return false;}})()`;

const barHtml = (label) => `<!doctype html><meta charset="utf-8"><style>body{margin:0;background:#18181c;display:flex;justify-content:flex-end;height:44px}
a{display:grid;place-items:center;width:110px;background:#e03048;color:#fff;font:14px system-ui,sans-serif;text-decoration:none}</style><a href="https://prism.local/done">${label}</a>`;

module.exports = { SpotifyPlayer, YtmPlayer, TidalPlayer };

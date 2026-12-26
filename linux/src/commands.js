'use strict';
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { dialog, powerSaveBlocker, shell, systemPreferences } = require('electron');
const { ApiError, isHostMatch, parseUrl, str, num, int, bool, list, object } = require('./util');
const { friendlyName, computerName } = require('./device-names');
const { currentDevice } = require('./audio-device');
const texts = require('./texts');
const { T } = texts;

const VAULT_KEYS = new Set([
  'sp_token', 'sp_refresh', 'sp_exp', 'sp_pkce_verifier', 'sp_pkce_state', 'tidal_token', 'tidal_refresh', 'tidal_exp', 'tidal_pkce_verifier',
  'tidal_pkce_state', 'mxm_api_key', 'translate_api_key', 'override_device_id',
]);
const OPENABLE = ['spotify.com', 'youtube.com', 'tidal.com', 'github.com', 'bandsintown.com'];
const MAX_LYRICS = 2 * 1024 * 1024;
const YTM_CONTENT = ['musicCarouselShelfRenderer', 'musicShelfRenderer', 'musicPlaylistShelfRenderer', 'musicResponsiveListItemRenderer', 'musicTwoRowItemRenderer', 'gridRenderer', 'musicResponsiveHeaderRenderer', 'musicDetailHeaderRenderer'];

/** Keeps the computer from falling asleep while music plays. */
let awakeId = null;
function keepAwake(playing) {
  if (playing && awakeId === null) awakeId = powerSaveBlocker.start('prevent-app-suspension');
  if (!playing && awakeId !== null) { powerSaveBlocker.stop(awakeId); awakeId = null; }
}

function accentColor() {
  try {
    const color = systemPreferences.getAccentColor();
    if (/^[0-9a-f]{6}/i.test(color)) return '#' + color.slice(0, 6).toUpperCase();
  } catch {}
  return '#E92D44';
}

/** Everything the page can ask of the app. The names and the answers are those of the Windows version. */
function createCommands(app) {
  const { vault, library, web, media, override, localShare, spotify, ytm, tidal, mpris, updater } = app;
  const { DeviceLinkServer } = require('./device-link');
  const deviceLink = new DeviceLinkServer({ vault, emit: (ev, data) => app.emit(ev, data), deviceName: computerName() });
  const window = () => app.mainWindow;
  const pickedImages = new Set();

  const vaultKey = (args) => {
    const key = str(args, 'key');
    if (!VAULT_KEYS.has(key)) throw new ApiError('Disallowed vault key');
    return key;
  };
  const imagePath = (args) => {
    const file = path.resolve(str(args, 'path') || '/');
    if (!pickedImages.has(file) && !library.isOwnImage(file)) throw new ApiError('Unauthorized image path');
    return file;
  };
  const pick = async (options) => {
    const { canceled, filePaths } = await dialog.showOpenDialog(window().window, options);
    return canceled || !filePaths.length ? null : filePaths[0];
  };
  const target = (args) => ({ peerId: str(args, 'peerId'), host: str(args, 'host'), port: int(args, 'port'), acctTag: str(args, 'acctTag') });

  const ytmCall = (args, signedIn) => web.ytm(str(args, 'endpoint'), str(args, 'body', '{}'), signedIn, str(args, 'continuation'));
  const needsFreshCookies = ({ status, body }, endpoint) => status === 401 || status === 403
    || (status === 200 && endpoint === 'browse' && !YTM_CONTENT.some((name) => body.includes(name)));

  return {
    // ---- app, sound output, system media controls, updates, network
    'app.info': async () => ({
      version: app.version, port: media.port, token: media.token, platform: 'linux', machine: computerName(), rawMachine: os.hostname(), accent: accentColor(),
      maximized: window().window.isMaximized(), ytmSignedIn: vault.has('ytm_cookie'), outputDevice: await currentDevice(),
    }),
    'audio.outputDevice': () => currentDevice(),
    'smtc.update': (args) => {
      const hasTrack = bool(args, 'hasTrack', true), playing = bool(args, 'playing');
      keepAwake(hasTrack && playing);
      mpris.update(hasTrack ? { title: str(args, 'title'), artist: str(args, 'artist'), album: str(args, 'album'), art: mediaArt(str(args, 'art')) } : null, playing);
      return true;
    },
    'smtc.state': (args) => { keepAwake(bool(args, 'playing')); mpris.setPlaying(bool(args, 'playing')); return true; },
    'smtc.timeline': (args) => { mpris.setTimeline(num(args, 'pos'), num(args, 'dur')); return true; },
    'smtc.clear': () => { keepAwake(false); mpris.update(null, false); return true; },
    'update.check': () => updater.check(),
    'update.install': async () => {
      const program = await updater.install((percent) => app.emit('update.progress', percent));
      setTimeout(() => app.restart(program), 900);
      return true;
    },
    'sys.openExternal': async (args) => {
      const address = parseUrl(str(args, 'url'));
      if (!address || address.protocol !== 'https:') throw new ApiError('Disallowed external URL');
      if (address.hostname !== 'namu.wiki' && !OPENABLE.some((domain) => isHostMatch(address.hostname, domain))) throw new ApiError('Disallowed external host');
      await shell.openExternal(address.href);
      return true;
    },
    'net.get': (args) => web.get(str(args, 'url'), str(args, 'referer'), int(args, 'timeout', 7000)),
    // B1E2: the ListenBrainz token stays here; the page never gets it back
    'listens.send': (args) => web.listenBrainz('POST', '/1/submit-listens', str(args, 'body'), vault.get('lb_token')),
    'listens.connect': async (args) => {
      const answer = await web.listenBrainz('GET', '/1/validate-token', null, str(args, 'token'));
      if (answer.status === 200 && JSON.parse(answer.body).valid) vault.set('lb_token', str(args, 'token'));
      return answer;
    },
    'listens.forget': () => { vault.set('lb_token', ''); return true; },
    'device.resolveName': (args) => friendlyName(str(args, 'name')),
    'link.start': (args) => deviceLink.start(str(args, 'name')),
    'link.agree': () => { deviceLink.agree(); return true; },
    'link.stop': () => { deviceLink.stop(); return true; },

    // ---- window
    'win.drag': () => { window().startDrag(); return true; },
    'win.dragMove': () => { window().moveDrag(); return true; },
    'win.dragEnd': () => { window().endMove(); return true; },
    'win.resize': (args) => { window().startResize(str(args, 'edge').toLowerCase()); return true; },
    'win.resizeMove': () => { window().moveResize(); return true; },
    'win.resizeEnd': () => { window().endMove(); return true; },
    'win.min': () => { window().window.minimize(); return true; },
    'win.max': () => { window().toggleMaximized(); return true; },
    'win.lang': (args) => { texts.use(str(args, 'lang', 'ko')); window().nameTray(); return true; },
    'win.mini': (args) => { window().setMini(bool(args, 'on')); return true; },
    'win.hotkeys': (args) => window().setHotkeys(bool(args, 'on')),
    'win.close': () => { setImmediate(() => window().window.close()); return true; },
    'win.theme': (args) => { window().setDark(bool(args, 'dark')); return true; },

    // ---- saved keys, settings and the music on this computer
    'vault.get': (args) => vault.get(vaultKey(args)),
    'vault.set': (args) => { vault.set(vaultKey(args), str(args, 'val')); return true; },
    'vault.has': (args) => vault.has(str(args, 'key') === 'ytm_cookie' ? 'ytm_cookie' : vaultKey(args)),
    'store.read': (args) => vault.readStore(str(args, 'name'), str(args, 'fallback', '{}')),
    'store.write': (args) => vault.writeStore(str(args, 'name'), str(args, 'data', '{}')),
    'lib.cached': () => library.cached(),
    'lib.scan': (args) => library.scan(list(args, 'folders'), bool(args, 'rescan')),
    'lib.defaultFolder': () => library.musicFolder,
    'lib.format': (args) => library.formatOf(str(args, 'id')),
    'lib.setCover': async (args) => (await library.setCover(str(args, 'key'), imagePath(args))) && path.basename(library.coverPath(str(args, 'key'))),
    'lib.clearCover': (args) => { library.clearCover(str(args, 'key')); return true; },
    'lib.jpegB64': (args) => library.smallJpeg(imagePath(args)),
    'lib.pickFolder': () => pick({ title: T('음악 폴더 선택'), properties: ['openDirectory'] }),
    'lib.pickImage': async () => {
      const file = await pick({ title: T('커버 이미지 선택'), properties: ['openFile'], filters: [{ name: T('이미지'), extensions: ['jpg', 'jpeg', 'png', 'webp', 'bmp'] }] });
      if (file) pickedImages.add(path.resolve(file));
      return file;
    },
    'lib.paths': () => Object.fromEntries(library.paths.entries()),
    'playlist.pickM3u': async () => {
      const file = await pick({ title: T('M3U / M3U8 플레이리스트 가져오기'), properties: ['openFile'], filters: [{ name: T('플레이리스트'), extensions: ['m3u', 'm3u8'] }] });
      if (!file) return null;
      const stat = fs.statSync(file);
      if (stat.size > 4 * 1024 * 1024) throw new ApiError('플레이리스트 파일은 4MB 이하만 불러올 수 있어요');
      const text = fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, '');
      return { name: path.parse(file).name, dir: path.dirname(file), text };
    },
    'playlist.saveM3u': async (args) => {
      const safe = str(args, 'name', 'playlist').replace(/[\\/:*?"<>|]/g, '_');
      const { canceled, filePath } = await dialog.showSaveDialog(window().window, {
        title: T('M3U8 플레이리스트 내보내기'),
        defaultPath: safe + '.m3u8',
        filters: [{ name: T('M3U8 플레이리스트'), extensions: ['m3u8'] }],
      });
      if (canceled || !filePath) return { ok: false };
      fs.writeFileSync(filePath, str(args, 'text', '#EXTM3U\n'), 'utf8');
      return { ok: true, path: filePath };
    },
    'image.save': async (args) => {
      const png = Buffer.from(str(args, 'data'), 'base64');
      if (png.length > 30 * 1024 * 1024 || png.toString('latin1', 1, 4) !== 'PNG') throw new ApiError('이미지를 저장하지 못했어요');
      const safe = str(args, 'name', 'lyrics').replace(/[\\/:*?"<>|]/g, '_').slice(0, 80);   // file names have at most 255 bytes
      const { canceled, filePath } = await dialog.showSaveDialog(window().window, {
        title: T('가사 이미지 저장'), defaultPath: safe + '.png', filters: [{ name: T('이미지'), extensions: ['png'] }],
      });
      if (canceled || !filePath) return { ok: false };
      fs.writeFileSync(filePath, png);
      return { ok: true, path: filePath };
    },
    'lyrics.embedded': (args) => library.readEmbeddedLyrics(str(args, 'id')),
    'lyrics.pickFile': async () => {
      const file = await pick({ title: T('로컬 가사 파일 선택'), properties: ['openFile'], filters: [{ name: T('가사 파일'), extensions: ['lrc', 'txt', 'srt'] }, { name: T('모든 파일'), extensions: ['*'] }] });
      return file ? readLyrics(file) : null;
    },
    'cache.size': () => library.cacheSize(),
    'cache.clear': () => { library.clearArt(); return true; },
    'backup.export': async (args) => {
      const backup = require('./backup');
      const d = new Date();
      const stamp = d.getFullYear() + String(d.getMonth() + 1).padStart(2, '0') + String(d.getDate()).padStart(2, '0');
      const { canceled, filePath } = await dialog.showSaveDialog(window().window, {
        title: T('백업 파일 저장'),
        defaultPath: `Prism_Backup_${stamp}.zip`,
        filters: [{ name: T('프리즘 백업'), extensions: ['zip'] }],
      });
      if (canceled || !filePath) return { ok: false };
      backup.writeBackup(filePath, {
        version: app.version,
        prefs: str(args, 'prefs', '{}'),
        recap: str(args, 'recap', '{}'),
        smart: str(args, 'smart', '[]'),
        shared: str(args, 'shared', '[]'),
        songs: str(args, 'songs', '[]'),
        lyrics: args.lyrics,
        coverDir: library.coverDir,
      });
      return { ok: true, path: filePath };
    },
    'backup.import': async () => {
      const backup = require('./backup');
      const file = await pick({ title: T('백업 파일에서 복원'), properties: ['openFile'], filters: [{ name: T('프리즘 백업'), extensions: ['zip'] }] });
      if (!file) return { ok: false, canceled: true };
      return backup.readBackup(file, library.coverDir);
    },

    // ---- Spotify
    'auth.reset': (args) => { media.expectSignIn(str(args, 'state')); return true; },
    'auth.poll': () => media.takeSignIn(),
    'spotify.tokenReq': (args) => web.spotifyToken(str(args, 'form')),
    'spotify.api': (args) => web.spotify({
      method: str(args, 'method', 'GET'), path: str(args, 'path'), body: str(args, 'body', null), contentType: str(args, 'contentType'), token: str(args, 'token'),
      acceptLanguage: str(args, 'acceptLanguage'),
    }),
    'spotify.sdkStart': (args) => { spotify.start(str(args, 'deviceName')); return true; },
    'spotify.sdkStop': () => { spotify.stop(); return true; },
    'spotify.sdkToken': (args) => { spotify.giveToken(str(args, 'token')); return true; },
    'spotify.sdkCmd': (args) => { spotify.command(str(args, 'cmd'), num(args, 'arg')); return true; },

    // ---- YouTube Music
    'ytm.syncCookies': async () => { await ytm.saveCookies(); return vault.has('ytm_cookie'); },
    'ytm.api': async (args) => {
      const signedIn = bool(args, 'auth', true), answer = await ytmCall(args, signedIn);
      if (!signedIn || !needsFreshCookies(answer, str(args, 'endpoint')) || !await ytm.saveCookies()) return answer;
      return ytmCall(args, true);
    },
    'ytm.login': () => ytm.signIn(window().window),
    'ytm.logout': async () => { await ytm.signOut(); return true; },
    'ytm.play': (args) => { ytm.play(args); return true; },
    'ytm.cmd': (args) => { ytm.command(str(args, 'cmd'), num(args, 'arg')); return true; },

    // ---- TIDAL
    'tidal.tokenReq': (args) => web.tidalToken(str(args, 'form')),
    'tidal.api': (args) => web.tidal({ method: str(args, 'method', 'GET'), path: str(args, 'path'), body: str(args, 'body', null), token: str(args, 'token') }),
    'tidal.sdkStart': (args) => { tidal.start(bool(args, 'webMode'), str(args, 'quality', 'LOSSLESS')); return true; },
    'tidal.sdkStop': () => { tidal.stop(); return true; },
    'tidal.sdkCreds': (args) => { tidal.giveCredentials(args); return true; },
    'tidal.sdkLoad': (args) => {
      tidal.load({ trackId: str(args, 'trackId'), albumId: str(args, 'albumId'), seekMs: num(args, 'seekMs'), gen: int(args, 'gen'), webMode: bool(args, 'webMode', tidal.webMode) });
      return true;
    },
    'tidal.sdkCmd': (args) => { tidal.command(str(args, 'cmd'), num(args, 'arg'), str(args, 'str')); return true; },
    'tidal.openDialog': (args) => { tidal.openWindow(window().window, str(args, 'mode', 'webLogin'), str(args, 'url', 'https://tidal.com/'), str(args, 'title', 'TIDAL')); return true; },
    'tidal.webSignOut': async () => { await tidal.signOut(); return true; },

    // ---- Override and sharing songs with other devices
    'localShare.registerHost': (args) => localShare.share(list(args, 'trackIds')),
    'localShare.registerRemote': (args) => ({
      sessionId: localShare.connect({
        host: str(args, 'host'), port: int(args, 'port'), acctTag: str(args, 'acctTag'), token: str(args, 'token'), peerId: str(args, 'peerId'), peerName: str(args, 'peerName', 'Prism'),
      }),
    }),
    'override.config': async (args) => { await override.configure(args); return override.selfInfo(); },
    'hasOverridePasskey': () => override.hasPasskey(),
    'get_override_passkey': () => override.passkey(),
    'set_override_passkey': (args) => { override.setPasskey(str(args, 'val')); return true; },
    'override.setBgPolicy': (args) => { window().setKeepInTray(bool(args, 'enabled')); return bool(args, 'enabled'); },
    'override.selfInfo': () => override.selfInfo(),
    'override.peers': () => override.getPeers(),
    'override.probe': () => { override.probe(); return override.getPeers(); },
    'override.snapshot': (args) => { override.updateSnapshot(args); return true; },
    'override.send': (args) => override.send(target(args), object(args, 'payload')),
    'override.control': (args) => override.send(target(args), object(args, 'payload')),
    'override.pull': (args) => override.pull(target(args)),
  };

  /** Covers for the desktop's media controls: files on the disk are handed over as such. */
  function mediaArt(url) {
    const address = parseUrl(url);
    if (!address) return '';
    const folder = { 'art.prism.local': library.artDir, 'covers.prism.local': library.coverDir }[address.hostname];
    if (folder) return pathToFileURL(path.join(folder, path.basename(decodeURIComponent(address.pathname)))).href;
    return address.hostname === 'prism.local' ? '' : url;
  }
}

function readLyrics(file) {
  const { size } = fs.statSync(file);
  if (size > MAX_LYRICS) throw new ApiError('가사 파일은 2MB 이하만 불러올 수 있어요');
  const data = fs.readFileSync(file);
  let text;
  try { text = new TextDecoder('utf-8', { fatal: true }).decode(data); } catch { text = new TextDecoder('euc-kr').decode(data); }
  return { name: path.basename(file), text };
}

module.exports = { createCommands, keepAwake };

'use strict';
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { app, components, ipcMain, safeStorage, session } = require('electron');
const { version } = require('./generated/version.json');

const PEER_ID = /^[A-Za-z0-9._:-]{1,64}$/;
const AUDIO = /\.(mp3|m4a|aac|flac|wav|ogg|opus|wma)$/i;
const options = readArguments(process.argv.slice(1));

function readArguments(args) {
  const config = process.env.XDG_CONFIG_HOME || path.join(os.homedir(), '.config');
  const found = { dataDir: process.env.ONEUI_PRISM_DATA || path.join(config, 'prism-music'), pull: '', files: [] };
  for (let i = 0; i < args.length; i++) {
    const next = args[i + 1];
    if (args[i] === '--data-dir' && next) found.dataDir = path.resolve(args[++i]);
    else if (args[i] === '--override-pull' && PEER_ID.test((next || '').trim())) found.pull = args[++i].trim();
    else if (args[i] !== '.' && !args[i].startsWith('-') && AUDIO.test(args[i])) found.files.push(path.resolve(args[i]));
  }
  return found;
}

// where windows can be moved by the program itself, as on Windows; Wayland alone does not allow that
if (process.env.DISPLAY && !app.commandLine.hasSwitch('ozone-platform')) app.commandLine.appendSwitch('ozone-platform', 'x11');
app.commandLine.appendSwitch('disable-features', 'HardwareMediaKeyHandling,MediaSessionService,IntensiveWakeUpThrottling');
for (const name of ['disable-background-timer-throttling', 'disable-renderer-backgrounding', 'disable-backgrounding-occluded-windows']) app.commandLine.appendSwitch(name);
app.setName('prism-music');
app.setDesktopName('prism-music.desktop');
fs.mkdirSync(options.dataDir, { recursive: true, mode: 0o700 });
app.setPath('userData', options.dataDir);
app.setPath('sessionData', path.join(options.dataDir, 'browser'));

if (!app.requestSingleInstanceLock({ pull: options.pull, files: options.files })) app.exit(0);
else app.whenReady().then(start).catch((error) => { console.error(error); app.exit(1); });

async function start() {
  const { Vault } = require('./vault');
  const { WebApi } = require('./web-api');
  const { Library } = require('./library');
  const { LocalShare } = require('./local-share');
  const { MediaServer } = require('./media-server');
  const { Override } = require('./override');
  const { Bluetooth } = require('./ble');
  const { Mpris } = require('./mpris');
  const { Updater } = require('./updater');
  const { MainWindow } = require('./main-window');
  const { setUpHiddenPages, PARTITION } = require('./hidden-page');
  const { SpotifyPlayer, YtmPlayer, TidalPlayer } = require('./players');
  const { createCommands, keepAwake } = require('./commands');
  const { watchDevice } = require('./audio-device');
  const { parseObject } = require('./util');
  const dbus = require('dbus-next');

  const prism = { version };
  const emit = prism.emit = (event, data) => { if (prism.mainWindow) prism.mainWindow.emit(event, data); };
  const playerSession = session.fromPartition(PARTITION);

  const vault = prism.vault = new Vault(options.dataDir, safeStorage);
  prism.web = new WebApi({ vault, version, locale: () => app.getLocale() });
  const library = prism.library = new Library({ dataDir: options.dataDir, musicFolder: musicFolder(), toJpeg: (data, quality) => prism.mainWindow.toJpeg(data, quality) });
  const override = prism.override = new Override({ vault, library, ble: new Bluetooth(dbus), version, emit: onOverride });
  override.localShare = prism.localShare = new LocalShare({ library, override });
  const media = prism.media = new MediaServer({ library, localShare: prism.localShare, onSignIn: () => { emit('auth.callback', media.takeSignIn()); prism.mainWindow.bringToFront(); } });
  await media.start();

  setUpHiddenPages(playerSession, ipcMain);
  prism.spotify = new SpotifyPlayer(emit);
  prism.ytm = new YtmPlayer({ emit, vault, session: playerSession });
  prism.tidal = new TidalPlayer({ emit, session: playerSession });
  prism.mpris = new Mpris(dbus, {
    onCommand: (command, seconds) => (command === 'seek' ? emit('media.seek', Math.round(seconds * 1000)) : emit('media.key', command)),
    onRaise: () => prism.mainWindow.bringToFront(),
    onQuit: () => prism.mainWindow.quit(),
  });
  prism.mpris.start().catch((error) => console.error('mpris:', error.message));
  prism.updater = new Updater({ web: prism.web, version, appDir: path.dirname(process.execPath) });
  prism.restart = (program) => { app.releaseSingleInstanceLock(); spawn(program, [], { detached: true, stdio: 'ignore' }).unref(); prism.mainWindow.quit(); };

  const silence = () => {
    keepAwake(false);
    prism.mpris.update(null, false);
    emit('window.hidden', true);
    prism.spotify.silence();
    prism.ytm.silence();
  };
  const testSize = process.env.PRISM_TEST_SIZE && { width: Number(process.env.PRISM_TEST_SIZE.split('x')[0]), height: Number(process.env.PRISM_TEST_SIZE.split('x')[1]) };
  prism.mainWindow = new MainWindow({
    dataDir: options.dataDir, library, testSize, onClose: silence,
    onVisibility: (visible) => { override.setForeground(visible); prism.ytm.setWindowHidden(!visible); },
  });
  const { mainWindow } = prism;

  // ---- what the page asks for
  const commands = createCommands(prism);
  ipcMain.on('page-message', async (event, text) => {
    if (!mainWindow.isPage(event.sender, event.senderFrame)) return;
    const { id, method, args } = parseObject(text);
    try {
      if (!Object.hasOwn(commands, method)) throw new Error('Unknown method: ' + method);
      mainWindow.post({ id, ok: true, data: await commands[method](args || {}) ?? null });
    } catch (error) { mainWindow.post({ id, ok: false, error: error.message }); }
  });
  ipcMain.on('page-drop', async (event, paths) => {
    if (!mainWindow.isPage(event.sender, event.senderFrame)) return;
    playFiles(paths);
  });
  async function playFiles(paths) {
    if (!paths || !paths.length) return;
    const tracks = await library.importPaths(paths);
    await mainWindow.ready;
    if (tracks.length) emit('drop.tracks', tracks);
  }

  function onOverride(event, data) {
    if (event === 'override.incoming' && mainWindow && mainWindow.keepInTray) mainWindow.bringToFront();
    if (!mainWindow) return;
    if (mainWindow.isReady) emit(event, data);
    else if (event === 'override.incoming') mainWindow.ready.then(() => emit(event, data));
  }

  const pullFrom = async (peerId) => { if (PEER_ID.test(peerId || '')) { await mainWindow.ready; emit('override.pullById', peerId); } };
  app.on('second-instance', (event, argv, folder, data) => { mainWindow.bringToFront(); pullFrom(data && data.pull); playFiles(data && data.files); });
  if (options.pull) pullFrom(options.pull);
  playFiles(options.files);
  const stopWatching = watchDevice((device) => emit('audio.deviceChanged', device));
  mainWindow.ready.then(() => ytmCookies());
  // Spotify and TIDAL need the Widevine module, which the program fetches from Google on its first start
  if (components) components.whenReady().catch((error) => console.error('widevine:', error.message));

  async function ytmCookies() { try { await prism.ytm.saveCookies(); } catch {} }

  mainWindow.window.on('closed', () => {
    override.stop();
    prism.mpris.stop();
    media.stop();
    stopWatching();
    app.exit(0);
  });
  app.on('before-quit', () => { mainWindow.quitting = true; });
}

function musicFolder() {
  try { return app.getPath('music'); } catch { return path.join(os.homedir(), 'Music'); }
}

'use strict';

const ROOT = 'org.mpris.MediaPlayer2';
const PLAYER = ROOT + '.Player';
const PATH = '/org/mpris/MediaPlayer2';
const NO_TRACK = '/org/mpris/MediaPlayer2/TrackList/NoTrack';

const micros = (seconds) => BigInt(Math.max(0, Math.round((seconds || 0) * 1e6)));

/**
 * The media controls of the desktop (GNOME, KDE, playerctl, headset buttons). `onCommand` gets play, pause, toggle, next,
 * prev and seek (with the position in seconds).
 */
class Mpris {
  constructor(dbus, { onCommand, onRaise, onQuit }) {
    this.dbus = dbus;
    this.onCommand = onCommand;
    this.onRaise = onRaise;
    this.onQuit = onQuit;
    this.track = null;
    this.playing = false;
    this.position = 0;
    this.positionAt = Date.now();
    this.length = 0;
    this.serial = 0;
  }

  async start() {
    const bus = this.dbus.sessionBus();
    bus.on('error', () => { this.player = null; });
    this.bus = bus;
    const { root, player } = createInterfaces(this.dbus, this);
    bus.export(PATH, root);
    bus.export(PATH, player);
    await bus.requestName(`${ROOT}.prism`, 0);
    this.player = player;
  }

  stop() {
    if (this.bus) { try { this.bus.disconnect(); } catch {} }
    this.player = this.bus = null;
  }

  status() {
    return this.track ? (this.playing ? 'Playing' : 'Paused') : 'Stopped';
  }

  metadata() {
    const { Variant } = this.dbus;
    if (!this.track) return { 'mpris:trackid': new Variant('o', NO_TRACK) };
    const { title, artist, album, art } = this.track;
    const values = {
      'mpris:trackid': new Variant('o', '/com/prism/track/' + this.serial),
      'xesam:title': new Variant('s', title || '프리즘'),
      'xesam:artist': new Variant('as', artist ? [artist] : []),
      'xesam:album': new Variant('s', album || ''),
    };
    if (this.length > 0) values['mpris:length'] = new Variant('x', micros(this.length));
    if (art) values['mpris:artUrl'] = new Variant('s', art);
    return values;
  }

  currentPosition() {
    return this.position + (this.playing ? (Date.now() - this.positionAt) / 1000 : 0);
  }

  update(track, playing) {
    const changed = JSON.stringify(track) !== JSON.stringify(this.track);
    const newSong = !this.track || !track || track.title !== this.track.title || track.artist !== this.track.artist;
    this.track = track;
    if (newSong) { this.serial++; this.length = 0; this.position = 0; this.positionAt = Date.now(); }
    this.setPlaying(playing && !!track, changed);
  }

  setPlaying(playing, metadataChanged = false) {
    this.position = this.currentPosition();
    this.positionAt = Date.now();
    this.playing = playing;
    const changed = { PlaybackStatus: this.status(), CanPlay: !!this.track, CanPause: !!this.track, CanSeek: !!this.track, CanGoNext: !!this.track, CanGoPrevious: !!this.track };
    if (metadataChanged) changed.Metadata = this.metadata();
    this.announce(changed);
  }

  setTimeline(position, length) {
    const jumped = Math.abs(position - this.currentPosition()) > 2;
    const resized = Math.abs(length - this.length) > 0.5;
    this.position = position;
    this.positionAt = Date.now();
    this.length = length;
    if (resized) this.announce({ Metadata: this.metadata() });
    if (jumped && this.player) this.player.Seeked(micros(position));
  }

  announce(changed) {
    if (!this.player) return;
    try { this.dbus.interface.Interface.emitPropertiesChanged(this.player, changed, []); } catch {}
  }
}

function createInterfaces({ interface: { Interface } }, mpris) {
  class Root extends Interface {
    constructor() { super(ROOT); }
    get CanQuit() { return true; }
    get CanRaise() { return true; }
    get HasTrackList() { return false; }
    get Identity() { return '프리즘'; }
    get DesktopEntry() { return 'prism-music'; }
    get SupportedUriSchemes() { return []; }
    get SupportedMimeTypes() { return []; }
    Raise() { mpris.onRaise(); }
    Quit() { mpris.onQuit(); }
  }
  const reads = (signatures) => Object.fromEntries(Object.entries(signatures).map(([name, signature]) => [name, { signature, access: 'read' }]));
  Root.configureMembers({
    properties: reads({ CanQuit: 'b', CanRaise: 'b', HasTrackList: 'b', Identity: 's', DesktopEntry: 's', SupportedUriSchemes: 'as', SupportedMimeTypes: 'as' }),
    methods: { Raise: {}, Quit: {} },
  });

  class Player extends Interface {
    constructor() { super(PLAYER); }
    get PlaybackStatus() { return mpris.status(); }
    get Rate() { return 1; }
    get MinimumRate() { return 1; }
    get MaximumRate() { return 1; }
    get Metadata() { return mpris.metadata(); }
    get Position() { return micros(mpris.currentPosition()); }
    get CanGoNext() { return !!mpris.track; }
    get CanGoPrevious() { return !!mpris.track; }
    get CanPlay() { return !!mpris.track; }
    get CanPause() { return !!mpris.track; }
    get CanSeek() { return !!mpris.track; }
    get CanControl() { return true; }
    Next() { mpris.onCommand('next'); }
    Previous() { mpris.onCommand('prev'); }
    Pause() { mpris.onCommand('pause'); }
    PlayPause() { mpris.onCommand('toggle'); }
    Stop() { mpris.onCommand('pause'); }
    Play() { mpris.onCommand('play'); }
    Seek(offset) { mpris.onCommand('seek', Math.max(0, mpris.currentPosition() + Number(offset) / 1e6)); }
    SetPosition(track, position) { mpris.onCommand('seek', Number(position) / 1e6); }
    Seeked(position) { return position; }
  }
  Player.configureMembers({
    properties: reads({
      PlaybackStatus: 's', Rate: 'd', MinimumRate: 'd', MaximumRate: 'd', Metadata: 'a{sv}', Position: 'x',
      CanGoNext: 'b', CanGoPrevious: 'b', CanPlay: 'b', CanPause: 'b', CanSeek: 'b', CanControl: 'b',
    }),
    methods: {
      Next: {}, Previous: {}, Pause: {}, PlayPause: {}, Stop: {}, Play: {}, Seek: { inSignature: 'x' }, SetPosition: { inSignature: 'ox' },
    },
    signals: { Seeked: { signature: 'x' } },
  });
  return { root: new Root(), player: new Player() };
}

module.exports = { Mpris };

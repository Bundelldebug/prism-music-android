'use strict';
const fs = require('node:fs');
const net = require('node:net');
const { ApiError, sleep, randomHex, str, num, int, bool, list, object, parseObject, parseUrl, fileExists } = require('./util');
const { friendlyName, computerName } = require('./device-names');
const { KeyRing } = require('./override-crypto');
const {
  TCP_PORT, Broadcaster, ownAddresses, cleanIpv4, isPrivateAddress, splitAddress, connect, frame, readFrame, writeFinalFrame, race, findOpen,
  lanNeighbours, tailscaleHosts,
} = require('./override-net');

const PLATFORM = 'linux';
const SOURCES = ['spotify', 'ytm', 'tidal', 'local'];
const FORM_FACTORS = ['phone', 'foldable', 'tablet', 'watch', 'pc', 'tv'];
const ART_HOSTS = ['scdn.co', 'spotifycdn.com', 'ytimg.com', 'ggpht.com', 'googleusercontent.com', 'mzstatic.com', 'tidal.com'];
const MIN_PASSKEY = 6;
const MAX_PASSKEY = 128;
const OFFLINE_AFTER = 35000;
const FORGET_AFTER = 30 * 86400000;
const MAX_PEER_HOSTS = 8;

const cut = (text, length) => String(text || '').slice(0, length);
const plainId = (id) => id.replace(/^local:/i, '');
const parseHosts = (text) => [...new Set(String(text || '').split(/[,;\s]+/).filter((host) => host && !host.startsWith('127.') && host !== '::1'))];

/** Covers of other devices: only short https addresses of the music services' own picture servers. */
function safeArt(url) {
  const address = url && url.length <= 512 ? parseUrl(url) : null;
  if (!address || address.protocol !== 'https:' || address.username) return '';
  return ART_HOSTS.some((host) => address.hostname === host || address.hostname.endsWith('.' + host)) ? url : '';
}

/**
 * Finds the user's other Prism devices and hands songs over between them. Devices trust each other through the passkey the
 * user typed on each of them. Events go to `emit`; `localShare` streams songs that are stored on one device.
 */
class Override {
  constructor({ vault, library, ble, version, emit }) {
    Object.assign(this, { vault, library, ble, version, emit });
    this.keys = new KeyRing();
    this.peers = new Map();
    this.enabled = false;
    this.running = false;
    this.deviceName = computerName();
    this.formFactor = 'pc';
    this.source = '';
    this.playing = false;
    this.snapshot = {};
    this.snapshotAt = 0;
    this.customHosts = parseHosts(vault.get('override_custom_hosts'));
    this.heardHosts = [];
    this.foreground = true;
    this.lastBeacon = this.lastProbeAnswer = this.lastGreeting = this.lastSweep = 0;
    this.configuring = Promise.resolve();
  }

  get deviceId() {
    let id = this.vault.get('override_device_id');
    if (!id) {
      id = 'pc-' + randomHex(12);
      this.vault.set('override_device_id', id);
    }
    return id;
  }

  listeningPort() {
    return this.port || TCP_PORT;
  }

  // ---- settings
  passkey() {
    return this.vault.get('override_passkey').trim();
  }

  hasPasskey() {
    return this.passkey().length >= MIN_PASSKEY;
  }

  setPasskey(value) {
    const passkey = String(value || '').trim();
    if (passkey && (passkey.length < MIN_PASSKEY || passkey.length > MAX_PASSKEY)) throw new ApiError('Passkey must be 6-128 characters');
    this.vault.set('override_passkey', passkey);
    this.keys.forget();
  }

  configure(args) {
    this.configuring = this.configuring.then(() => this.applySettings(args)).catch((error) => console.error('override:', error.message));
    return this.configuring;
  }

  async applySettings(args) {
    const formFactor = str(args, 'ff').trim().toLowerCase();
    this.formFactor = FORM_FACTORS.includes(formFactor) ? formFactor : 'pc';
    this.deviceName = cut(str(args, 'ownName').trim(), 40) || computerName();
    this.enabled = bool(args, 'enabled');
    if (str(args, 'src') || !object(this.snapshot, 'track')) {
      this.source = str(args, 'src');
      this.playing = bool(args, 'playing');
    }
    if (args && args.customHosts !== undefined && args.customHosts !== null) {
      this.vault.set('override_custom_hosts', str(args, 'customHosts').trim());
      this.customHosts = parseHosts(str(args, 'customHosts'));
    }
    await this.keys.load(list(args, 'accounts'), this.enabled && this.hasPasskey() ? this.passkey() : '');
    if (this.enabled && this.keys.size > 0) {
      this.refreshPeers();
      await this.start();
    } else {
      this.stop();
      this.peers.clear();
    }
    this.notify();
  }

  selfInfo() {
    return {
      id: this.deviceId, name: this.deviceName, port: this.port || 0, enabled: this.enabled, running: this.running,
      hasPasskey: this.hasPasskey(), tags: this.keys.keys().map((key) => key.tag),
    };
  }

  // ---- what plays here
  updateSnapshot(snapshot) {
    const id = () => { const track = object(this.snapshot, 'track'); return str(track, 'id') || str(track, 'uri'); };
    const before = id() + this.playing;
    this.snapshot = snapshot || {};
    this.snapshotAt = Date.now();
    this.source = str(this.snapshot, 'source');
    this.playing = bool(this.snapshot, 'playing');
    if (this.running && (before !== id() + this.playing || Date.now() - this.lastBeacon > 1800)) this.sendBeacon();
  }

  trackSummary() {
    const source = str(this.snapshot, 'source'), track = object(this.snapshot, 'track');
    const st = SOURCES.includes(source);
    if (!track || !st) return { st, tid: '', title: '', artist: '', art: '', posMs: 0, durMs: 0 };
    return {
      st,
      tid: cut(str(track, 'id') || str(track, 'uri'), 64),
      title: cut(str(track, 'title') || str(track, 'name'), 60),
      artist: cut(str(track, 'artist'), 48),
      art: cut(str(track, 'art'), 260),
      posMs: Math.max(0, int(this.snapshot, 'positionMs')),
      durMs: Math.max(0, int(track, 'duration')),
    };
  }

  /** The library id of the song playing now, if it is a file on this computer and the one announced as `announcedId`. */
  playingFileId(announcedId) {
    const track = object(this.snapshot, 'track'), id = str(track, 'id') || str(track, 'uri');
    return this.source === 'local' && id && id.slice(0, 64) === announcedId ? str(track, 'rawId') || id : '';
  }

  /** The song playing now with its position moved up to this moment, or null. */
  liveSnapshot() {
    if (!object(this.snapshot, 'track')) return null;
    const live = { ...this.snapshot };
    if (this.playing) live.positionMs = int(live, 'positionMs') + Math.min(600000, Date.now() - this.snapshotAt);
    if (str(live, 'source') === 'local' && !object(live, 'share')) this.shareSongs(live);
    return live;
  }

  shareSongs(live) {
    const queue = list(live, 'queue').filter((track) => track && typeof track === 'object');
    const idIn = (track) => str(track, 'rawId') || str(track, 'id');
    const ids = new Set([...queue, live.track].map(idIn).filter(Boolean));
    live.track = this.describeShared(live.track, idIn(live.track));
    if (queue.length) live.queue = queue.map((track) => this.describeShared(track, idIn(track)));
    if (ids.size) live.share = this.localShare.share([...ids]);
  }

  describeShared(track, id) {
    const file = this.library.pathOf(plainId(id));
    const shared = { ...track, art: '', originDeviceId: str(track, 'originDeviceId') || this.deviceId, originTrackId: str(track, 'originTrackId') || plainId(id) };
    if (fileExists(file)) shared.fileSize = fs.statSync(file).size;
    return shared;
  }

  // ---- other devices
  refreshPeers() {
    const fallback = (this.keys.shared() || this.keys.keys()[0]).tag;
    for (const peer of this.peers.values()) if (!this.keys.has(peer.acctTag)) peer.acctTag = fallback;
    for (const saved of list(parseObject(this.vault.readStore('override_known_peers', '{}')), 'peers')) {
      const id = str(saved, 'id'), seen = num(saved, 'lastSeenMs');
      if (!id || id === this.deviceId || this.peers.has(id) || seen < Date.now() - FORGET_AFTER) continue;
      const hosts = list(saved, 'hosts').map(cleanIpv4).filter(isPrivateAddress);
      const host = str(saved, 'host');
      this.peers.set(id, {
        ...newPeer(id), name: str(saved, 'name', 'Prism'), platform: str(saved, 'platform', 'android'), formFactor: str(saved, 'formFactor'),
        host, hosts: [...new Set([host, ...hosts].filter(Boolean))], port: int(saved, 'port', TCP_PORT),
        acctTag: this.keys.has(str(saved, 'acctTag')) ? str(saved, 'acctTag') : fallback, version: str(saved, 'version'), lastSeenMs: seen,
      });
    }
  }

  savePeers() {
    const saved = [...this.peers.values()].sort((a, b) => b.lastSeenMs - a.lastSeenMs).slice(0, 12)
      .map(({ id, name, platform, formFactor, host, hosts, port, acctTag, version, lastSeenMs }) => ({ id, name, platform, formFactor, host, hosts, port, acctTag, version, lastSeenMs }));
    this.vault.writeStore('override_known_peers', JSON.stringify({ peers: saved }));
  }

  /** The known devices, those in reach first. */
  getPeers() {
    if (this.markSilentPeers()) this.notify();
    return this.describePeers();
  }

  describePeers() {
    return [...this.peers.values()].sort((a, b) => b.online - a.online || b.lastSeenMs - a.lastSeenMs)
      .map(({ bleAddress, ...peer }) => ({ ...peer, hosts: [...peer.hosts] }));
  }

  markSilentPeers() {
    let changed = false;
    for (const [id, peer] of this.peers) {
      const silent = Date.now() - peer.lastSeenMs;
      if (silent > FORGET_AFTER) { this.peers.delete(id); changed = true; }
      else if (peer.online && silent > OFFLINE_AFTER) { Object.assign(peer, NOTHING_PLAYING, { online: false }); changed = true; }
    }
    return changed;
  }

  notify() {
    this.emit('override.peersChanged', this.describePeers());
  }

  /** Takes in what another device says about itself. */
  heardFrom(peerId, about, host, port, tag) {
    const address = cleanIpv4(host);
    if (!peerId || peerId === this.deviceId || !(port > 0 && port <= 65535)) return;
    const known = this.peers.get(peerId), peer = known || newPeer(peerId);
    const before = JSON.stringify(describeForChange(peer));
    const keepTag = this.keys.isShared(tag) && this.keys.has(peer.acctTag) && !this.keys.isShared(peer.acctTag);
    Object.assign(peer, {
      online: true, lastSeenMs: Date.now(), port,
      name: friendlyName(about.name) || about.name || 'Prism', platform: about.platform, formFactor: about.formFactor || peer.formFactor,
      host: address || peer.host, acctTag: keepTag ? peer.acctTag : tag, version: str(about.info, 'ver'),
      source: str(about.info, 'src'), playing: about.playing,
      streamable: bool(about.info, 'st', SOURCES.includes(str(about.info, 'src'))),
      trackId: str(about.info, 'tid'), trackTitle: str(about.info, 'title'), trackArtist: str(about.info, 'artist'), trackArt: safeArt(str(about.info, 'art')),
      posMs: Math.max(0, int(about.info, 'posMs')), durMs: Math.max(0, int(about.info, 'durMs')),
    });
    // B1B4: an address of this computer is never another device's (a shared VPN range, or one that moved here)
    const own = ownAddresses();
    const told = list(about.info, 'ips').map(cleanIpv4).filter(isPrivateAddress);
    const hosts = [...new Set([address, ...peer.hosts, ...told].filter((h) => h && !own.includes(h)))].slice(0, MAX_PEER_HOSTS);
    const moved = !known || hosts.join() !== peer.hosts.join();
    peer.hosts = hosts;
    this.peers.set(peerId, peer);
    this.rememberHost(address);
    if (moved) this.savePeers();
    if (!known || before !== JSON.stringify(describeForChange(peer))) this.notify();
  }

  rememberHost(host) {
    if (!host || host.startsWith('127.')) return;
    const known = parseHosts(this.vault.get('override_known_hosts'));
    if (known[0] !== host) this.vault.set('override_known_hosts', [host, ...known.filter((item) => item !== host)].slice(0, 8).join(','));
  }

  /** An address answered as some other device: the one we wanted has moved on. */
  forgetHost(peerId, host) {
    const peer = this.peers.get(peerId);
    if (!peer) return;
    peer.hosts = peer.hosts.filter((item) => item !== host);
    if (peer.host === host) peer.host = peer.hosts[0] || '';
    this.savePeers();
  }

  async directHosts() {
    const own = ownAddresses();
    const hosts = [
      ...this.customHosts, ...[...this.peers.values()].flatMap((peer) => peer.hosts),
      ...parseHosts(this.vault.get('override_known_hosts')), ...this.heardHosts, ...await tailscaleHosts(),
    ];
    return [...new Set(hosts)].filter((address) => address && !own.includes(splitAddress(address).host));
  }

  /** Addresses worth telling another device about: it may not be able to find them itself. */
  async hostsToShare() {
    return (await this.directHosts()).filter((address) => isPrivateAddress(splitAddress(address).host)).slice(0, 24);
  }

  learnHosts(addresses) {
    const own = ownAddresses();
    for (const item of addresses) {
      const address = String(item || '').trim(), { host } = splitAddress(address);
      if (address.length > 64 || !isPrivateAddress(host) || own.includes(host) || this.heardHosts.includes(address)) continue;
      this.heardHosts = [...this.heardHosts, address].slice(-32);
    }
  }

  // ---- listening
  async start() {
    if (this.running) { this.sendBeacon(); return; }
    this.running = true;
    const server = net.createServer({ allowHalfOpen: true }, (socket) => {
      socket.on('error', () => {});
      this.answer(socket).catch(() => socket.destroy());
    });
    this.server = server;
    this.port = await listen(server, TCP_PORT).catch(() => listen(server, 0)).catch(() => 0);
    if (!this.port) { this.running = false; return; }
    this.broadcaster = new Broadcaster((message, address) => this.heardBroadcast(message, address));
    this.broadcaster.start();
    this.ble.start((tag, devHash, address) => {
      let matched = false;
      for (const peer of this.peers.values()) {
        const h = peer.devHash || require('node:crypto').createHash('sha256').update(peer.id).digest('hex').slice(0, 8);
        if (peer.acctTag === tag || (devHash && h === devHash)) { peer.bleAddress = address; matched = true; }
      }
      if (!matched && devHash) this.probeUnknownBle(tag, devHash, address);
    });
    const primaryKey = this.keys.shared() || this.keys.keys()[0];
    if (primaryKey && this.ble.startServer) {
      this.ble.startServer({
        tag: primaryKey.tag,
        deviceId: this.deviceId,
        playing: this.playing,
        onIncoming: (text) => this.answerEnvelope(text, 'ble'),
      }).catch(() => {});
    }
    this.scheduleRound(250);
  }

  async answerEnvelope(rawText, senderHost) {
    const opened = this.enabled ? this.keys.openMessage(rawText) : null;
    if (!opened) return '';
    const { key, body } = opened;
    const reply = { ok: true, ts: Date.now(), nonce: randomHex(12), deviceName: this.deviceName, deviceId: this.deviceId, platform: PLATFORM };
    const meant = str(body, 'to');
    if (str(body, 'senderId') === this.deviceId || (meant && meant !== this.deviceId)) Object.assign(reply, { ok: false, error: 'wrong_device' });
    else if (!await this.runCommand(body, reply, key.tag, senderHost)) return '';
    return this.keys.sealMessage(key, reply);
  }

  async probeUnknownBle(tag, devHash, address) {
    if (!this.bleProbes) this.bleProbes = new Map();
    const last = this.bleProbes.get(devHash) || 0;
    if (Date.now() - last < 60000) return;
    this.bleProbes.set(devHash, Date.now());
    const key = this.keys.get(tag) || this.keys.shared() || this.keys.keys()[0];
    if (!key) return;
    const payload = { cmd: 'hello', v: 1, senderId: this.deviceId, senderName: this.deviceName, senderPlatform: PLATFORM, ff: this.formFactor, senderPort: this.listeningPort(), src: this.source, playing: this.playing };
    const raw = this.keys.sealMessage(key, payload);
    const ansText = await this.ble.send({ tag, address, deviceId: this.deviceId }, raw, this.keys.shared() ? this.keys.shared().tag : '');
    const opened = ansText ? this.keys.openMessage(ansText) : null;
    if (!opened || !opened.body || !opened.body.ok) return;
    const ans = opened.body;
    const about = { name: str(ans, 'deviceName', 'Prism'), platform: str(ans, 'platform', 'android'), formFactor: str(ans, 'ff'), playing: bool(ans, 'playing'), info: ans };
    this.heardFrom(str(ans, 'deviceId'), about, 'ble', int(ans, 'port', TCP_PORT), key.tag);
    const p = this.peers.get(str(ans, 'deviceId'));
    if (p) { p.bleAddress = address; p.devHash = devHash; }
  }

  stop() {
    this.running = false;
    clearTimeout(this.timer);
    this.ble.stop();
    if (this.broadcaster) this.broadcaster.stop();
    if (this.server) this.server.close();
    this.broadcaster = this.server = null;
    this.port = 0;
  }

  isActive() {
    return this.foreground || this.playing;
  }

  setForeground(foreground) {
    const woke = foreground && !this.foreground;
    this.foreground = foreground;
    if (woke && this.running) this.scheduleRound(100);
  }

  scheduleRound(delay) {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => {
      if (!this.running) return;
      this.sendBeacon();
      this.sweepLan();
      if (Date.now() - this.lastGreeting >= (this.isActive() ? 15000 : 60000)) this.greetKnownHosts();
      if (this.markSilentPeers()) this.notify();
      this.scheduleRound(this.isActive() ? 5000 : 15000);
    }, delay);
  }

  async sendBeacon() {
    if (!this.running || !this.enabled) return;
    this.lastBeacon = Date.now();
    const hosts = (await this.directHosts()).map((address) => splitAddress(address).host);
    const about = {
      id: this.deviceId, name: this.deviceName, plat: PLATFORM, ff: this.formFactor, port: this.port, ips: ownAddresses(),
      src: this.source, playing: this.playing, ver: this.version, ...this.trackSummary(),
    };
    if (Buffer.byteLength(JSON.stringify(about)) > 900) delete about.art;
    for (const key of this.keys.keys()) {
      const text = this.keys.sealBeacon(key, about);
      if (this.broadcaster && text.length <= 1400) this.broadcaster.send(text, hosts);
    }
  }

  heardBroadcast(message, address) {
    if (!this.enabled) return;
    if (message.t === 'p' && this.keys.isValidProbe(message) && Date.now() - this.lastProbeAnswer > 1500) {
      this.lastProbeAnswer = Date.now();
      this.sendBeacon();
    }
    if (message.t !== 'b') return;
    const opened = this.keys.openBeacon(message);
    if (!opened) return;
    const { key, body } = opened;
    const about = { name: str(body, 'name', 'Prism'), platform: str(body, 'plat', 'android'), formFactor: str(body, 'ff'), playing: bool(body, 'playing'), info: body };
    this.heardFrom(str(body, 'id'), about, address, int(body, 'port'), key.tag);
  }

  /** The user asked to look again now. */
  async probe() {
    if (!this.running) return;
    const hosts = (await this.directHosts()).map((address) => splitAddress(address).host);
    for (const key of this.keys.keys()) if (this.broadcaster) this.broadcaster.send(this.keys.makeProbe(key), hosts);
    this.sendBeacon();
    this.greetKnownHosts();
    this.lastSweep = 0;
    this.sweepLan();
  }

  async greetKnownHosts() {
    if (this.greeting) return;
    this.greeting = true;
    this.lastGreeting = Date.now();
    try {
      const body = await this.helloBody();
      const all = (await this.directHosts()).slice(0, 32).map((address) => this.greet(splitAddress(address), body));
      await Promise.race([Promise.all(all), sleep(6000)]);
    } finally { this.greeting = false; }
  }

  async helloBody() {
    return {
      cmd: 'hello', knownHosts: await this.hostsToShare(), senderId: this.deviceId, senderName: this.deviceName, senderPlatform: PLATFORM,
      ff: this.formFactor, senderPort: this.port, src: this.source, playing: this.playing, ips: ownAddresses(), ver: this.version, ...this.trackSummary(),
    };
  }

  async greet({ host, port }, body) {
    for (const key of this.keys.keys()) {
      let socket;
      try { socket = await connect(host, port, 1200); } catch { return; }
      try {
        socket.write(frame(this.keys.sealMessage(key, { ...body, ts: Date.now(), nonce: randomHex(12) })));
        const opened = this.keys.openMessage(await readFrame(socket, 2000));
        if (!opened || !opened.body.ok) continue;
        const answer = opened.body;
        this.learnHosts(list(answer, 'knownHosts'));
        const about = { name: str(answer, 'deviceName', 'Prism'), platform: str(answer, 'platform', 'android'), formFactor: str(answer, 'ff'), playing: bool(answer, 'playing'), info: answer };
        this.heardFrom(str(answer, 'deviceId'), about, host, int(answer, 'port', port), key.tag);
      } catch {} finally { socket.destroy(); }
    }
  }

  /** Routers often drop broadcasts between their clients, so knock on every address of the home network now and then. */
  async sweepLan() {
    if (this.sweeping || Date.now() - this.lastSweep < (this.foreground ? 90000 : 600000)) return;
    this.sweeping = true;
    this.lastSweep = Date.now();
    try {
      const found = await findOpen(lanNeighbours(), TCP_PORT, 700);
      const fresh = found.filter((host) => !this.heardHosts.includes(host));
      this.heardHosts = [...this.heardHosts, ...fresh].slice(-32);
      if (fresh.length) this.greetKnownHosts();
    } finally { this.sweeping = false; }
  }

  // ---- answering other devices
  async answer(socket) {
    const opened = this.enabled ? this.keys.openMessage(await readFrame(socket, 6000)) : null;
    if (!opened) { socket.destroy(); return; }
    const { key, body } = opened;
    const reply = { ok: true, ts: Date.now(), nonce: randomHex(12), deviceName: this.deviceName, deviceId: this.deviceId, platform: PLATFORM };
    const meant = str(body, 'to');
    // an old address of another device may lead here: say so, and do nothing
    if (str(body, 'senderId') === this.deviceId || (meant && meant !== this.deviceId)) Object.assign(reply, { ok: false, error: 'wrong_device' });
    else if (!await this.runCommand(body, reply, key.tag, cleanIpv4(socket.remoteAddress))) { socket.destroy(); return; }
    writeFinalFrame(socket, this.keys.sealMessage(key, reply));
  }

  /** Carries out one command and fills in the reply; false when it deserves no reply at all. */
  async runCommand(message, reply, tag, senderHost) {
    const forwarded = { ...message, senderHost, acctTag: tag };
    switch (str(message, 'cmd')) {
      case 'override':
        if (!SOURCES.includes(str(message, 'source'))) return false;
        this.emit('override.incoming', forwarded);
        return true;
      case 'local_open': case 'local_chunk': case 'local_art':
        Object.assign(reply, await this.localShare.answer(message));
        return true;
      case 'now_art':
        Object.assign(reply, await this.localShare.nowArt(this.playingFileId(str(message, 'trackId'))));
        return true;
      case 'pull_override':
        this.heardSender(message, senderHost, tag, false);
        if (bool(message, 'inline')) {
          // the puller takes the song from this very reply, so nothing has to connect back to it
          const live = this.liveSnapshot();
          if (!live) { Object.assign(reply, { ok: false, error: '재생 중인 곡이 없어요' }); return true; }
          Object.assign(reply, live);
        }
        this.emit('override.pullRequest', forwarded);
        return true;
      case 'hello':
        this.learnHosts(list(message, 'knownHosts'));
        Object.assign(reply, {
          port: this.port, ff: this.formFactor, ips: ownAddresses(), src: this.source, playing: this.playing, ver: this.version,
          knownHosts: await this.hostsToShare(), ...this.trackSummary(),
        });
        this.heardSender(message, senderHost, tag, bool(message, 'playing'));
        return true;
      case 'control':
        if (str(message, 'action') === 'reclaim') Object.assign(reply, this.liveSnapshot());
        this.emit('override.remoteCmd', forwarded);
        return true;
      default:
        Object.assign(reply, { ok: false, error: 'Unknown command' });
        return true;
    }
  }

  heardSender(message, host, tag, playing) {
    const about = { name: str(message, 'senderName', 'Prism'), platform: str(message, 'senderPlatform', 'android'), formFactor: str(message, 'ff'), playing, info: message };
    this.heardFrom(str(message, 'senderId'), about, host, int(message, 'senderPort', TCP_PORT), tag);
  }

  // ---- sending
  findPeer({ peerId, host }) {
    return this.peers.get(peerId) || [...this.peers.values()].find((peer) => peer.host === host || peer.hosts.includes(host)) || null;
  }

  /** The key asked for, else the device's own; the shared one is held by every device with the same passkey. */
  pickKey(acctTag, peer) {
    return this.keys.get(acctTag) || (peer && this.keys.get(peer.acctTag)) || this.keys.shared() || this.keys.keys()[0] || null;
  }

  /** Sends a command and returns the answer, over the network or, when there is no way through, over Bluetooth. */
  async send({ peerId, host, port, acctTag }, payload) {
    if (!host || !(port > 0 && port <= 65535)) throw new ApiError('잘못된 기기 주소');
    if (!this.enabled) throw new ApiError('오버라이드가 꺼져 있어요');
    const peer = this.findPeer({ peerId, host }), key = this.pickKey(acctTag, peer);
    if (!key) throw new ApiError('계정 인증 키가 일치하지 않아요');
    const letter = {
      key, peer, error: null, triedShared: this.keys.isShared(key.tag),
      body: {
        ...payload, v: 1, senderId: this.deviceId, senderName: this.deviceName, senderPlatform: PLATFORM, ff: this.formFactor, senderPort: this.listeningPort(),
        ...(peer ? { to: peer.id } : {}),
      },
    };
    const answer = await this.sendOverNetwork(letter, host, port) || await this.sendOverBluetooth(letter, acctTag);
    if (!answer) throw letter.error || new ApiError('대상 기기에 연결하지 못했어요');
    return answer;
  }

  sealLetter(letter) {
    return this.keys.sealMessage(letter.key, { ...letter.body, ts: Date.now(), nonce: randomHex(12) });
  }

  async sendOverNetwork(letter, host, port) {
    const own = ownAddresses();
    const hosts = [...new Set([host, ...(letter.peer ? letter.peer.hosts : [])])].filter((h) => h && !own.includes(h));
    const ports = [...new Set([port, letter.peer ? letter.peer.port : port, TCP_PORT])].filter((item) => item > 0);
    let candidates = ports.flatMap((item) => hosts.map((address) => ({ host: address, port: item })));
    while (candidates.length) {
      const link = await race(candidates, 2600);
      if (!link) return null;
      const answer = await this.exchange(link, letter);
      if (answer) return answer;
      if (letter.retryShared) {
        Object.assign(letter, { retryShared: false, triedShared: true, key: this.keys.shared() });
        candidates = [{ host: link.host, port: link.port }, ...candidates];
      } else candidates = candidates.filter((item) => item.host !== link.host);
    }
    return null;
  }

  async exchange({ socket, host }, letter) {
    try {
      socket.write(frame(this.sealLetter(letter)));
      const opened = this.keys.openMessage(await readFrame(socket, 8000));
      if (!opened) {
        // dropped without an answer: most likely the other device does not hold the key we used
        letter.error = new ApiError('응답 서명 검증 실패');
        letter.retryShared = !letter.triedShared && !!this.keys.shared();
        return null;
      }
      const answer = opened.body, answeredBy = str(answer, 'deviceId');
      if (answeredBy === this.deviceId || answer.error === 'wrong_device' || (letter.peer && answeredBy && answeredBy !== letter.peer.id)) {
        letter.error = new ApiError('대상 기기에 연결하지 못했어요');
        if (letter.peer) this.forgetHost(letter.peer.id, host);
        return null;
      }
      this.rememberHost(host);
      return { ...answer, _resolvedHost: host };
    } catch (error) {
      // it may have arrived, and sending it again would be refused as a repetition
      if (error.code === 'TIMEOUT') throw new ApiError('대상 기기의 응답이 늦어요');
      letter.error = new ApiError(error.message);
      return null;
    } finally { socket.destroy(); }
  }

  async sendOverBluetooth(letter, acctTag) {
    if (str(letter.body, 'cmd').startsWith('local_')) return null;
    const text = await this.ble.send({ tag: letter.key.tag, address: letter.peer && letter.peer.bleAddress, deviceId: this.deviceId }, this.sealLetter(letter), acctTag);
    const opened = text ? this.keys.openMessage(text) : null;
    return opened ? opened.body : null;
  }

  /** Takes over what another device is playing. */
  pull(target) {
    return this.send(target, { cmd: 'pull_override', inline: true, ips: ownAddresses(), ver: this.version });
  }
}

const NOTHING_PLAYING = { playing: false, streamable: false, trackId: '', trackTitle: '', trackArtist: '', trackArt: '', posMs: 0, durMs: 0 };

const newPeer = (id) => ({
  id, name: 'Prism', platform: 'android', formFactor: '', host: '', hosts: [], port: TCP_PORT, acctTag: '', source: '', online: false, lastSeenMs: 0, version: '',
  bleAddress: '', ...NOTHING_PLAYING,
});

/** The parts of a device the page redraws for; its position alone is not one of them. */
const describeForChange = ({ online, name, host, port, acctTag, source, playing, streamable, trackId, trackArt, formFactor }) =>
  [online, name, host, port, acctTag, source, playing, streamable, trackId, trackArt, formFactor];

function listen(server, port) {
  return new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(port, '0.0.0.0', () => { server.off('error', reject); resolve(server.address().port); });
  });
}

module.exports = { Override };

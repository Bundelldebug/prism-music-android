'use strict';
const crypto = require('node:crypto');
const net = require('node:net');
const os = require('node:os');

const VERSION = 1;
const MAX_FRAME = 1024 * 1024;

const b64url = (buf) => Buffer.from(buf).toString('base64url');
const unb64url = (s) => Buffer.from(String(s || ''), 'base64url');

function sha256Parts(...parts) {
  const h = crypto.createHash('sha256');
  for (const p of parts) {
    const b = Buffer.isBuffer(p) ? p : Buffer.from(p);
    const len = Buffer.alloc(4);
    len.writeUInt32BE(b.length, 0);
    h.update(len);
    h.update(b);
  }
  return h.digest();
}

function hkdf(secret, salt, info) {
  const prk = crypto.createHmac('sha256', salt).update(secret).digest();
  return crypto.createHmac('sha256', prk).update(Buffer.concat([Buffer.from(info, 'utf8'), Buffer.from([1])])).digest();
}

function newKeys() {
  return crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
}

function exportSpki(keyPair) {
  return keyPair.publicKey.export({ type: 'spki', format: 'der' });
}

function commitment(pubDer, nonce) {
  return sha256Parts(Buffer.from('prism-link-commit-v1', 'utf8'), pubDer, nonce);
}

class Channel {
  constructor(mine, tvPub, tvNonce, phonePub, phoneNonce, isPhone) {
    const peerDer = isPhone ? tvPub : phonePub;
    const peerKey = crypto.createPublicKey({ key: peerDer, format: 'der', type: 'spki' });
    const secret = crypto.diffieHellman({ privateKey: mine.privateKey, publicKey: peerKey });
    const salt = sha256Parts(Buffer.from('prism-link-v1', 'utf8'), tvPub, tvNonce, phonePub, phoneNonce);
    const toTv = hkdf(secret, salt, 'phone>tv');
    const toPhone = hkdf(secret, salt, 'tv>phone');
    this.sendKey = isPhone ? toTv : toPhone;
    this.readKey = isPhone ? toPhone : toTv;
    const dBuf = hkdf(secret, salt, 'digits');
    const n = dBuf.readBigUInt64BE(0) & 0x7fffffffffffffffn;
    this.digits = String(n % 1000000n).padStart(6, '0');
    this.sent = 0n;
    this.read = 0n;
  }

  iv(count) {
    const b = Buffer.alloc(12);
    b.writeBigUInt64BE(count, 4);
    return b;
  }

  seal(text) {
    const cipher = crypto.createCipheriv('aes-256-gcm', this.sendKey, this.iv(this.sent++));
    const ct = Buffer.concat([cipher.update(text, 'utf8'), cipher.final()]);
    return b64url(Buffer.concat([ct, cipher.getAuthTag()]));
  }

  open(sealed) {
    const raw = unb64url(sealed);
    if (raw.length < 16) throw new Error('Ciphertext too short');
    const ct = raw.subarray(0, raw.length - 16);
    const tag = raw.subarray(raw.length - 16);
    const decipher = crypto.createDecipheriv('aes-256-gcm', this.readKey, this.iv(this.read++));
    decipher.setAuthTag(tag);
    return Buffer.concat([decipher.update(ct), decipher.final()]).toString('utf8');
  }
}

function writeFrame(socket, text) {
  const data = Buffer.from(text, 'utf8');
  const hdr = Buffer.alloc(4);
  hdr.writeUInt32BE(data.length, 0);
  socket.write(Buffer.concat([hdr, data]));
}

function createFrameReader(socket) {
  let buf = Buffer.alloc(0);
  const waiters = [];
  const queue = [];
  let closed = false;
  let err = null;

  const flush = () => {
    while (waiters.length && (queue.length || closed)) {
      const w = waiters.shift();
      if (queue.length) w.resolve(queue.shift());
      else if (err) w.reject(err);
      else w.resolve(null);
    }
  };

  socket.on('data', (chunk) => {
    buf = Buffer.concat([buf, chunk]);
    while (buf.length >= 4) {
      const len = buf.readUInt32BE(0);
      if (len > MAX_FRAME) { err = new Error('Frame too large'); socket.destroy(); break; }
      if (buf.length < 4 + len) break;
      const text = buf.subarray(4, 4 + len).toString('utf8');
      buf = buf.subarray(4 + len);
      queue.push(text);
    }
    flush();
  });
  socket.on('timeout', () => { err = new Error('Timeout'); closed = true; socket.destroy(); flush(); });
  socket.on('error', (e) => { err = e; closed = true; flush(); });
  socket.on('close', () => { closed = true; flush(); });

  return () => new Promise((resolve, reject) => {
    if (queue.length) resolve(queue.shift());
    else if (closed) err ? reject(err) : resolve(null);
    else waiters.push({ resolve, reject });
  });
}

function localIpv4List() {
  const ranked = [];
  const seen = new Set();
  const ifaces = os.networkInterfaces();
  for (const [name, list] of Object.entries(ifaces)) {
    const low = String(name || '').toLowerCase();
    const isVirtual = /^(docker|br-|veth|virbr|tun|tap|lo|wsl|vmnet|vbox)/.test(low);
    for (const info of list || []) {
      if (info.family !== 'IPv4' || info.internal) continue;
      const ip = info.address;
      if (!ip || ip.startsWith('169.254.') || seen.has(ip)) continue;
      seen.add(ip);
      let score = isVirtual ? 0 : 50;
      if (ip.startsWith('192.168.')) score += 20;
      else if (ip.startsWith('10.')) score += 15;
      else if (ip.startsWith('172.')) score += 5;
      ranked.push({ score, ip });
    }
  }
  ranked.sort((a, b) => b.score - a.score);
  const ips = ranked.slice(0, 4).map((x) => x.ip);
  return ips.length ? ips : ['127.0.0.1'];
}

class DeviceLinkServer {
  constructor({ vault, emit, deviceName }) {
    this.vault = vault;
    this.emit = emit || (() => {});
    this.deviceName = deviceName || os.hostname();
    this.server = null;
    this.token = null;
    this.channel = null;
    this.socket = null;
    this.agreed = false;
  }

  start(nameOverride) {
    this.stop();
    const name = String(nameOverride || this.deviceName || 'Linux PC').trim();
    this.token = crypto.randomBytes(16);
    this.agreed = false;
    return new Promise((resolve, reject) => {
      const srv = net.createServer((sock) => this.serve(sock, name));
      this.server = srv;
      srv.on('error', (e) => reject(e));
      srv.listen(0, '0.0.0.0', () => {
        const port = srv.address().port;
        const hosts = localIpv4List();
        const qr = `prismmusic://pair?h=${hosts.join(',')}&p=${port}&t=${b64url(this.token)}`;
        resolve({ ok: true, qr, port, hosts });
      });
    });
  }

  agree() {
    if (this.agreed) return;
    this.agreed = true;
    if (this.channel && this.socket && !this.socket.destroyed) {
      try { writeFrame(this.socket, this.channel.seal(JSON.stringify({ op: 'agree' }))); } catch {}
    }
  }

  stop() {
    this.agreed = false;
    this.channel = null;
    if (this.socket) { try { this.socket.destroy(); } catch {} this.socket = null; }
    if (this.server) { try { this.server.close(); } catch {} this.server = null; }
  }

  async serve(socket, name) {
    this.socket = socket;
    this.agreed = false;
    socket.setNoDelay(true);
    socket.setTimeout(20000);
    const readFrame = createFrameReader(socket);
    try {
      const keys = newKeys();
      const myPub = exportSpki(keys);
      const myNonce = crypto.randomBytes(16);
      writeFrame(socket, JSON.stringify({ v: VERSION, name, ff: 'pc', commit: b64url(commitment(myPub, myNonce)) }));
      const phone = JSON.parse(await readFrame());
      const phonePub = unb64url(phone.pk);
      const phoneNonce = unb64url(phone.n);
      writeFrame(socket, JSON.stringify({ pk: b64url(myPub), n: b64url(myNonce) }));
      const ch = new Channel(keys, myPub, myNonce, phonePub, phoneNonce, false);
      this.channel = ch;
      const hello = JSON.parse(ch.open(await readFrame()));
      const sentTok = unb64url(hello.t);
      const trusted = sentTok.length === this.token.length && crypto.timingSafeEqual(sentTok, this.token);
      this.agreed = trusted;
      this.emit('link.phone', { name: String(hello.name || 'Phone').slice(0, 40), digits: ch.digits, trusted });
      if (trusted) writeFrame(socket, ch.seal(JSON.stringify({ op: 'agree' })));
      socket.setTimeout(300000);
      for (;;) {
        const raw = await readFrame();
        if (raw === null) break;
        const msg = JSON.parse(ch.open(raw));
        if (msg.op === 'bundle') {
          if (!this.agreed) throw new Error('Not agreed');
          this.applyBundle(msg.data);
          writeFrame(socket, ch.seal(JSON.stringify({ op: 'got' })));
          this.emit('link.received', { ok: true, data: msg.data || {} });
          break;
        }
        if (msg.op === 'bye') break;
      }
    } catch (e) {
      this.emit('link.failed', { error: e.message || 'link_error' });
    } finally {
      this.channel = null;
      try { socket.destroy(); } catch {}
    }
  }

  applyBundle(bundle) {
    if (!bundle || !this.vault) return;
    if (bundle.override && typeof bundle.override === 'object') {
      const pk = String(bundle.override.passkey || '').trim();
      if (pk.length >= 6) this.vault.set('override_passkey', pk);
      const custom = String(bundle.override.custom || '').trim();
      if (custom) this.vault.set('override_custom_hosts', custom);
    }
    if (bundle.ytm && typeof bundle.ytm.cookie === 'string' && bundle.ytm.cookie) {
      this.vault.set('ytm_cookie', bundle.ytm.cookie);
    }
  }
}

module.exports = {
  DeviceLinkServer, Channel, newKeys, exportSpki, commitment, sha256Parts, hkdf, b64url, unb64url, writeFrame, createFrameReader,
};

'use strict';
const crypto = require('node:crypto');
const { promisify } = require('node:util');
const { randomHex, sameBytes, parseObject, str, num } = require('./util');

// The same key derivation and message format as the Android and Windows versions: nothing here may change alone.
const ITERATIONS = 120000;
const LEGACY_ITERATIONS = 10000;
const MAX_SKEW = 90000;
const MAX_NONCES = 4096;
const SHARED_ACCOUNT = 'prism:shared';

const pbkdf2 = promisify(crypto.pbkdf2);
const hmac = (key, text) => crypto.createHmac('sha256', key).update(text).digest();

async function deriveKey(account, passkey, iterations) {
  const master = await pbkdf2(passkey, 'prism-override-v2|' + account, iterations, 32, 'sha256');
  return {
    account,
    tag: hmac(master, 'tag').toString('hex', 0, 8),
    enc: hmac(master, 'enc'),
    mac: hmac(master, 'mac'),
    beaconEnc: hmac(master, 'beacon-enc'),
    beaconMac: hmac(master, 'beacon-mac'),
  };
}

function seal(key, text) {
  const iv = crypto.randomBytes(16);
  const cipher = crypto.createCipheriv('aes-256-cbc', key, iv);
  return { iv: iv.toString('base64'), ct: Buffer.concat([cipher.update(text, 'utf8'), cipher.final()]).toString('base64') };
}

function open(key, iv, ct) {
  const decipher = crypto.createDecipheriv('aes-256-cbc', key, Buffer.from(iv, 'base64'));
  return Buffer.concat([decipher.update(Buffer.from(ct, 'base64')), decipher.final()]).toString('utf8');
}

/** Remembers the numbers of recent messages and refuses a message heard before, or one that is too old. */
class ReplayGuard {
  constructor() { this.seen = new Map(); }

  accept(sentAt, nonce) {
    const now = Date.now();
    if (nonce.length < 8 || Math.abs(now - sentAt) > MAX_SKEW || this.seen.has(nonce)) return false;
    for (const [old, at] of this.seen) {
      if (now - at <= MAX_SKEW && this.seen.size < MAX_NONCES) break;
      this.seen.delete(old);
    }
    this.seen.set(nonce, now);
    return true;
  }
}

/** The keys this device answers to: one for each signed-in account and the one every device with the same passkey has. */
class KeyRing {
  constructor() {
    this.byTag = new Map();
    this.derived = new Map();
    this.messages = new ReplayGuard();
    this.beacons = new ReplayGuard();
  }

  async load(accounts, passkey) {
    const byTag = new Map();
    if (passkey) {
      for (const account of [...accounts, SHARED_ACCOUNT]) {
        const name = String(account || '').trim().toLowerCase();
        if (!name) continue;
        for (const iterations of [ITERATIONS, LEGACY_ITERATIONS]) {
          const id = `${name}|${iterations}|${passkey}`;
          if (!this.derived.has(id)) this.derived.set(id, await deriveKey(name, passkey, iterations));
          const key = this.derived.get(id);
          if (!byTag.has(key.tag)) byTag.set(key.tag, key);
        }
      }
    }
    this.byTag = byTag;
  }

  forget() {
    this.derived.clear();
    this.byTag = new Map();
  }

  get size() { return this.byTag.size; }
  keys() { return [...this.byTag.values()]; }
  has(tag) { return this.byTag.has(tag); }
  get(tag) { return this.byTag.get(tag) || null; }
  shared() { return this.keys().find((key) => key.account === SHARED_ACCOUNT) || null; }
  isShared(tag) { const key = this.get(tag); return !!key && key.account === SHARED_ACCOUNT; }

  // ---- messages between two devices
  sealMessage(key, body) {
    const { iv, ct } = seal(key.enc, JSON.stringify(body));
    return JSON.stringify({ tag: key.tag, iv, ct, mac: hmac(key.mac, `${key.tag}|${iv}|${ct}`).toString('base64') });
  }

  /** { key, body }, or null for anything not sealed with one of our keys. */
  openMessage(text) {
    const envelope = parseObject(text), key = this.get(str(envelope, 'tag')), iv = str(envelope, 'iv'), ct = str(envelope, 'ct');
    if (!key || !sameBytes(hmac(key.mac, `${key.tag}|${iv}|${ct}`), Buffer.from(str(envelope, 'mac'), 'base64'))) return null;
    try {
      const body = parseObject(open(key.enc, iv, ct));
      return this.messages.accept(num(body, 'ts'), str(body, 'nonce')) ? { key, body } : null;
    } catch { return null; }
  }

  // ---- "I am here" broadcasts
  sealBeacon(key, body) {
    const { iv, ct } = seal(key.beaconEnc, JSON.stringify({ ...body, ts: Date.now(), nonce: randomHex(8) }));
    return JSON.stringify({ t: 'b', v: 2, tag: key.tag, iv, ct, mac: hmac(key.beaconMac, `b2|${key.tag}|${iv}|${ct}`).toString('base64') });
  }

  openBeacon(envelope) {
    const key = this.get(str(envelope, 'tag')), iv = str(envelope, 'iv'), ct = str(envelope, 'ct');
    if (num(envelope, 'v') !== 2 || !key) return null;
    if (!sameBytes(hmac(key.beaconMac, `b2|${key.tag}|${iv}|${ct}`), Buffer.from(str(envelope, 'mac'), 'base64'))) return null;
    try {
      const body = parseObject(open(key.beaconEnc, iv, ct));
      return this.beacons.accept(num(body, 'ts'), str(body, 'nonce')) ? { key, body } : null;
    } catch { return null; }
  }

  // ---- "who is there?"
  makeProbe(key) {
    const ts = Date.now();
    return JSON.stringify({ t: 'p', v: 2, tag: key.tag, ts, mac: hmac(key.beaconMac, `p|${key.tag}|${ts}`).toString('base64') });
  }

  isValidProbe(message) {
    const key = this.get(str(message, 'tag')), ts = num(message, 'ts');
    return num(message, 'v') === 2 && !!key && Math.abs(Date.now() - ts) <= MAX_SKEW
      && sameBytes(hmac(key.beaconMac, `p|${key.tag}|${ts}`), Buffer.from(str(message, 'mac'), 'base64'));
  }
}

module.exports = { KeyRing };

'use strict';
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { parseObject, writeFileAtomic, fileExists } = require('./util');

const KEYRING = 1;
const KEY_FILE = 2;

/**
 * Sign-ins and keys, encrypted: with the desktop's keyring (GNOME Keyring, KWallet) when there is one, else with a key
 * kept in a file only this user can read. Plain settings live next to it as JSON files.
 */
class Vault {
  constructor(dataDir, safeStorage) {
    this.dataDir = dataDir;
    this.safeStorage = safeStorage;
    this.file = path.join(dataDir, 'vault.dat');
    this.keyFile = path.join(dataDir, 'vault.key');
    this.secrets = null;
  }

  hasKeyring() {
    try {
      return this.safeStorage.isEncryptionAvailable() && this.safeStorage.getSelectedStorageBackend() !== 'basic_text';
    } catch { return false; }
  }

  localKey() {
    try {
      const key = fs.readFileSync(this.keyFile);
      if (key.length === 32) return key;
    } catch {}
    const key = crypto.randomBytes(32);
    writeFileAtomic(this.keyFile, key);
    return key;
  }

  encrypt(text) {
    if (this.hasKeyring()) return Buffer.concat([Buffer.from([KEYRING]), this.safeStorage.encryptString(text)]);
    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', this.localKey(), iv);
    const body = Buffer.concat([cipher.update(text, 'utf8'), cipher.final()]);
    return Buffer.concat([Buffer.from([KEY_FILE]), iv, cipher.getAuthTag(), body]);
  }

  decrypt(data) {
    if (data[0] === KEYRING) return this.safeStorage.decryptString(data.subarray(1));
    if (data[0] !== KEY_FILE) throw new Error('Unknown vault format');
    const decipher = crypto.createDecipheriv('aes-256-gcm', this.localKey(), data.subarray(1, 13));
    decipher.setAuthTag(data.subarray(13, 29));
    return Buffer.concat([decipher.update(data.subarray(29)), decipher.final()]).toString('utf8');
  }

  load() {
    if (this.secrets) return;
    this.secrets = {};
    if (!fileExists(this.file)) return;
    try {
      this.secrets = parseObject(this.decrypt(fs.readFileSync(this.file)));
    } catch {
      // unreadable now (a locked keyring, for example): keep the file instead of writing over it
      try { fs.renameSync(this.file, `${this.file}.damaged-${Date.now()}`); } catch {}
    }
  }

  get(key) {
    this.load();
    return Object.hasOwn(this.secrets, key) ? String(this.secrets[key]) : '';
  }

  has(key) {
    return this.get(key) !== '';
  }

  set(key, value) {
    if (!key) return;
    this.load();
    const text = value === undefined || value === null ? '' : String(value);
    if (this.get(key) === text) return;
    if (text === '') delete this.secrets[key];
    else this.secrets[key] = text;
    try { writeFileAtomic(this.file, this.encrypt(JSON.stringify(this.secrets))); }
    catch (error) { console.error('vault:', error.message); }
  }

  storePath(name) {
    const safe = String(name || 'store').replace(/[^\p{L}\p{Nd}_-]/gu, '') || 'store';
    return path.join(this.dataDir, safe + '.json');
  }

  readStore(name, fallback) {
    try {
      const text = fs.readFileSync(this.storePath(name), 'utf8');
      // B1E1: the app starts a store it cannot read empty and saves over it, so what is left is kept beside it
      if (text.length && !/^[\s\uFEFF]*(\{[^]*\}|\[[^]*\])\s*$/.test(text)) fs.copyFileSync(this.storePath(name), `${this.storePath(name)}.damaged-${Date.now()}`);
      return text;
    } catch { return fallback; }
  }

  writeStore(name, text) {
    try {
      writeFileAtomic(this.storePath(name), text || '{}');
      return true;
    } catch { return false; }
  }
}

module.exports = { Vault };

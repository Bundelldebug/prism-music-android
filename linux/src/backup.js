'use strict';
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { createHash } = require('node:crypto');

const FORMAT = 1;
const MAIN_ENTRY = 'prism-backup.json';
const RECAP_ENTRY = 'recap.json';
const SMART_ENTRY = 'smart.json';
const SHARED_ENTRY = 'shared.json';
const MAX_FILE = 24 * 1024 * 1024;
const MAX_ENTRIES = 40000;
const MAX_TOTAL = 400 * 1024 * 1024;
const ASSET_RE = /^(lyrics-own|lyrics-saved)\/[0-9a-f_]{1,80}\.json$|^covers\/[0-9a-z_]{1,40}\.jpg$/;

// ---- CRC32 for pure Node ZIP reader/writer (no external dependencies) ----
const CRC_TABLE = new Uint32Array(256);
for (let i = 0; i < 256; i++) {
  let c = i;
  for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
  CRC_TABLE[i] = c >>> 0;
}
function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

/** Creates a standard ZIP buffer (method 8 deflate) from [{ name, data: Buffer }]. */
function createZip(entries) {
  const locals = [];
  const centrals = [];
  let offset = 0;
  for (const e of entries) {
    const nameBuf = Buffer.from(e.name, 'utf8');
    const raw = Buffer.isBuffer(e.data) ? e.data : Buffer.from(e.data || '', 'utf8');
    const crc = crc32(raw);
    const comp = zlib.deflateRawSync(raw);
    const lh = Buffer.alloc(30);
    lh.writeUInt32LE(0x04034b50, 0);
    lh.writeUInt16LE(20, 4);
    lh.writeUInt16LE(0x0800, 6); // UTF-8
    lh.writeUInt16LE(8, 8);      // deflate
    lh.writeUInt32LE(crc, 14);
    lh.writeUInt32LE(comp.length, 18);
    lh.writeUInt32LE(raw.length, 22);
    lh.writeUInt16LE(nameBuf.length, 26);
    locals.push(lh, nameBuf, comp);

    const ch = Buffer.alloc(46);
    ch.writeUInt32LE(0x02014b50, 0);
    ch.writeUInt16LE(20, 4);
    ch.writeUInt16LE(20, 6);
    ch.writeUInt16LE(0x0800, 8);
    ch.writeUInt16LE(8, 10);
    ch.writeUInt32LE(crc, 16);
    ch.writeUInt32LE(comp.length, 20);
    ch.writeUInt32LE(raw.length, 24);
    ch.writeUInt16LE(nameBuf.length, 28);
    ch.writeUInt32LE(offset, 42);
    centrals.push(ch, nameBuf);

    offset += lh.length + nameBuf.length + comp.length;
  }
  const cdSize = centrals.reduce((n, b) => n + b.length, 0);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(cdSize, 12);
  eocd.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, ...centrals, eocd]);
}

/** Reads entries from a standard ZIP buffer (supports Store 0 and Deflate 8). */
function readZip(buf) {
  let eocdAt = -1;
  for (let i = Math.max(0, buf.length - 65558); i <= buf.length - 22; i++) {
    if (buf.readUInt32LE(i) === 0x06054b50) eocdAt = i;
  }
  if (eocdAt < 0) throw new Error('Invalid ZIP file');
  const cdCount = buf.readUInt16LE(eocdAt + 10);
  let pos = buf.readUInt32LE(eocdAt + 16);
  if (cdCount > MAX_ENTRIES) throw new Error('Too many entries');

  const out = [];
  let total = 0;
  for (let i = 0; i < cdCount; i++) {
    if (pos + 46 > buf.length || buf.readUInt32LE(pos) !== 0x02014b50) throw new Error('Corrupt central directory');
    const method = buf.readUInt16LE(pos + 10);
    const expectedCrc = buf.readUInt32LE(pos + 16);
    const compSize = buf.readUInt32LE(pos + 20);
    const rawSize = buf.readUInt32LE(pos + 24);
    const nameLen = buf.readUInt16LE(pos + 28);
    const extraLen = buf.readUInt16LE(pos + 30);
    const commentLen = buf.readUInt16LE(pos + 32);
    const localOffset = buf.readUInt32LE(pos + 42);
    const name = buf.toString('utf8', pos + 46, pos + 46 + nameLen).replace(/\\/g, '/');
    pos += 46 + nameLen + extraLen + commentLen;

    if (name.includes('..') || name.startsWith('/')) continue;
    const isText = name === MAIN_ENTRY || name === RECAP_ENTRY || name === SMART_ENTRY || name === SHARED_ENTRY;
    if (!isText && !ASSET_RE.test(name)) continue;
    if (rawSize > MAX_FILE) throw new Error('Entry too large');
    if (localOffset + 30 > buf.length || buf.readUInt32LE(localOffset) !== 0x04034b50) throw new Error('Corrupt local header');
    const lNameLen = buf.readUInt16LE(localOffset + 26);
    const lExtraLen = buf.readUInt16LE(localOffset + 28);
    const dataStart = localOffset + 30 + lNameLen + lExtraLen;
    if (dataStart + compSize > buf.length) throw new Error('Truncated entry');
    const slice = buf.subarray(dataStart, dataStart + compSize);
    const data = method === 0 ? Buffer.from(slice)
      : method === 8 ? zlib.inflateRawSync(slice, { maxOutputLength: MAX_FILE })
      : null;
    if (!data) continue;
    if (crc32(data) !== expectedCrc) throw new Error('CRC mismatch');
    total += data.length;
    if (total > MAX_TOTAL) throw new Error('Backup too large');
    out.push({ name, data });
  }
  return out;
}

function writeBackup(filePath, { version, prefs, recap, smart, shared, songs, lyrics, coverDir }) {
  const entries = [
    {
      name: MAIN_ENTRY,
      data: JSON.stringify({
        format: FORMAT,
        platform: 'linux',
        app: version || '',
        made: Date.now(),
        prefs: typeof prefs === 'string' ? JSON.parse(prefs || '{}') : (prefs || {}),
        songs: typeof songs === 'string' ? JSON.parse(songs || '[]') : (songs || []),
      }),
    },
    { name: RECAP_ENTRY, data: typeof recap === 'string' ? (recap || '{}') : JSON.stringify(recap || {}) },
    { name: SMART_ENTRY, data: typeof smart === 'string' ? (smart || '[]') : JSON.stringify(smart || []) },
    { name: SHARED_ENTRY, data: typeof shared === 'string' ? (shared || '[]') : JSON.stringify(shared || []) },
  ];
  // the user's own lyrics, named like on the phone: SHA-256 of the song's key
  const written = new Set();
  for (const { key, data } of Array.isArray(lyrics) ? lyrics : []) {
    if (!key || written.has(key)) continue;
    written.add(key);
    entries.push({ name: `lyrics-own/${createHash('sha256').update(String(key)).digest('hex')}.json`, data: String(data) });
  }
  if (coverDir && fs.existsSync(coverDir)) {
    for (const file of fs.readdirSync(coverDir)) {
      const lower = file.toLowerCase();
      if (!/^[0-9a-z_]{1,40}\.jpg$/.test(lower)) continue;
      const full = path.join(coverDir, file);
      const stat = fs.statSync(full);
      if (stat.isFile() && stat.size > 0 && stat.size <= MAX_FILE) {
        entries.push({ name: 'covers/' + lower, data: fs.readFileSync(full) });
      }
    }
  }
  const zip = createZip(entries);
  const tmp = filePath + '.tmp';
  fs.writeFileSync(tmp, zip);
  fs.renameSync(tmp, filePath);
}

function readBackup(filePath, coverDir) {
  const buf = fs.readFileSync(filePath);
  const entries = readZip(buf);
  let main = '', recap = '', smart = '', shared = '', covers = 0;
  const lyrics = [];
  for (const e of entries) {
    if (e.name === MAIN_ENTRY) main = e.data.toString('utf8');
    else if (e.name === RECAP_ENTRY) recap = e.data.toString('utf8');
    else if (e.name === SMART_ENTRY) smart = e.data.toString('utf8');
    else if (e.name === SHARED_ENTRY) shared = e.data.toString('utf8');
    else if (e.name.startsWith('lyrics-own/')) lyrics.push(e.data.toString('utf8'));
    else if (e.name.startsWith('covers/') && coverDir) {
      const base = path.basename(e.name);
      if (/^[0-9a-z_]{1,40}\.jpg$/.test(base)) {
        fs.mkdirSync(coverDir, { recursive: true });
        fs.writeFileSync(path.join(coverDir, base), e.data);
        covers++;
      }
    }
  }
  if (!main) throw new Error('Not a Prism backup');
  const mainObj = JSON.parse(main);
  if (!mainObj.format || mainObj.format < 1) throw new Error('Not a Prism backup');
  if (mainObj.format > FORMAT) throw new Error('Made by a newer Prism');
  return {
    ok: true,
    platform: mainObj.platform || 'android',
    app: mainObj.app || '',
    prefs: mainObj.prefs || {},
    songs: Array.isArray(mainObj.songs) ? mainObj.songs : [],
    recap, smart, shared, lyrics, covers, coverDir,
  };
}

module.exports = { FORMAT, createZip, readZip, writeBackup, readBackup };

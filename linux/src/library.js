'use strict';
const crypto = require('node:crypto');
const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');
const { fileExists, folderExists, writeFileAtomic } = require('./util');

const AUDIO_TYPES = {
  '.mp3': 'audio/mpeg', '.m4a': 'audio/mp4', '.aac': 'audio/mp4', '.flac': 'audio/flac', '.wav': 'audio/wav',
  '.ogg': 'audio/ogg', '.opus': 'audio/opus', '.wma': 'application/octet-stream',
};
const FOLDER_COVERS = ['cover.jpg', 'cover.png', 'folder.jpg', 'folder.png', 'front.jpg', 'album.jpg', 'artwork.jpg'];
const IMAGE_TYPES = ['.jpg', '.jpeg', '.png', '.webp', '.bmp'];
const MAX_IMAGE_BYTES = 25 * 1024 * 1024;
const SHARED_ART_BYTES = 185000;

const isAudio = (file) => Object.hasOwn(AUDIO_TYPES, path.extname(file).toLowerCase());
const audioMime = (file) => AUDIO_TYPES[path.extname(file).toLowerCase()] || 'application/octet-stream';
const idOf = (text) => crypto.createHash('sha1').update(text || '').digest('hex').slice(0, 20);
const isJpeg = (data) => data[0] === 0xff && data[1] === 0xd8;

/** Music files on this computer: tags, exact sound format and covers. `toJpeg` turns any picture into a square JPEG. */
class Library {
  constructor({ dataDir, musicFolder, toJpeg }) {
    this.musicFolder = musicFolder;
    this.toJpeg = toJpeg;
    this.indexFile = path.join(dataDir, 'library.json');
    this.artDir = path.join(dataDir, 'art');
    this.coverDir = path.join(dataDir, 'covers');
    this.paths = new Map();
    fs.mkdirSync(this.artDir, { recursive: true });
    fs.mkdirSync(this.coverDir, { recursive: true });
  }

  coverPath(key) {
    return path.join(this.coverDir, idOf('cover:' + (key || '')) + '.jpg');
  }

  artPath(id) {
    const safe = /^[\p{L}\p{Nd}_-]{1,64}$/u.test(id || '') ? id : idOf(id);
    return path.join(this.artDir, safe + '.jpg');
  }

  pathOf(id) {
    return this.paths.get(id) || '';
  }

  readIndex() {
    try {
      const tracks = JSON.parse(fs.readFileSync(this.indexFile, 'utf8'));
      return Array.isArray(tracks) ? tracks.filter((track) => track && track.id && track.path) : null;
    } catch { return null; }
  }

  cached() {
    const tracks = this.readIndex();
    for (const track of tracks || []) this.paths.set(track.id, track.path);
    return { tracks: tracks || [], cached: !!tracks };
  }

  async scan(folders, rescan) {
    const chosen = (folders || []).map(String).filter(folderExists);
    const roots = chosen.length ? chosen : [this.musicFolder].filter(folderExists);
    const prevList = rescan ? [] : (this.readIndex() || []);
    const known = new Map(prevList.map((track) => [track.path, track]));
    const files = new Set();
    for (const root of roots) for await (const file of audioFilesIn(root)) files.add(file);
    let changed = !!rescan || files.size !== known.size;
    const tracks = await this.readAll([...files], known, () => { changed = true; });
    if (changed || !fileExists(this.indexFile)) {
      try { writeFileAtomic(this.indexFile, JSON.stringify(tracks), 0o644); } catch {}
    }
    return { tracks, count: tracks.length };
  }

  /** Files and folders dropped on the window. */
  async importPaths(dropped) {
    const files = [];
    for (const item of dropped || []) {
      if (fileExists(item) && isAudio(item)) files.push(item);
      else if (folderExists(item)) for await (const file of audioFilesIn(item)) files.push(file);
    }
    return this.readAll(files, new Map());
  }

  async readAll(files, known, onChanged) {
    const tracks = new Array(files.length);
    let next = 0;
    const worker = async () => {
      while (next < files.length) {
        const index = next++;
        const prev = known.get(files[index]);
        tracks[index] = await this.readTrack(files[index], prev).catch(() => null);
        if (onChanged && tracks[index] && tracks[index] !== prev) onChanged();
      }
    };
    await Promise.all(Array.from({ length: 6 }, worker));
    return tracks.filter(Boolean);
  }

  async readTrack(file, known) {
    const info = await fsp.stat(file);
    if (info.size < 128) return null;
    const id = idOf(file), modified = Math.round(info.mtimeMs);
    this.paths.set(id, file);
    // library files written before 9.5 B1B8 do not have the loudness values yet
    if (known && known.mtime === modified && 'rgTrack' in known && 'disc' in known) return known;

    const tags = await readTags(file);
    const hasArt = await this.saveArt(file, this.artPath(id), tags.picture);
    const artist = tags.artist || tags.albumArtist || '알 수 없는 아티스트';
    return {
      id, path: file, mtime: modified, added: Math.round(info.birthtimeMs || info.ctimeMs),
      title: tags.title || path.parse(file).name,
      artist,
      album: tags.album || path.basename(path.dirname(file)) || '알 수 없는 앨범',
      albumArtist: tags.albumArtist || artist,
      trackNo: tags.trackNo, disc: tags.disc, year: tags.year, genre: tags.genre, duration: tags.duration,
      hasArt, rgTrack: tags.rgTrack, rgAlbum: tags.rgAlbum,
      ext: typeOf(file),
      ...await soundFormat(file, tags.bitrate),
    };
  }

  /** The picture inside the file, or else the one lying in its folder. */
  async saveArt(file, target, picture) {
    if (fileExists(target)) return true;
    try {
      let image = picture;
      if (!image) {
        const cover = folderCover(path.dirname(file));
        if (!cover) return false;
        image = await fsp.readFile(cover);
      }
      const ready = isJpeg(image) && image.length <= 400000 ? image : await this.toJpeg(image, 0.88);
      if (!ready || !ready.length) return false;
      await fsp.writeFile(target, ready);
      return true;
    } catch { return false; }
  }

  async formatOf(id) {
    const file = this.pathOf(id);
    return fileExists(file) ? soundFormat(file, 0) : { codec: '', bits: 0, sampleRate: 0, bitrate: 0, lossless: false };
  }

  async setCover(key, imagePath) {
    if (!key || !isUsableImage(imagePath)) return false;
    try {
      const jpeg = await this.toJpeg(await fsp.readFile(imagePath), 0.9);
      if (!jpeg || !jpeg.length) return false;
      await fsp.writeFile(this.coverPath(key), jpeg);
      return true;
    } catch { return false; }
  }

  clearCover(key) {
    fs.rmSync(this.coverPath(key), { force: true });
  }

  /** A picture as base64 JPEG, small enough to send to another device or to a playlist. */
  async smallJpeg(imagePath) {
    if (!isUsableImage(imagePath)) return '';
    try {
      const image = await fsp.readFile(imagePath);
      let jpeg = null;
      for (const quality of [0.88, 0.76, 0.64, 0.5, 0.38]) {
        jpeg = await this.toJpeg(image, quality);
        if (jpeg && jpeg.length <= SHARED_ART_BYTES) break;
      }
      return jpeg ? jpeg.toString('base64') : '';
    } catch { return ''; }
  }

  /** The cover to send along with a shared song, or ''. */
  async artForShare(id, file) {
    const target = this.artPath(id);
    if (fileExists(target)) return target;
    if (!fileExists(file)) return '';
    const { picture } = await readTags(file);
    if (picture && await this.saveArt(file, target, picture)) return target;
    return folderCover(path.dirname(file));
  }

  cacheSize() {
    let total = 0;
    for (const file of filesIn(this.artDir)) {   // the user's own covers are no cache
      try { total += fs.statSync(file).size; } catch {}
    }
    return total;
  }

  clearArt() {
    for (const file of filesIn(this.artDir)) fs.rmSync(file, { force: true });
  }

  /** True for pictures the app saved itself. */
  isOwnImage(file) {
    const full = path.resolve(file);
    return [this.artDir, this.coverDir].some((folder) => full.startsWith(folder + path.sep));
  }

  /** B1C1: reads a sidecar .lrc next to the audio file or embedded lyrics tags. */
  async readEmbeddedLyrics(id) {
    const file = this.pathOf(id);
    if (!file || !fileExists(file)) return { ok: false };
    const parsed = path.parse(file);
    for (const ext of ['.lrc', '.LRC']) {
      const sidecar = path.join(parsed.dir, parsed.name + ext);
      if (fileExists(sidecar)) {
        try {
          const stat = fs.statSync(sidecar);
          if (stat.size > 0 && stat.size <= 512 * 1024) {
            const raw = fs.readFileSync(sidecar);
            const text = decodeLyricsBuffer(raw);
            if (text && text.trim()) return { ok: true, text: text.trim(), kind: 'sidecar' };
          }
        } catch {}
      }
    }
    try {
      const { parseFile } = await import('music-metadata');
      const { common, native } = await parseFile(file, { duration: false });
      const text = extractEmbeddedLyrics(common, native);
      if (text && text.trim()) return { ok: true, text: legacyText(text).trim(), kind: 'embedded' };
    } catch {}
    return { ok: false };
  }
}

function decodeLyricsBuffer(buf) {
  if (!buf || !buf.length) return '';
  if (buf.length >= 2 && buf[0] === 0xff && buf[1] === 0xfe) return buf.subarray(2).toString('utf16le');
  if (buf.length >= 2 && buf[0] === 0xfe && buf[1] === 0xff) {
    const swapped = Buffer.from(buf.subarray(2));
    swapped.swap16();
    return swapped.toString('utf16le');
  }
  try { return new TextDecoder('utf-8', { fatal: true }).decode(buf); } catch {}
  try { return new TextDecoder('euc-kr', { fatal: true }).decode(buf); } catch {}
  return buf.toString('latin1');
}

/** B1E1: a tag that called itself Latin-1; the same rules as decode_legacy in the Windows scanner. */
function legacyText(value) {
  const text = String(value || '');
  if (!/[\u0080-\u00ff]/.test(text) || /[^\u0000-\u00ff]/.test(text)) return text;
  const b = Buffer.from(text, 'latin1');
  try { return new TextDecoder('utf-8', { fatal: true }).decode(b); } catch {}
  let pairs = 0, hangul = 0, i = 0;
  while (i < b.length) {
    if (b[i] < 0x80) { i++; continue; }
    pairs++;
    if (b[i] >= 0xb0 && b[i] <= 0xc8 && b[i + 1] >= 0xa1) hangul++;
    i += 2;
  }
  if (hangul * 2 >= pairs && (hangul >= 2 || (hangul === 1 && !/[a-z]/i.test(text)))) {
    try { return new TextDecoder('euc-kr', { fatal: true }).decode(i > b.length ? b.subarray(0, -1) : b); } catch {}
  }
  return text;
}

function extractEmbeddedLyrics(common, native) {
  if (common && Array.isArray(common.lyrics) && common.lyrics.length) {
    const first = common.lyrics[0];
    if (typeof first === 'string' && first.trim()) return first;
    if (first && Array.isArray(first.syncText) && first.syncText.length) {
      return first.syncText.map((s) => formatLrcLine(s.timestamp || 0, s.text || '')).join('\n');
    }
    if (first && typeof first.text === 'string' && first.text.trim()) return first.text;
  }
  const all = Object.values(native || {}).flat();
  const wanted = ['SYLT', 'SYNCEDLYRICS', 'USLT', 'LYRICS', 'UNSYNCEDLYRICS', '\u00a9lyr', '©lyr'];
  for (const want of wanted) {
    const tag = all.find((t) => String(t.id || '').toUpperCase() === want.toUpperCase());
    if (!tag || tag.value == null) continue;
    const v = tag.value;
    if (typeof v === 'string' && v.trim()) return v;
    if (Array.isArray(v.syncText) && v.syncText.length) {
      return v.syncText.map((s) => formatLrcLine(s.timestamp || 0, s.text || '')).join('\n');
    }
    if (typeof v.text === 'string' && v.text.trim()) return v.text;
  }
  return '';
}

function formatLrcLine(ms, text) {
  const n = Math.max(0, Math.round(Number(ms) || 0));
  const m = String(Math.floor(n / 60000)).padStart(2, '0');
  const s = String(Math.floor((n / 1000) % 60)).padStart(2, '0');
  const hs = String(Math.floor((n % 1000) / 10)).padStart(2, '0');
  return `[${m}:${s}.${hs}]${String(text || '').replace(/\r?\n/g, ' ')}`;
}

const typeOf = (file) => path.extname(file).slice(1).toUpperCase();

function filesIn(...folders) {
  return folders.flatMap((folder) => {
    try { return fs.readdirSync(folder).map((name) => path.join(folder, name)); } catch { return []; }
  });
}

async function* audioFilesIn(root) {
  const folders = [root];
  while (folders.length) {
    const folder = folders.pop();
    let entries = [];
    try { entries = await fsp.readdir(folder, { withFileTypes: true }); } catch {}
    for (const entry of entries) {
      const full = path.join(folder, entry.name);
      if (entry.isDirectory()) { if (!entry.name.startsWith('.')) folders.push(full); }
      else if (isAudio(entry.name) && (entry.isFile() || (entry.isSymbolicLink() && fileExists(full)))) yield full;
    }
  }
}

function folderCover(folder) {
  for (const name of FOLDER_COVERS) {
    const file = path.join(folder, name);
    if (fileExists(file)) return file;
  }
  return '';
}

function isUsableImage(file) {
  if (!file || !IMAGE_TYPES.includes(path.extname(file).toLowerCase())) return false;
  try {
    const { size } = fs.statSync(file);
    return size > 0 && size <= MAX_IMAGE_BYTES;
  } catch { return false; }
}

async function readTags(file) {
  const tags = { title: '', artist: '', album: '', albumArtist: '', trackNo: 0, disc: 0, year: 0, genre: '', duration: 0, bitrate: 0, picture: null, rgTrack: null, rgAlbum: null };
  try {
    const { parseFile } = await import('music-metadata');
    let { common, format, native } = await parseFile(file, { duration: false });
    if (!format.duration) ({ common, format, native } = await parseFile(file, { duration: true }));
    const text = (value) => legacyText(value).trim();
    const picture = (common.picture || []).find((item) => /front/i.test(item.type || '')) || (common.picture || [])[0];
    Object.assign(tags, {
      title: text(common.title), artist: text(common.artist), album: text(common.album), albumArtist: text(common.albumartist),
      trackNo: (common.track && common.track.no) || 0, disc: (common.disk && common.disk.no) || 0, year: common.year || 0, genre: text((common.genre || [])[0]),
      duration: Math.round((format.duration || 0) * 1000), bitrate: Math.round((format.bitrate || 0) / 1000),
      picture: picture ? Buffer.from(picture.data) : null,
      rgTrack: gainOf('track', common, native), rgAlbum: gainOf('album', common, native),
    });
  } catch {}
  return tags;
}

/** ReplayGain in dB, or null. Opus writes R128 values instead: 1/256 dB towards -23 LUFS, where ReplayGain aims at -18. */
function gainOf(kind, common, native) {
  const said = common[`replaygain_${kind}_gain`];
  let db = said && typeof said.dB === 'number' ? said.dB : null;
  if (db === null) {
    const r128 = Object.values(native || {}).flat().find((tag) => String(tag.id).toUpperCase() === `R128_${kind.toUpperCase()}_GAIN`);
    if (r128) db = Number(r128.value) / 256 + 5;
  }
  return db !== null && Math.abs(db) <= 60 ? db : null;
}

/** Bit depth and sample rate as written in the file itself. */
async function soundFormat(file, bitrate) {
  const codec = typeOf(file);
  const format = { codec, bits: 0, sampleRate: 0, bitrate,   // 0: the file does not say
    lossless: codec === 'FLAC' || codec === 'WAV' };
  let handle;
  try {
    handle = await fsp.open(file);
    const head = Buffer.alloc(4096);
    const { bytesRead } = await handle.read(head, 0, head.length, 0);
    const start = head.subarray(0, bytesRead);
    if (codec === 'FLAC') readFlacHeader(start, format);
    else if (codec === 'WAV') readWavHeader(start, format);
    else if (codec === 'MP3') await readMp3Header(handle, start, format);
  } catch {} finally { if (handle) await handle.close(); }
  return format;
}

function readFlacHeader(head, format) {
  if (head.toString('latin1', 0, 4) !== 'fLaC') return;
  const sampleRate = (head[18] << 12) | (head[19] << 4) | (head[20] >> 4);
  const bits = (((head[20] & 1) << 4) | (head[21] >> 4)) + 1;
  if (sampleRate >= 8000 && sampleRate <= 384000) format.sampleRate = sampleRate;
  if (bits >= 8 && bits <= 32) format.bits = bits;
}

function readWavHeader(head, format) {
  if (head.toString('latin1', 0, 4) !== 'RIFF') return;
  for (let at = 12; at + 24 <= head.length;) {
    const size = head.readUInt32LE(at + 4);
    if (head.toString('latin1', at, at + 4) === 'fmt ') {
      format.sampleRate = head.readUInt32LE(at + 12);
      format.bits = head.readUInt16LE(at + 22);
      return;
    }
    at += 8 + size + (size & 1);
  }
}

async function readMp3Header(handle, head, format) {
  let frames = head;
  if (head.toString('latin1', 0, 3) === 'ID3') {
    const tagSize = 10 + (((head[6] & 127) << 21) | ((head[7] & 127) << 14) | ((head[8] & 127) << 7) | (head[9] & 127));
    frames = Buffer.alloc(1024);
    const { bytesRead } = await handle.read(frames, 0, frames.length, tagSize);
    frames = frames.subarray(0, bytesRead);
  }
  const at = frames.findIndex((byte, i) => byte === 0xff && (frames[i + 1] & 0xe0) === 0xe0);
  if (at < 0 || at + 2 >= frames.length) return;
  const rates = { 3: [44100, 48000, 32000], 2: [22050, 24000, 16000], 0: [11025, 12000, 8000] }[(frames[at + 1] >> 3) & 3];
  format.sampleRate = (rates && rates[(frames[at + 2] >> 2) & 3]) || format.sampleRate;
}

module.exports = { Library, audioMime, isJpeg };

'use strict';
const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');
const { randomHex, clamp, str, int, fileExists } = require('./util');
const { audioMime } = require('./library');

const BLOCK_SIZE = 128 * 1024;
const MAX_CHUNK = 192 * 1024;
const SESSION_TTL = 2 * 60 * 60 * 1000;
const MAX_HOST_SESSIONS = 4;
const MAX_REMOTE_SESSIONS = 6;
const MAX_BLOCKS = 24;
const MAX_TRACKS = 40;

const plainId = (id) => id.replace(/^local:/i, '');
const refuse = (error) => ({ ok: false, error });

/** Drops the oldest entries of a Map that is kept in order of use. */
function keepNewest(map, limit) {
  while (map.size > limit) map.delete(map.keys().next().value);
}

/**
 * Songs stored on one device, played on another over the encrypted Override connection. The owner hands out a token that
 * opens only the songs of the shared queue; the player reads them in blocks and keeps the latest ones.
 */
class LocalShare {
  constructor({ library, override }) {
    this.library = library;
    this.override = override;
    this.hosted = new Map();
    this.remote = new Map();
  }

  // ---- this computer owns the songs
  share(trackIds) {
    const token = randomHex(16), files = new Map();
    let added = 0;
    for (const item of trackIds || []) {
      if (added >= MAX_TRACKS) break;
      const id = plainId(String(item || '')), file = this.library.pathOf(id);
      if (!id || !fileExists(file)) continue;
      files.set(id, file);
      added++;
    }
    this.hosted.set(token, { files, usedAt: Date.now() });
    keepNewest(this.hosted, MAX_HOST_SESSIONS);
    return { token, peerId: this.override.deviceId, peerName: this.override.deviceName, port: this.override.listeningPort() };
  }

  sharedFile(message) {
    const session = this.hosted.get(str(message, 'shareToken'));
    if (!session) return null;
    if (Date.now() - session.usedAt > SESSION_TTL) { this.hosted.delete(str(message, 'shareToken')); return null; }
    session.usedAt = Date.now();
    const id = plainId(str(message, 'trackId')), file = session.files.get(id);
    return file && fileExists(file) ? { id, file } : null;
  }

  /** Answers local_open, local_chunk and local_art of another device. */
  async answer(message) {
    const found = this.sharedFile(message);
    if (!found) return refuse('Not authorized');
    try {
      const command = str(message, 'cmd');
      if (command === 'local_open') return this.openShared(found);
      if (command === 'local_chunk') return await readChunk(found.file, Math.max(0, int(message, 'offset')), clamp(int(message, 'length', BLOCK_SIZE), 1, MAX_CHUNK));
      return await this.sharedArt(found);
    } catch (error) { return refuse(error.message); }
  }

  openShared({ id, file }) {
    const { size } = fs.statSync(file);
    return size > 0 ? { ok: true, size, mime: audioMime(file), hasArt: fileExists(this.library.artPath(id)) } : refuse('Unavailable');
  }

  /** The cover of the song playing here right now, for a device that shows what this one plays. */
  async nowArt(trackId) {
    const id = plainId(trackId), file = id && this.library.pathOf(id);
    if (!fileExists(file)) return refuse('Not playing');
    try { return await this.sharedArt({ id, file }); } catch (error) { return refuse(error.message); }
  }

  async sharedArt({ id, file }) {
    const art = await this.library.artForShare(id, file);
    if (!art) return refuse('No artwork');
    const small = /\.jpe?g$/i.test(path.extname(art)) && fs.statSync(art).size <= 220000;
    const data = small ? (await fsp.readFile(art)).toString('base64') : await this.library.smallJpeg(art);
    return data ? { ok: true, mime: 'image/jpeg', data } : refuse('Art too large');
  }

  // ---- another device owns the songs
  connect({ host, port, acctTag, token, peerId, peerName }) {
    if (!host || !token) return '';
    const id = randomHex(12);
    this.remote.set(id, { host, port, acctTag, token, peerId, peerName, tracks: new Map(), art: new Map(), blocks: new Map() });
    keepNewest(this.remote, MAX_REMOTE_SESSIONS);
    return id;
  }

  async ask(session, command, trackId, extra) {
    const target = { peerId: session.peerId, host: session.host, port: session.port, acctTag: session.acctTag };
    const answer = await this.override.send(target, { cmd: command, shareToken: session.token, trackId, ...extra });
    if (!answer || !answer.ok) return null;
    if (answer._resolvedHost) session.host = answer._resolvedHost;
    return answer;
  }

  /** { size, mime } of a song on the other device, or null. */
  async open(sessionId, trackId) {
    const session = this.remote.get(sessionId);
    if (!session || !trackId) return null;
    if (session.tracks.has(trackId)) return session.tracks.get(trackId);
    const answer = await this.ask(session, 'local_open', trackId).catch(() => null);
    const size = int(answer, 'size');
    if (size <= 0) return null;
    const track = { size, mime: str(answer, 'mime', 'audio/mpeg') };
    session.tracks.set(trackId, track);
    return track;
  }

  block(session, trackId, index) {
    const key = trackId + '|' + index;
    if (!session.blocks.has(key)) {
      const loading = this.ask(session, 'local_chunk', trackId, { offset: index * BLOCK_SIZE, length: BLOCK_SIZE })
        .then((answer) => (answer ? Buffer.from(str(answer, 'data'), 'base64') : null))
        .catch(() => null)
        .then((data) => { if (!data) session.blocks.delete(key); return data; });
      session.blocks.set(key, loading);
      keepNewest(session.blocks, MAX_BLOCKS);
    }
    return session.blocks.get(key);
  }

  /** The bytes from `start` on, at most up to the end of their block; null when the other device does not answer. */
  async read(sessionId, trackId, start, count, total) {
    const session = this.remote.get(sessionId);
    if (!session || count <= 0 || start >= total) return null;
    const index = Math.floor(start / BLOCK_SIZE), from = start % BLOCK_SIZE;
    const data = await this.block(session, trackId, index);
    if (!data || data.length <= from) return null;
    if ((index + 1) * BLOCK_SIZE < total) this.block(session, trackId, index + 1);
    return data.subarray(from, from + count);
  }

  async art(sessionId, trackId) {
    const session = this.remote.get(sessionId);
    if (!session || !trackId) return null;
    if (session.art.has(trackId)) return session.art.get(trackId);
    const answer = await this.ask(session, 'local_art', trackId).catch(() => null);
    const jpeg = Buffer.from(str(answer, 'data'), 'base64');
    if (!jpeg.length || jpeg.length > 300000) return null;
    session.art.set(trackId, jpeg);
    keepNewest(session.art, MAX_BLOCKS);
    return jpeg;
  }
}

async function readChunk(file, offset, length) {
  const handle = await fsp.open(file);
  try {
    const { size: total } = await handle.stat();
    if (offset >= total) return { ok: true, offset, total, eof: true, data: '' };
    const buffer = Buffer.alloc(Math.min(length, total - offset));
    const { bytesRead } = await handle.read(buffer, 0, buffer.length, offset);
    return { ok: true, offset, total, eof: offset + bytesRead >= total, data: buffer.toString('base64', 0, bytesRead) };
  } finally { await handle.close(); }
}

module.exports = { LocalShare };

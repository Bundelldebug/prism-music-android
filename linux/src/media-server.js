'use strict';
const fs = require('node:fs');
const http = require('node:http');
const { once } = require('node:events');
const { pipeline } = require('node:stream/promises');
const { randomHex, sameText, fileExists } = require('./util');
const { audioMime } = require('./library');
const { T } = require('./texts');

const PAGE_ORIGIN = 'https://prism.local';
const SHARED_BURST = 512 * 1024;

/**
 * Plays songs to the app's own page and receives the Spotify and TIDAL sign-in redirects. It listens on this computer only
 * and gives music to nobody without the token of this run.
 */
class MediaServer {
  constructor({ library, localShare, onSignIn }) {
    this.library = library;
    this.localShare = localShare;
    this.onSignIn = onSignIn;
    this.token = randomHex(16);
    this.port = 0;
    this.signIn = null;
    this.expectedState = null;
  }

  async start() {
    for (const port of [43821, 43822, 43823, 0]) {
      const server = http.createServer({ maxHeaderSize: 16384, keepAliveTimeout: 1 }, (request, response) => {
        this.answer(request, response).catch(() => response.destroy());
      });
      server.listen({ host: '127.0.0.1', port });
      try { await once(server, 'listening'); } catch { continue; }
      this.server = server;
      this.port = server.address().port;
      return;
    }
  }

  stop() {
    if (this.server) this.server.close();
  }

  // ---- sign-in redirects
  expectSignIn(state) {
    this.signIn = null;
    this.expectedState = state || '';
  }

  takeSignIn() {
    const result = this.signIn;
    this.signIn = null;
    return result;
  }

  finishSignIn(response, query, title) {
    if (this.expectedState === null) { refuse(response, 403, 'oauth not armed'); return; }
    const state = query.get('state'), error = query.get('error');
    if (!error && this.expectedState && !sameText(state || '', this.expectedState)) { refuse(response, 403, 'invalid state'); return; }
    this.signIn = { code: query.get('code'), state, error };
    this.expectedState = null;
    response.writeHead(200, {
      'Content-Type': 'text/html; charset=utf-8',
      'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'",
      'Referrer-Policy': 'no-referrer',
      'Cache-Control': 'no-cache',
    });
    response.end(donePage(title));
    this.onSignIn();
  }

  // ---- requests
  async answer(request, response) {
    const address = new URL(request.url, 'http://127.0.0.1');
    const [, area, ...rest] = address.pathname.split('/');
    if (area === 'callback') { this.finishSignIn(response, address.searchParams, T('Spotify 연결 완료')); return; }
    if (area === 'tidal-callback') { this.finishSignIn(response, address.searchParams, T('TIDAL 연결 완료')); return; }
    if (request.method === 'OPTIONS') { response.writeHead(204, commonHeaders()).end(); return; }
    const serve = { audio: this.serveSong, cover: this.serveCover, 'share-audio': this.serveSharedSong, 'share-art': this.serveSharedArt }[area];
    if (!serve) { refuse(response, 404, 'not found'); return; }
    if (!this.isOwnPage(request, area) || !this.hasToken(request, address)) { refuse(response, 403, 'forbidden'); return; }
    await serve.call(this, request, response, rest.map(decodeURIComponent));
  }

  /** The page is another site than 127.0.0.1: its sound requests name it as the origin, its pictures name nobody. */
  isOwnPage(request, area) {
    const origin = request.headers.origin || '';
    if (origin === PAGE_ORIGIN) return true;
    if (request.headers['sec-fetch-site'] === 'cross-site') return !origin && (area === 'cover' || area === 'share-art');
    return !origin || origin === 'null' || origin === 'http://127.0.0.1:' + this.port;
  }

  hasToken(request, address) {
    return sameText(request.headers['x-prism-token'], this.token) || sameText(address.searchParams.get('t'), this.token);
  }

  async serveSong(request, response, [id]) {
    const file = this.library.pathOf(id);
    if (!fileExists(file)) refuse(response, 404, 'not found');
    else await sendFile(request, response, file, audioMime(file));
  }

  async serveCover(request, response, [key]) {
    const file = [this.library.coverPath(key), this.library.artPath(key)].find(fileExists);
    if (!file) refuse(response, 404, '');
    else await sendFile(request, response, file, 'image/jpeg');
  }

  async serveSharedSong(request, response, [session, trackId]) {
    const song = await this.localShare.open(session, trackId);
    if (!song) { refuse(response, 404, 'share unavailable'); return; }
    const range = readRange(request.headers.range, song.size);
    // answer parts in short bursts, so that sound starts at once
    if (range.partial) range.end = Math.min(range.end, range.start + SHARED_BURST - 1);
    response.writeHead(range.partial ? 206 : 200, rangeHeaders(range, song.size, song.mime));
    if (request.method === 'HEAD') { response.end(); return; }
    for (let at = range.start; at <= range.end && !response.destroyed;) {
      const part = await this.localShare.read(session, trackId, at, range.end - at + 1, song.size);
      if (!part) { response.destroy(); return; }
      if (!response.write(part)) await Promise.race([once(response, 'drain'), once(response, 'close')]);
      at += part.length;
    }
    response.end();
  }

  async serveSharedArt(request, response, [session, trackId]) {
    const jpeg = await this.localShare.art(session, trackId);
    if (!jpeg) { refuse(response, 404, ''); return; }
    response.writeHead(200, { ...commonHeaders(), 'Content-Type': 'image/jpeg', 'Content-Length': jpeg.length });
    response.end(request.method === 'HEAD' ? undefined : jpeg);
  }
}

function commonHeaders() {
  return {
    'Access-Control-Allow-Origin': PAGE_ORIGIN,
    'Access-Control-Allow-Methods': 'GET, OPTIONS',
    'Access-Control-Allow-Headers': 'Range',
    'Access-Control-Expose-Headers': 'Content-Range, Content-Length, Accept-Ranges',
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
    'Cache-Control': 'no-cache',
  };
}

function refuse(response, status, text) {
  response.writeHead(status, { ...commonHeaders(), 'Content-Type': 'text/plain; charset=utf-8' }).end(text);
}

function readRange(header, size) {
  const found = /^bytes=(\d+)-(\d*)$/.exec(header || '');
  const start = found ? Number(found[1]) : 0;
  if (!found || start >= size) return { start: 0, end: size - 1, partial: false };
  const end = found[2] === '' ? size - 1 : Math.min(Number(found[2]), size - 1);
  return { start, end: Math.max(start, end), partial: true };
}

function rangeHeaders({ start, end, partial }, size, mime) {
  const headers = { ...commonHeaders(), 'Content-Type': mime, 'Accept-Ranges': 'bytes', 'Content-Length': Math.max(0, end - start + 1) };
  if (partial) headers['Content-Range'] = `bytes ${start}-${end}/${size}`;
  return headers;
}

async function sendFile(request, response, file, mime) {
  const { size } = fs.statSync(file);
  const range = readRange(request.headers.range, size);
  response.writeHead(range.partial ? 206 : 200, rangeHeaders(range, size, mime));
  if (request.method === 'HEAD' || size === 0) { response.end(); return; }
  try { await pipeline(fs.createReadStream(file, { start: range.start, end: range.end }), response); } catch {}
}

function donePage(title) {
  return `<!doctype html><html><head><meta charset="utf-8"><title>${T('프리즘')}</title><style>
body{font-family:system-ui,sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;background:#0b0b0e;color:#fff;text-align:center}
.card{background:#18181d;border:1px solid rgba(255,255,255,.12);padding:32px 40px;border-radius:24px}
h2{margin:0 0 8px}p{margin:0;color:rgba(255,255,255,.68);font-size:14px}</style></head>
<body><div class="card"><h2>${title}</h2><p>${T('이 탭을 닫고 프리즘 앱으로 돌아가세요.')}</p></div>
<script>setTimeout(function(){try{window.close();}catch(e){}},1200);</script></body></html>`;
}

module.exports = { MediaServer };

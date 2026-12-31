'use strict';
const crypto = require('node:crypto');
const https = require('node:https');
const zlib = require('node:zlib');
const { ApiError, clamp, parseUrl } = require('./util');

const MB = 1024 * 1024;

// the lyrics services, concert listings and release check the page may read through the app
const READABLE_HOSTS = new Set([
  'lrclib.net', 'music.163.com', 'interface.music.163.com', 'c.y.qq.com', 'u.y.qq.com', 'krcs.kugou.com', 'lyrics.kugou.com',
  'api-lyrics.simpmusic.org', 'api.lyrics.ovh', 'api.musixmatch.com', 'namu.wiki', 'rest.bandsintown.com', 'api.github.com', 'lrc.red',
  'lyrics-api.binimum.org', 'lyrics-api.boidu.dev', 'unison.boidu.dev', 'lyricsplus.prjktla.my.id', 'lyricsplus.atomix.one',
  'lyricsplus.binimum.org', 'lyricsplus.prjktla.workers.dev', 'lyricsplus-seven.vercel.app', 'lyrics-plus-backend.vercel.app', 'genius.com',
]);
const READABLE_SUFFIXES = ['.binimum.org', '.boidu.dev'];
const isReadableHost = (host) => READABLE_HOSTS.has(host) || READABLE_SUFFIXES.some((suffix) => host.endsWith(suffix));

const hasLineBreak = (text) => /[\r\n]/.test(text || '');

/** Sends one request and gives back { status, headers, body }. Longer answers are cut at maxBytes. */
function request(url, { method = 'GET', headers = {}, body = null, timeout = 12000, maxBytes = 6 * MB } = {}) {
  return new Promise((resolve, reject) => {
    const address = new URL(url);
    const sent = { 'Accept-Encoding': 'gzip, deflate, br', ...headers };
    const payload = body === null ? null : Buffer.from(body, 'utf8');
    if (payload) sent['Content-Length'] = payload.length;
    let timer;
    const done = (action, value) => { clearTimeout(timer); action(value); };
    const req = https.request(address, { method, headers: sent }, (res) => {
      const chunks = [];
      let size = 0;
      const finish = () => done(resolve, { status: res.statusCode, headers: res.headers, body: Buffer.concat(chunks).toString('utf8') });
      const stream = unpack(res);
      stream.on('data', (chunk) => {
        size += chunk.length;
        if (size <= maxBytes) { chunks.push(chunk); return; }
        req.destroy();
        finish();
      });
      stream.on('end', finish);
      stream.on('error', (error) => done(reject, new ApiError(error.message)));
    });
    timer = setTimeout(() => { req.destroy(); reject(new ApiError('The operation has timed out')); }, timeout);
    req.on('error', (error) => done(reject, new ApiError(error.message)));
    req.end(payload);
  });
}

function unpack(res) {
  const unpackers = { gzip: zlib.createGunzip, deflate: zlib.createInflate, br: zlib.createBrotliDecompress };
  const create = unpackers[res.headers['content-encoding']];
  return create ? res.pipe(create()) : res;
}

/** What the page gets to see of an answer. */
const describe = ({ status, headers, body }) => ({ status, retryAfter: headers['retry-after'] || '', body });

class WebApi {
  constructor({ vault, version, locale }) {
    this.vault = vault;
    this.agent = 'PrismPC/' + version.replaceAll(' ', '-');
    this.locale = locale;
  }

  /** Reads an allowed address; redirects only lead to allowed addresses. */
  async get(url, referer, timeout) {
    if (hasLineBreak(referer)) throw new ApiError('Invalid referer');
    let address = parseUrl(url);
    if (!address || address.protocol !== 'https:') throw new ApiError('Disallowed URL');
    if (!isReadableHost(address.hostname)) throw new ApiError('Host not allowlisted: ' + address.hostname);
    for (let hop = 0; ; hop++) {
      const headers = { 'User-Agent': this.agent };
      if (referer) headers.Referer = referer;
      if (address.hostname === 'api.github.com') headers.Accept = 'application/vnd.github+json';
      const answer = await request(address, { headers, timeout: clamp(timeout || 7000, 2000, 20000), maxBytes: 4 * MB });
      if (![301, 302, 303, 307, 308].includes(answer.status) || hop >= 2) return { status: answer.status, body: answer.body };
      const next = URL.parse(answer.headers.location || '', address);
      if (!answer.headers.location || !next || next.protocol !== 'https:' || !isReadableHost(next.hostname)) throw new ApiError('Disallowed redirect target');
      address = next;
    }
  }

  // ---- YouTube Music
  async ytm(endpoint, body, signedIn, continuation) {
    if (hasLineBreak(continuation)) throw new ApiError('Invalid continuation');
    const allowed = ['browse', 'search', 'next', 'music/get_search_suggestions', 'music/get_queue',
      'subscription/subscribe', 'subscription/unsubscribe', 'playlist/create', 'like/like', 'like/removelike', 'account/account_menu'];
    if (!allowed.includes(endpoint)) throw new ApiError('Invalid YTM endpoint');
    const token = encodeURIComponent(continuation || '');
    const url = token && endpoint === 'browse'
      ? `https://music.youtube.com/youtubei/v1/browse?ctoken=${token}&continuation=${token}&type=next&prettyPrint=false`
      : `https://music.youtube.com/youtubei/v1/${endpoint}?prettyPrint=false`;
    const headers = {
      'Content-Type': 'application/json; charset=UTF-8',
      Origin: 'https://music.youtube.com',
      'X-Origin': 'https://music.youtube.com',
      Referer: 'https://music.youtube.com/',
      'X-YouTube-Client-Name': '67',
      'Accept-Language': 'ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7',
    };
    // the header names the version the page (ytm.js) puts into the body
    const clientVersion = /"clientVersion":"([\w.]+)"/.exec(body || '');
    if (clientVersion) headers['X-YouTube-Client-Version'] = clientVersion[1];
    const cookie = signedIn ? this.vault.get('ytm_cookie') : '';
    if (cookie) {
      headers.Cookie = cookie;
      headers['X-Goog-AuthUser'] = '0';
      headers['X-YouTube-Bootstrap-Logged-In'] = 'true';
      const proof = sapisidHash(cookie, 'https://music.youtube.com');
      if (proof) headers.Authorization = proof;
    }
    const answer = await request(url, { method: 'POST', headers, body: body || '{}', timeout: 12000, maxBytes: 8 * MB });
    if (cookie && answer.status < 400) this.keepNewCookies(cookie, answer.headers['set-cookie']);
    return describe(answer);
  }

  keepNewCookies(sent, setCookies) {
    if (!setCookies || this.vault.get('ytm_cookie') !== sent) return;
    const jar = parseCookies(sent);
    for (const line of setCookies) {
      const [name, value] = splitCookie(line.split(';')[0]);
      if (name) jar.set(name, value);
    }
    this.vault.set('ytm_cookie', joinCookies(jar));
  }

  // ---- Spotify and TIDAL: each token only ever goes to its own service
  async spotifyToken(form) {
    return this.token('https://accounts.spotify.com/api/token', form);
  }

  async tidalToken(form) {
    return this.token('https://auth.tidal.com/v1/oauth2/token', form);
  }

  async token(url, form) {
    return describe(await request(url, { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: form || '', timeout: 15000 }));
  }

  async spotify({ method, path, body, contentType, token, acceptLanguage }) {
    if (hasLineBreak(contentType) || hasLineBreak(acceptLanguage)) throw new ApiError('Invalid Spotify API header');
    return this.call('Spotify', 'https://api.spotify.com/v1', { method, path, body, token }, {
      Accept: 'application/json',
      'Accept-Language': (acceptLanguage || '').trim() || this.locale(),
    }, contentType || 'application/json');
  }

  async tidal({ method, path, body, token }) {
    const type = 'application/vnd.api+json';
    return this.call('TIDAL', 'https://openapi.tidal.com/v2', { method, path, body, token }, { Accept: type }, type);
  }

  async listenBrainz(method, path, body, token) {
    if (!token || hasLineBreak(token)) throw new ApiError('Invalid ListenBrainz token');
    const headers = { 'User-Agent': this.agent, Authorization: 'Token ' + token };
    if (body !== null) headers['Content-Type'] = 'application/json';
    return describe(await request('https://api.listenbrainz.org' + path, { method, headers, body, timeout: 15000 }));
  }

  async call(service, base, { method, path, body, token }, headers, contentType) {
    if (hasLineBreak(token)) throw new ApiError(`Invalid ${service} API header`);
    const verb = (method || 'GET').trim().toUpperCase();
    if (!['GET', 'POST', 'PUT', 'DELETE'].includes(verb)) throw new ApiError('Disallowed HTTP method');
    const address = parseUrl(/^https:\/\//i.test(path || '') ? path : base + (path || ''));
    if (!address || address.protocol !== 'https:' || address.host !== new URL(base).host) throw new ApiError(`Disallowed ${service} API host`);
    if (token) headers.Authorization = 'Bearer ' + token;
    const withBody = (body !== null && body !== undefined) || verb === 'PUT' || verb === 'POST';
    if (withBody) headers['Content-Type'] = contentType;
    return describe(await request(address, { method: verb, headers, body: withBody ? body || '' : null, timeout: 15000 }));
  }
}

function splitCookie(pair) {
  const equals = pair.indexOf('=');
  return equals > 0 ? [pair.slice(0, equals).trim(), pair.slice(equals + 1).trim()] : ['', ''];
}

function parseCookies(header) {
  const jar = new Map();
  for (const pair of (header || '').split(';')) {
    const [name, value] = splitCookie(pair.trim());
    if (name) jar.set(name, value);
  }
  return jar;
}

const joinCookies = (jar) => [...jar].map(([name, value]) => `${name}=${value}`).join('; ');

/** True when the cookies belong to a signed-in Google account. */
function hasGoogleSignIn(jar) {
  return ['SAPISID', '__Secure-3PAPISID', '__Secure-1PAPISID'].some((name) => jar.has(name))
    && ['SID', '__Secure-3PSID', '__Secure-1PSID'].some((name) => jar.has(name));
}

function sapisidHash(cookie, origin) {
  const jar = parseCookies(cookie);
  const first = jar.get('__Secure-1PAPISID'), third = jar.get('__Secure-3PAPISID');
  const primary = jar.get('SAPISID') || third || first;
  if (!primary) return '';
  const seconds = Math.floor(Date.now() / 1000);
  const proof = (label, id) => `${label} ${seconds}_${crypto.createHash('sha1').update(`${seconds} ${id} ${origin}`).digest('hex')}`;
  const parts = [proof('SAPISIDHASH', primary)];
  if (first) parts.push(proof('SAPISID1PHASH', first));
  if (third) parts.push(proof('SAPISID3PHASH', third));
  return parts.join(' ');
}

module.exports = { WebApi, request, parseCookies, joinCookies, hasGoogleSignIn };

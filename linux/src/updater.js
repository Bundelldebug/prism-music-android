'use strict';
const { execFile } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const https = require('node:https');
const path = require('node:path');
const { promisify } = require('node:util');
const { ApiError, parseObject, str, num, list, fileExists } = require('./util');

const run = promisify(execFile);
const REPO = 'bundelldebug/prism-music-android';   // GitHub ignores the case; the asset check below compares in lower case
const LATEST = `https://api.github.com/repos/${REPO}/releases/latest`;
const ASSET_PATH = `/${REPO}/releases/download/`;
const ASSET_STORES = ['objects.githubusercontent.com', 'release-assets.githubusercontent.com'];
const MAX_BYTES = 400 * 1024 * 1024;
const ARCHIVE = 'Prism_Linux_x86_64.tar.gz';

/** "v9.5-A1B7" becomes "9.5 A1B7"; "v9.5.31" stays a number. */
function displayVersion(tag) {
  return String(tag || '').trim().replace(/^v/i, '').replace(/[-_]/g, ' ').replace(/^(\d+\.\d+)\.(?=[A-Za-z]\d[A-Za-z]\d$)/, '$1 ').toUpperCase();
}

/** The same order as on Android and Windows: lettered versions are newer than numbered ones. */
function sortKey(version) {
  const found = /^(\d{1,4})\.(\d{1,4})(?:\.(\d{1,6})| ([A-Z]\d[A-Z]\d))?$/.exec(displayVersion(version));
  if (!found) return '';
  const head = found[1].padStart(4, '0') + '.' + found[2].padStart(4, '0');
  return found[4] ? `${head}.1.${found[4]}` : `${head}.0.${(found[3] || '0').padStart(6, '0')}`;
}

const isNewer = (candidate, current) => !!sortKey(candidate) && !!sortKey(current) && sortKey(candidate) > sortKey(current);

/**
 * Replaces this copy with the latest release. Only a copy put in place by install.sh can do that; packages are updated by
 * the system instead.
 */
class Updater {
  constructor({ web, version, appDir }) {
    this.web = web;
    this.version = version;
    this.appDir = appDir;
    this.busy = false;
  }

  canReplace() {
    return fileExists(path.join(this.appDir, '.installed')) && canWrite(path.dirname(this.appDir));
  }

  async latest() {
    const answer = await this.web.get(LATEST, '', 9000);
    if (answer.status !== 200) throw new ApiError(`업데이트를 확인하지 못했어요 (${answer.status})`);
    const release = parseObject(answer.body);
    const asset = this.canReplace() && list(release, 'assets').find((item) => str(item, 'name') === ARCHIVE && isReleaseAsset(str(item, 'browser_download_url')));
    const digest = /^sha256:([0-9a-f]{64})$/i.exec(str(asset, 'digest'));
    return {
      version: displayVersion(str(release, 'tag_name')),
      url: asset && digest ? str(asset, 'browser_download_url') : '', sha256: digest ? digest[1].toLowerCase() : '', size: num(asset, 'size'),
    };
  }

  async check() {
    const release = await this.latest();
    return { current: this.version, latest: release.version, newer: isNewer(release.version, this.version), installable: !!release.url };
  }

  /** Downloads, checks and puts the new version in place; gives the program to start next. */
  async install(onProgress) {
    if (this.busy) throw new ApiError('이미 업데이트를 받고 있어요');
    this.busy = true;
    try {
      const release = await this.latest();
      if (!this.canReplace()) throw new ApiError('이 설치본은 배포판의 패키지 관리자로 업데이트해 주세요');
      if (!isNewer(release.version, this.version)) throw new ApiError('이미 최신 버전이에요');
      if (!release.url) throw new ApiError('릴리스에서 확인 가능한 설치 파일을 찾지 못했어요');
      return await this.replaceFolder(release, onProgress);
    } finally { this.busy = false; }
  }

  async replaceFolder(release, onProgress) {
    const parent = path.dirname(this.appDir), work = fs.mkdtempSync(path.join(parent, '.prism-update-')), old = path.join(work, 'old');
    try {
      const archive = path.join(work, ARCHIVE);
      await download(release, archive, onProgress);
      await run('tar', ['-xzf', archive, '-C', work, '--no-same-owner']);
      const fresh = path.join(work, 'prism-music');
      if (!fileExists(path.join(fresh, 'prism-music'))) throw new ApiError('설치 파일의 내용이 올바르지 않아요');
      fs.writeFileSync(path.join(fresh, '.installed'), '');
      fs.renameSync(this.appDir, old);
      try { fs.renameSync(fresh, this.appDir); } catch (error) { fs.renameSync(old, this.appDir); throw error; }
      return path.join(this.appDir, 'prism-music');
    } finally { fs.rmSync(work, { recursive: true, force: true }); }
  }
}

function canWrite(folder) {
  try { fs.accessSync(folder, fs.constants.W_OK); return true; } catch { return false; }
}

function isReleaseAsset(url) {
  const address = URL.parse(url);
  return !!address && address.protocol === 'https:' && address.host === 'github.com' && address.pathname.toLowerCase().startsWith(ASSET_PATH);
}

function openDownload(url, hop = 0) {
  return new Promise((resolve, reject) => {
    const request = https.get(url, { headers: { 'User-Agent': 'PrismPC-Updater' }, timeout: 30000 }, (response) => {
      if (response.statusCode === 200) { resolve(response); return; }
      response.resume();
      const next = URL.parse(response.headers.location || '', url);
      const allowed = next && next.protocol === 'https:' && (ASSET_STORES.includes(next.host) || isReleaseAsset(next.href));
      if (response.statusCode < 300 || response.statusCode > 399 || !response.headers.location || !allowed || hop >= 4) {
        reject(new ApiError(`업데이트 파일을 받지 못했어요 (${response.statusCode})`));
      } else openDownload(next.href, hop + 1).then(resolve, reject);
    });
    request.on('timeout', () => request.destroy(new ApiError('업데이트 파일을 받지 못했어요')));
    request.on('error', reject);
  });
}

/** Saves the file and keeps it only when its size and SHA-256 are the ones the release names. */
async function download({ url, size, sha256 }, file, onProgress) {
  if (!(size > 0 && size <= MAX_BYTES)) throw new ApiError('설치 파일 크기가 올바르지 않아요');
  const hash = crypto.createHash('sha256'), output = fs.createWriteStream(file, { flags: 'w', mode: 0o600 });
  let total = 0, shown = -1;
  try {
    for await (const part of await openDownload(url)) {
      total += part.length;
      if (total > size) break;
      hash.update(part);
      if (!output.write(part)) await new Promise((resolve) => output.once('drain', resolve));
      const percent = Math.floor(total * 100 / size);
      if (percent !== shown) onProgress(shown = percent);
    }
    await new Promise((resolve, reject) => output.end((error) => (error ? reject(error) : resolve())));
    if (total !== size || hash.digest('hex') !== sha256) throw new ApiError('설치 파일 검증에 실패했어요. 설치하지 않았어요');
  } catch (error) {
    output.destroy();
    fs.rmSync(file, { force: true });
    throw error;
  }
}

module.exports = { Updater, displayVersion, isNewer };

'use strict';
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

/** An error whose text is meant for the page that asked. */
class ApiError extends Error {}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const randomHex = (bytes) => crypto.randomBytes(bytes).toString('hex');
const clamp = (value, low, high) => Math.max(low, Math.min(high, value));

function sameText(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  return sameBytes(Buffer.from(a), Buffer.from(b));
}

function sameBytes(a, b) {
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

// Arguments come from a page or another device: read them by type and fall back otherwise.
const str = (from, key, fallback = '') => {
  const value = from && from[key];
  if (value === undefined || value === null) return fallback;
  return typeof value === 'string' ? value : typeof value === 'object' ? JSON.stringify(value) : String(value);
};
const num = (from, key, fallback = 0) => {
  const value = Number(from && from[key]);
  return from && from[key] !== undefined && from[key] !== null && from[key] !== '' && Number.isFinite(value) ? value : fallback;
};
const int = (from, key, fallback = 0) => Math.trunc(num(from, key, fallback));
const bool = (from, key, fallback = false) => {
  const value = from && from[key];
  if (typeof value === 'boolean') return value;
  if (value === undefined || value === null) return fallback;
  return value === 'true' || value === 1 || value === '1';
};
const list = (from, key) => (from && Array.isArray(from[key]) ? from[key] : []);
const object = (from, key) => {
  const value = from && from[key];
  return value && typeof value === 'object' && !Array.isArray(value) ? value : null;
};

function parseObject(text) {
  try {
    const value = JSON.parse(text);
    return value && typeof value === 'object' && !Array.isArray(value) ? value : {};
  } catch { return {}; }
}

/** The address as a URL, or null when it is not one. */
function parseUrl(text) {
  try { return new URL(text); } catch { return null; }
}

function isHostMatch(host, domain) {
  return host === domain || host.endsWith('.' + domain);
}

/** Replaces the file in one step, so a crash never leaves half of it. */
function writeFileAtomic(file, data, mode = 0o600) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const temp = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(temp, data, { mode });
  fs.renameSync(temp, file);
}

const fileExists = (file) => { try { return fs.statSync(file).isFile(); } catch { return false; } };
const folderExists = (folder) => { try { return fs.statSync(folder).isDirectory(); } catch { return false; } };

module.exports = {
  ApiError, sleep, randomHex, clamp, sameText, sameBytes, str, num, int, bool, list, object, parseObject, parseUrl, isHostMatch,
  writeFileAtomic, fileExists, folderExists,
};

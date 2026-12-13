'use strict';
const { execFile } = require('node:child_process');
const dgram = require('node:dgram');
const net = require('node:net');
const os = require('node:os');
const { sleep, parseObject, bool, list, object } = require('./util');

const DISCOVERY_PORT = 48392;
const TCP_PORT = 48393;
const MULTICAST = '239.255.77.83';
const MAX_FRAME = 524288;
const BIG_FRAME = 60000;

/** This computer's own IPv4 addresses, without loopback. */
function ownInterfaces() {
  return Object.values(os.networkInterfaces()).flat().filter((item) => item && item.family === 'IPv4' && !item.internal);
}

const ownAddresses = () => [...new Set(ownInterfaces().map((item) => item.address))];

const toNumber = (address) => address.split('.').reduce((value, part) => value * 256 + Number(part), 0);
const toAddress = (value) => [24, 16, 8, 0].map((shift) => Math.floor(value / 2 ** shift) % 256).join('.');

/** "::ffff:1.2.3.4" becomes "1.2.3.4"; other IPv6 addresses become "". */
function cleanIpv4(raw) {
  const address = String(raw || '').trim().replace(/^::ffff:/i, '');
  return address.includes(':') ? '' : address;
}

/** Home networks, the Tailscale range and link-local: the only addresses another device may tell us about. */
function isPrivateAddress(address) {
  if (!net.isIPv4(address || '')) return false;
  const [a, b] = address.split('.').map(Number);
  return a === 10 || (a === 192 && b === 168) || (a === 172 && b >= 16 && b <= 31) || (a === 100 && b >= 64 && b <= 127) || (a === 169 && b === 254);
}

function splitAddress(address, fallbackPort = TCP_PORT) {
  const [host, port] = address.split(':');
  return { host, port: Number(port) > 0 ? Number(port) : fallbackPort };
}

// ---- TCP: one message and one answer, each with its length in front
function connect(host, port, timeout) {
  return new Promise((resolve, reject) => {
    const socket = net.connect({ host, port });
    const fail = (error) => { clearTimeout(timer); socket.destroy(); reject(error); };
    const timer = setTimeout(() => fail(new Error('Unreachable')), timeout);
    socket.once('error', fail);
    socket.once('connect', () => { clearTimeout(timer); socket.off('error', fail); socket.on('error', () => {}); resolve(socket); });
  });
}

function frame(text) {
  const body = Buffer.from(text || '{}', 'utf8'), header = Buffer.alloc(4);
  header.writeUInt32BE(body.length);
  return Buffer.concat([header, body]);
}

/** The next message, '' when the other side closed first or sent nonsense; rejects with code TIMEOUT when it stays silent. */
function readFrame(socket, timeout) {
  return new Promise((resolve, reject) => {
    const parts = [];
    let size = 0;
    const finish = (action, value) => {
      clearTimeout(timer);
      socket.off('data', onData).off('close', onEnd).off('end', onEnd).off('error', onEnd);
      action(value);
    };
    const onEnd = () => finish(resolve, '');
    const onData = (part) => {
      parts.push(part);
      size += part.length;
      if (size < 4) return;
      const data = parts.length === 1 ? parts[0] : Buffer.concat(parts);
      const length = data.readUInt32BE(0);
      if (length === 0 || length > MAX_FRAME) { finish(resolve, ''); return; }
      if (size >= 4 + length) finish(resolve, data.toString('utf8', 4, 4 + length));
    };
    const timer = setTimeout(() => finish(reject, Object.assign(new Error('Timed out'), { code: 'TIMEOUT' })), timeout);
    socket.on('data', onData).on('close', onEnd).on('end', onEnd).on('error', onEnd);
  });
}

/** Sends the answer. After a long one the reader closes first: closing at once loses data inside some tunnels. */
function writeFinalFrame(socket, text) {
  const data = frame(text);
  if (data.length < BIG_FRAME) { socket.end(data); return; }
  socket.write(data);
  const timer = setTimeout(() => socket.destroy(), 6000);
  socket.once('end', () => socket.end());
  socket.once('close', () => clearTimeout(timer));
}

/** Connects to all addresses at once, the first with a head start, and keeps whichever answers first. */
async function race(addresses, timeout) {
  let winner = null;
  const attempts = addresses.map(async ({ host, port }, index) => {
    if (index > 0) await sleep(220);
    if (winner) return;
    const socket = await connect(host, port, timeout);
    if (winner) socket.destroy();
    else winner = { socket, host, port };
  });
  await Promise.race([
    Promise.allSettled(attempts),
    Promise.any(attempts.map((attempt) => attempt.then(() => { if (!winner) throw new Error(); }))).catch(() => new Promise(() => {})),
  ]);
  return winner;
}

/** The addresses that have the port open, asked all at once. */
async function findOpen(hosts, port, timeout) {
  const found = [];
  await Promise.all(hosts.map(async (host) => {
    try { (await connect(host, port, timeout)).destroy(); found.push(host); } catch {}
  }));
  return found;
}

/** Every other address of the home networks this computer is in, at most 254 for each. */
function lanNeighbours() {
  const own = ownAddresses(), found = new Set();
  for (const { address, netmask } of ownInterfaces()) {
    if (!/^(192\.168|10|172\.(1[6-9]|2\d|3[01]))\./.test(address)) continue;
    const size = Math.min(256, 2 ** 32 - toNumber(netmask)), first = Math.floor(toNumber(address) / size) * size;
    for (let i = 1; i < size - 1; i++) found.add(toAddress(first + i));
  }
  return [...found].filter((address) => !own.includes(address));
}

// ---- UDP: short broadcasts in the home network
class Broadcaster {
  constructor(onMessage) {
    this.onMessage = onMessage;
  }

  start() {
    const socket = dgram.createSocket({ type: 'udp4', reuseAddr: true });
    this.socket = socket;
    socket.on('error', () => {});
    socket.on('message', (data, remote) => {
      if (data.length > 0 && data.length <= 2048) this.onMessage(parseObject(data.toString('utf8')), remote.address);
    });
    socket.bind(DISCOVERY_PORT, () => {
      for (const address of ownAddresses()) { try { socket.addMembership(MULTICAST, address); } catch {} }
    });
  }

  stop() {
    try { this.socket.close(); } catch {}
    this.socket = null;
  }

  /** Sends from every interface by its own address, so that a VPN does not swallow the broadcast, and to known devices. */
  send(text, hosts) {
    const data = Buffer.from(text, 'utf8');
    for (const { address, netmask } of ownInterfaces()) {
      const subnet = toAddress(toNumber(address) + (2 ** 32 - 1 - toNumber(netmask)) - (toNumber(address) % (2 ** 32 - toNumber(netmask))));
      sendOnce(address, data, [subnet, '255.255.255.255', MULTICAST]);
    }
    if (hosts.length) sendOnce(undefined, data, hosts);
  }
}

function sendOnce(from, data, targets) {
  const socket = dgram.createSocket('udp4');
  socket.on('error', () => {});
  let waiting = targets.length;
  socket.bind({ address: from, port: 0 }, () => {
    try { socket.setBroadcast(true); } catch {}
    for (const target of targets) {
      socket.send(data, DISCOVERY_PORT, target, () => { if (--waiting === 0) socket.close(); });
    }
  });
}

// ---- Tailscale: devices of the user's private network, when it is installed
let tailscale = { at: 0, hosts: [] };
function tailscaleHosts() {
  if (Date.now() - tailscale.at < 20000) return Promise.resolve(tailscale.hosts);
  tailscale = { at: Date.now(), hosts: tailscale.hosts };
  return new Promise((resolve) => {
    execFile('tailscale', ['status', '--json'], { timeout: 1800, maxBuffer: 4 * 1024 * 1024 }, (error, output) => {
      const peers = Object.values(object(parseObject(output || ''), 'Peer') || {}).filter((peer) => bool(peer, 'Online', true));
      tailscale.hosts = [...new Set(peers.flatMap((peer) => list(peer, 'TailscaleIPs')).filter((address) => net.isIPv4(String(address))))];
      resolve(tailscale.hosts);
    });
  });
}

module.exports = {
  TCP_PORT, Broadcaster, ownAddresses, cleanIpv4, isPrivateAddress, splitAddress, connect, frame, readFrame, writeFinalFrame, race, findOpen,
  lanNeighbours, tailscaleHosts,
};

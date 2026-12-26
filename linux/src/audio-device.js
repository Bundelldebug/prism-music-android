'use strict';
const { execFile, spawn } = require('node:child_process');

const { T } = require('./texts');

const FALLBACK = { get name() { return T('이 PC'); }, rawName: '', kind: 'speaker' };

const run = (file, args) => new Promise((resolve) => {
  execFile(file, args, { timeout: 3000, maxBuffer: 4 * 1024 * 1024, env: { ...process.env, LC_ALL: 'C.UTF-8' } }, (error, output) => resolve(error ? '' : output));
});

/** Where sound comes out now, asked of PipeWire or PulseAudio. */
async function currentDevice() {
  const name = (await run('pactl', ['get-default-sink'])).trim();
  if (!name) return FALLBACK;
  try {
    const sink = JSON.parse(await run('pactl', ['-f', 'json', 'list', 'sinks'])).find((item) => item.name === name);
    if (!sink) return FALLBACK;
    const properties = sink.properties || {};
    const port = (sink.ports || []).find((item) => item.name === sink.active_port) || {};
    const kind = kindOf(sink, properties, port);
    return { name: displayName(sink, properties, kind), rawName: sink.description || name, kind };
  } catch { return FALLBACK; }
}

function kindOf(sink, properties, port) {
  const text = [sink.description, sink.name, properties['device.product.name']].join(' ').toLowerCase();
  const form = (properties['device.form_factor'] || '').toLowerCase(), type = (port.type || '').toLowerCase();
  if (/\bdac\b|fiio|moondrop|dragonfly|topping|\bifi\b/.test(text)) return 'dac';
  if (/pebble|edifier/.test(text)) return 'speaker';
  if (/headset|hands-free/.test(form) || type === 'headset') return 'headset';
  if (/headphone|earphone|portable/.test(form) || type.startsWith('headphone') || /headphone|buds|airpods/.test(text)) return 'headphones';
  if (type === 'hdmi' || /hdmi|displayport/.test(text)) return 'hdmi';
  if (type === 'spdif' || /iec958/.test(text)) return 'dac';
  return 'speaker';
}

function displayName(sink, properties, kind) {
  const own = { headphones: T('헤드폰'), headset: T('헤드셋') }[kind];
  const isExternal = ['bluetooth', 'usb'].includes((properties['device.bus'] || '').toLowerCase()) || (properties['device.api'] || '').startsWith('bluez');
  const description = (sink.description || '').replace(/\((R|TM|C)\)/gi, '').replace(/\s+(Analog|Digital)\s+Stereo.*$/i, '').trim();
  if (isExternal || !own) return description || FALLBACK.name;
  return own;
}

/** Tells `onChange` when another output becomes the default one or its plug changes. */
function watchDevice(onChange) {
  let last = '', timer = null, child = null, stopped = false;
  const check = async () => {
    const device = await currentDevice(), text = JSON.stringify(device);
    if (last && text !== last && !stopped) onChange(device);
    last = text;
  };
  try {
    child = spawn('pactl', ['subscribe'], { stdio: ['ignore', 'pipe', 'ignore'] });
    child.on('error', () => {});
    child.stdout.on('data', (data) => {
      if (!/on (server|sink|card) /.test(data.toString())) return;
      clearTimeout(timer);
      timer = setTimeout(check, 400);
    });
  } catch {}
  check();
  return () => { stopped = true; clearTimeout(timer); if (child) child.kill(); };
}

module.exports = { currentDevice, watchDevice };

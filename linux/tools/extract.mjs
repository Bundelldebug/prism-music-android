// Reads what the Windows host and the Linux host have in common out of the Windows sources, so that there is one
// copy to maintain: the scripts of the hidden players and the table of device model names.
// Usage: node extract.mjs <windows folder> <output folder>
import fs from 'node:fs';
import path from 'node:path';

const [, , windowsDir, outDir] = process.argv;
if (!windowsDir || !outDir) { console.error('extract.mjs <windows folder> <output folder>'); process.exit(2); }

/** Reads C# string literals and names joined with "+", starting at `from`, up to the closing semicolon. */
function readStringExpression(source, from, known) {
  let at = from, value = '';
  for (;;) {
    while (/\s/.test(source[at])) at++;
    const ch = source[at];
    if (ch === ';') return { value, end: at };
    if (ch === '+') { at++; continue; }
    if (ch === '/' && source[at + 1] === '/') { at = source.indexOf('\n', at); continue; }
    if (ch === '@' && source[at + 1] === '"') {
      at += 2;
      for (;;) {
        if (source[at] !== '"') { value += source[at++]; continue; }
        if (source[at + 1] !== '"') { at++; break; }
        value += '"';
        at += 2;
      }
      continue;
    }
    if (ch === '"') {
      const start = at++;
      while (source[at] !== '"') at += source[at] === '\\' ? 2 : 1;
      at++;
      value += JSON.parse(source.slice(start, at));
      continue;
    }
    const name = /^[A-Za-z_]\w*/.exec(source.slice(at, at + 80));
    if (!name || !(name[0] in known)) throw new Error('Unexpected text at ' + at + ': ' + source.slice(at, at + 40));
    value += known[name[0]];
    at += name[0].length;
  }
}

const read = (name) => fs.readFileSync(path.join(windowsDir, 'src', name), 'utf8').replace(/^﻿/, '').replace(/\r\n/g, '\n');

const scripts = {};
const source = read('MainWindow.PageScripts.cs');
const declaration = /const string (\w+)\s*=/g;
for (let found; (found = declaration.exec(source));) {
  const { value, end } = readStringExpression(source, declaration.lastIndex, scripts);
  scripts[found[1]] = value;
  declaration.lastIndex = end;
}
const wanted = ['SPOTIFY_SDK_HTML', 'TIDAL_SDK_VER', 'TIDAL_WEB_BRIDGE_JS', 'DETECT_TIDAL_QUALITY_JS', 'TIDAL_SDK_HTML', 'YTM_BRIDGE_JS'];
for (const name of wanted) if (!scripts[name]) throw new Error('Missing in MainWindow.PageScripts.cs: ' + name);

const names = [];
const rule = /new PrefixRule\("((?:[^"\\]|\\.)*)",\s*"((?:[^"\\]|\\.)*)",\s*"((?:[^"\\]|\\.)*)"\)/g;
for (const [, prefix, en, ko] of read('DeviceNames.cs').matchAll(rule)) names.push([prefix, en, ko]);
if (names.length < 100) throw new Error('Only ' + names.length + ' device names found in DeviceNames.cs');

fs.mkdirSync(outDir, { recursive: true });
fs.writeFileSync(path.join(outDir, 'page-scripts.json'), JSON.stringify(scripts));
fs.writeFileSync(path.join(outDir, 'device-names.json'), JSON.stringify(names));
console.log(`${Object.keys(scripts).length} page scripts, ${names.length} device names`);

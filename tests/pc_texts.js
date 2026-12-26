// Every Korean text of the PC app is written as L('…') and needs English and Japanese in windows/app/texts.js.
// node tests/pc_texts.js: lists the ones that are missing, and Korean written without L().
const fs = require('fs'), path = require('path');
const app = path.join(__dirname, '..', 'windows', 'app');
global.window = {};
require(path.join(app, 'texts.js'));
const texts = window.PRISM_TEXTS, missing = new Set(), bare = [];
const korean = /[^'"<>\n]*[가-힣][^'"<>\n]*/g;
const ask = (s, where) => (s.match(korean) || []).forEach(p => { if (!texts[p.trim()]) missing.add(where + ': ' + p.trim()); });
// words that are compared with, not shown
const compared = /indexOf\(|includes\(|===|!==|NO_ARTIST =|'한국어'|'\(노래\)'|\.test\(|\.match\(|replace\(|\/.*[가-힣].*\/[gimu]*/;
for (const f of fs.readdirSync(app).filter(f => f.endsWith('.js') && !/^(texts|i18n|icons|lyrics-sources)\.js$/.test(f))) {
  fs.readFileSync(path.join(app, f), 'utf8').split('\n').forEach((line, i) => {
    const code = line.replace(/\\u([0-9a-f]{4})/gi, (_, h) => String.fromCharCode(parseInt(h, 16)));
    const rest = code.replace(/\bL\((['"`])((?:\\.|(?!\1).)*)\1\)/g, (_, q, s) => { ask(s.replace(/\\n/g, '\n').replace(/\\(.)/g, '$1'), f); return ''; })
      .replace(/^\s*(\/\/|\*|\/\*).*|\s\/\/ .*|\/\*.*?\*\//g, '');
    if (/['"`][^'"`]*[가-힣]/.test(rest) && !compared.test(rest)) bare.push(f + ':' + (i + 1) + ' ' + rest.trim().slice(0, 120));
  });
}
ask(fs.readFileSync(path.join(app, 'index.html'), 'utf8').replace(/<!--[\s\S]*?-->/g, ''), 'index.html');
for (const [k, v] of Object.entries(texts)) if (v.length !== 2 || /[가-힣]/.test(v[0] + v[1])) missing.add('texts.js: ' + k);
console.log(missing.size ? '번역 없음\n' + [...missing].join('\n') : '번역 빠짐 없음 (' + Object.keys(texts).length + '개)');
if (bare.length) console.log('L() 없이 쓴 한국어\n' + bare.join('\n'));
process.exitCode = missing.size || bare.length ? 1 : 0;

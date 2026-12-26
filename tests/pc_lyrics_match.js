// B1E5: which song of a search answer the lyrics are taken from. node tests/pc_lyrics_match.js
const fs = require('fs'), path = require('path'), assert = require('assert');
const window = { Bridge: { prefs: {} } };
new Function('window', 'L', fs.readFileSync(path.join(__dirname, '../windows/app/lyrics.js'), 'utf8'))(window, s => s);
const { closest, cleanTitle, addInterludes } = window.LyricsParse, read = x => ({ title: x.n, sec: x.s, words: x.w });
const pick = (list, title, sec) => { const x = closest(list, read, title, sec); return x && x.id; };
assert.equal(pick([{ id: 1, n: 'Hello', s: 300 }, { id: 2, n: 'Hello', s: 201 }], 'Hello', 200), 2, 'length');
assert.equal(pick([{ id: 1, n: 'Hello', s: 300 }], 'Hello', 200), null, 'nothing of that length');
assert.equal(pick([{ id: 1, n: 'Hello (Live)', s: 200 }, { id: 2, n: 'Hello', s: 203 }], 'Hello', 200), 2, 'other version');
assert.equal(pick([{ id: 1, n: 'Goodbye', s: 200 }, { id: 2, n: 'Hello', s: 201 }], 'Hello', 200), 2, 'title');
assert.equal(pick([{ id: 1, n: '你好', s: 200 }], 'Hello', 200), 1, 'a title in another language still counts');
assert.equal(pick([{ id: 1, n: 'Hello', s: 200, w: false }, { id: 2, n: 'Hello', s: 202, w: true }], 'Hello', 200), 2, 'synced');
assert.equal(pick(null, 'Hello', 200), null);
assert.equal(cleanTitle('Re-Live'), 'Re-Live');
assert.equal(cleanTitle('Song - 2011 Remastered'), 'Song');
assert.equal(cleanTitle('Song - Live at Wembley'), 'Song');
// B1E6: lines with only a note are breaks
const breaks = addInterludes([{ t: 1000, text: 'a' }, { t: 3000, text: '♪' }, { t: 4000, text: '♪ ♪' }, { t: 9000, text: 'b' }, { t: 30000, text: 'c' }, { t: 33000, text: '♪' }]);
assert.deepEqual(breaks.map(l => l.interlude ? l.t + '-' + l.endT : l.text), ['a', '3000-9000', 'b', '13500-30000', 'c']);
assert.deepEqual(addInterludes(breaks).length, breaks.length, 'twice is once');
console.log('OK');

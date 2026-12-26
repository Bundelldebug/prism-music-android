/**
 * B1D8: what was typed into a search, compared with titles and names. Every word has to be there, in any order and in
 * any of the fields; first consonants ("ㅇㅇㅇ", also "좋ㅇ") stand for Korean syllables, and spaces do not matter in
 * Korean and Japanese. Same rules as SearchText.java on Android.
 */
(function () {
  'use strict';
  var FIRST = 'ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ';

  /** Lower case, composed letters, one space between words, no quotes: "Don't" is found by "dont". */
  function clean(s) {
    return String(s || '').normalize('NFC').toLowerCase().replace(/['’‘`"“”]/g, '').replace(/[^\S\n]+/g, ' ');
  }

  function startsAt(text, at, word) {
    if (at + word.length > text.length) return false;
    for (var i = 0; i < word.length; i++) {
      var c = text[at + i], code = c.charCodeAt(0) - 0xAC00;
      if (c !== word[i] && !(code >= 0 && code < 11172 && FIRST[Math.floor(code / 588)] === word[i])) return false;
    }
    return true;
  }

  function byConsonants(text, word) {
    if (!/[ㄱ-ㅎ]/.test(word)) return false;
    for (var at = 0; at + word.length <= text.length; at++) if (startsAt(text, at, word)) return true;
    return false;
  }

  window.searchText = function (query) {
    var words = clean(query).split(/\s/).filter(Boolean);

    /** True for an empty search too. */
    function matches(fields) {
      if (!words.length) return true;
      var text = clean(fields.map(function (f) { return f || ''; }).join('\n')), packed = null;
      return words.every(function (w) {
        if (text.indexOf(w) >= 0) return true;
        if (!/[\u3040-\ud7a3]/.test(w)) return false;
        if (packed === null) packed = text.replace(/ /g, '');
        return packed.indexOf(w) >= 0 || byConsonants(packed, w);
      });
    }

    /** Smaller is better: the title starts with all that was typed, has the words, or only the other fields do. */
    function rank(title) {
      if (!matches([title])) return 2;
      var t = clean(title);
      return t.indexOf(words.join(' ')) === 0 || startsAt(t.replace(/ /g, ''), 0, words.join('')) ? 0 : 1;
    }

    return {
      matches: matches,
      /** The list's items that match, best first; fieldsOf gives an item's texts, the title first. */
      pick: function (list, fieldsOf) {
        var ranks = [[], [], []];
        list.forEach(function (x) { var f = fieldsOf(x); if (matches(f)) ranks[rank(f[0])].push(x); });
        return ranks[0].concat(ranks[1], ranks[2]);
      }
    };
  };
})();

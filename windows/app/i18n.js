/* ==========================================================================
   Prism PC Multi-Language Dictionary (ko / en / ja)
   ========================================================================== */
(function () {
  'use strict';

  var DICT = {
    ko: {
      'app.name': '프리즘',
      'tab.home': '홈',
      'tab.explore': '탐색',
      'tab.library': '보관함',
      'tab.settings': '설정',
      'src.spotify': 'Spotify',
      'src.ytm': 'YouTube Music',
      'src.local': '기기 음악',
      'src.localShort': '기기',
      'sb.discover': '바로가기',
      'sb.playlists': '공용 플레이리스트',
      'sb.recap': '리캡',
      'sb.bitperfect': '비트퍼펙트 어시스트',
      'np.queue': '대기열',
      'np.lyrics': '가사',
      'drop.title': '여기에 음악 파일이나 폴더를 놓으세요',
      'drop.sub': 'FLAC, WAV, MP3, M4A, OGG, OPUS 즉시 재생 및 보관함 추가',
      'search.placeholder': '곡, 아티스트, 앨범 검색',
      'home.goodMorning': '좋은 아침이에요',
      'home.goodAfternoon': '좋은 오후예요',
      'home.goodEvening': '좋은 저녁이에요',
      'set.playback': '재생',
      'home.recapTitle': '프리즘 리캡',
      'home.recapSub': '자주 들은 곡과 아티스트 통계',
      'home.unifiedTitle': '공용 플레이리스트',
      'home.unifiedSub': 'Spotify · YouTube Music · 기기 음악을 하나로 묶어 재생',
      'common.play': '재생',
      'common.shuffle': '셔플',
      'common.refresh': '새로고침',
      'common.create': '만들기',
      'common.save': '저장',
      'common.cancel': '취소',
      'common.delete': '삭제',
      'common.edit': '편집',
      'common.add': '추가',
      'common.connect': '연결',
      'common.disconnect': '연결 해제',
      'common.connected': '연결됨',
      'common.notConnected': '연결 안 됨',
      'common.tracks': '곡'
    },
    en: {
      'set.playback': 'Playback',
      'app.name': 'Prism',
      'tab.home': 'Home',
      'tab.explore': 'Explore',
      'tab.library': 'Library',
      'tab.settings': 'Settings',
      'src.spotify': 'Spotify',
      'src.ytm': 'YouTube Music',
      'src.local': 'Local Music',
      'src.localShort': 'Local',
      'sb.discover': 'Quick Access',
      'sb.playlists': 'Unified Playlists',
      'sb.recap': 'Recap',
      'sb.bitperfect': 'Bit-Perfect Assist',
      'np.queue': 'Queue',
      'np.lyrics': 'Lyrics',
      'drop.title': 'Drop music files or folders here',
      'drop.sub': 'Instant playback & import for FLAC, WAV, MP3, M4A, OGG, OPUS',
      'search.placeholder': 'Search songs, artists, albums',
      'home.goodMorning': 'Good morning',
      'home.goodAfternoon': 'Good afternoon',
      'home.goodEvening': 'Good evening',
      'home.recapTitle': 'Prism Recap',
      'home.recapSub': 'Your top songs and artists',
      'home.unifiedTitle': 'Unified Playlists',
      'home.unifiedSub': 'Mix Spotify, YouTube Music, and Local tracks in one playlist',
      'common.play': 'Play',
      'common.shuffle': 'Shuffle',
      'common.refresh': 'Refresh',
      'common.create': 'Create',
      'common.save': 'Save',
      'common.cancel': 'Cancel',
      'common.delete': 'Delete',
      'common.edit': 'Edit',
      'common.add': 'Add',
      'common.connect': 'Connect',
      'common.disconnect': 'Disconnect',
      'common.connected': 'Connected',
      'common.notConnected': 'Not connected',
      'common.tracks': 'tracks'
    },
    ja: {
      'set.playback': '再生',
      'app.name': 'プリズム',
      'tab.home': 'ホーム',
      'tab.explore': '探索',
      'tab.library': 'ライブラリ',
      'tab.settings': '設定',
      'src.spotify': 'Spotify',
      'src.ytm': 'YouTube Music',
      'src.local': 'ローカル音楽',
      'src.localShort': 'ローカル',
      'sb.discover': 'ショートカット',
      'sb.playlists': '統合プレイリスト',
      'sb.recap': 'リキャップ',
      'sb.bitperfect': 'ビットパーフェクトアシスト',
      'np.queue': '再生待ち',
      'np.lyrics': '歌詞',
      'drop.title': '音楽ファイルやフォルダをここにドロップ',
      'drop.sub': 'FLAC, WAV, MP3, M4A, OGG, OPUS をすぐ再生・追加',
      'search.placeholder': '曲・アーティスト・アルバムを検索',
      'home.goodMorning': 'おはようございます',
      'home.goodAfternoon': 'こんにちは',
      'home.goodEvening': 'こんばんは',
      'home.recapTitle': 'プリズム リキャップ',
      'home.recapSub': 'よく聴いた曲とアーティストをひと目でチェック',
      'home.unifiedTitle': '統合プレイリスト',
      'home.unifiedSub': 'Spotify・YouTube Music・ローカル音楽を1つにまとめて再生',
      'common.play': '再生',
      'common.shuffle': 'シャッフル',
      'common.refresh': '更新',
      'common.create': '作成',
      'common.save': '保存',
      'common.cancel': 'キャンセル',
      'common.delete': '削除',
      'common.edit': '編集',
      'common.add': '追加',
      'common.connect': '接続',
      'common.disconnect': '接続解除',
      'common.connected': '接続済み',
      'common.notConnected': '未接続',
      'common.tracks': '曲'
    }
  };

  /** 'system' follows the language of the computer: Korean and Japanese as such, everything else in English. */
  function resolve(choice) {
    if (choice === 'ko' || choice === 'en' || choice === 'ja') return choice;
    var own = (navigator.language || 'ko').slice(0, 2);
    return own === 'ko' || own === 'ja' ? own : 'en';
  }

  // the texts are asked for while the scripts load, before the settings are read: the choice is kept here too
  var KEPT = 'prism_lang', lang = 'ko';
  try { lang = resolve(localStorage.getItem(KEPT)); } catch (_) {}
  document.documentElement.lang = lang;

  var KOREAN = /[^'"<>\n]*[가-힣][^'"<>\n]*/g, known = {};

  function textOf(part) {
    var text = part.trim(), at = lang === 'en' ? 0 : 1, own = window.PRISM_TEXTS[text];
    if (own) return part.replace(text, function () { return own[at]; });
    // a message of the program behind a text that is translated already: "Override failed: 대상 기기의…"
    var colon = text.lastIndexOf(': ', text.search(/[가-힣]/));
    own = colon > 0 && window.PRISM_TEXTS[text.slice(colon + 2)];
    return own ? text.slice(0, colon + 2) + own[at] : part;
  }

  /** The text (it may hold HTML) in the language of the app. Only for texts of the app: never for titles or names. */
  window.L = function (text) {
    if (lang === 'ko') return text;
    if (!(text in known)) known[text] = text.replace(KOREAN, textOf);
    return known[text];
  };

  /** A number and its unit: Ln(1, L('곡')) is "1곡", "1 song" or "1曲". English writes one without the s. */
  window.Ln = function (n, unit) {
    return n + (lang === 'en' && Number(n) === 1 ? unit.replace(/^( [a-z]+)s\b/, '$1') : unit);
  };

  function translatePage() {
    if (lang === 'ko') return;
    document.title = window.L(document.title);
    document.querySelectorAll('body *').forEach(function (e) {
      if (e.tagName === 'SCRIPT' || e.tagName === 'STYLE') return;
      Array.from(e.attributes).forEach(function (a) { if (/[가-힣]/.test(a.value)) a.value = window.L(a.value); });
      e.childNodes.forEach(function (n) { if (n.nodeType === 3 && /[가-힣]/.test(n.data)) n.data = window.L(n.data); });
    });
  }

  window.I18n = {
    get lang() { return lang; },
    get locale() { return { ko: 'ko-KR', en: 'en-US', ja: 'ja-JP' }[lang]; },
    /** Keeps the choice; true when the page has to be loaded again to show it. */
    choose: function (choice) {
      try { localStorage.setItem(KEPT, choice || 'system'); } catch (_) { return false; }
      if (resolve(choice) === lang) return false;
      localStorage.removeItem('prism_ytm_home');   // kept in the old language
      return true;
    },
    apply: function () {
      var nodes = document.querySelectorAll('[data-i18n]');
      for (var i = 0; i < nodes.length; i++) {
        var k = nodes[i].getAttribute('data-i18n');
        nodes[i].textContent = window.I18n.t(k);
      }
      var si = document.getElementById('global-search-input');
      if (si) si.placeholder = window.I18n.t('search.placeholder');
    },
    t: function (key, fallback) {
      return (DICT[lang] && DICT[lang][key]) || (DICT.ko && DICT.ko[key]) || fallback || key;
    }
  };
  translatePage();
  window.I18n.apply();
})();

/* ==========================================================================
   Prism PC YouTube Music Client (ytm.js)
   - Genuine Google Sign-In modal WebView2 + InnerTube WEB_REMIX + SAPISIDHASH
   - ZERO User-Agent spoofing!
   - Hidden official HTML5 YouTube WebView2 player with Ad indicator & Ad-block
   - Rich Home (Listen Again, Quick Picks, Charts, Library), Explore, Library,
     Search, Full Artist (Songs / Albums / Singles / Videos), Album/Playlist,
     and Official YouTube Music Recap
   ========================================================================== */
(function () {
  'use strict';

  var signedIn = false;
  var gen = 0;
  var wantPlaying = false;
  var everStartedGen = -1;
  var loadStampMs = 0;
  var cache = new Map();
  var initPromise = null;
  var listenersBound = false;
  var onStateCb = null;
  var onEndedCb = null;

  var CTX = {
    client: {
      clientName: 'WEB_REMIX',
      clientVersion: '1.20260301.01.00',
      hl: 'ko',
      gl: 'KR'
    }
  };
  var rateLimitedUntil = 0;

  function clearDiskHome() {
    try { localStorage.removeItem('prism_ytm_home'); } catch (_) {}
  }

  function init(callbacks) {
    if (callbacks && callbacks.onState) onStateCb = callbacks.onState;
    if (callbacks && callbacks.onEnded) onEndedCb = callbacks.onEnded;

    if (!listenersBound) {
      listenersBound = true;
      window.Bridge.on('ytm.signedIn', function () {
        signedIn = true;
        cache.clear();
        clearDiskHome();
        window.Bridge.toast('YouTube Music 연결 완료!');
        window.Bridge.emit('ytm.updated');
      });

      window.Bridge.on('ytm.sdk', function (msg) {
        if (!msg) return;
        if (Number(msg.gen || 0) !== gen) return;
        if (msg.type === 'ended') {
          wantPlaying = false;
          if (onEndedCb) onEndedCb();
        } else if (msg.type === 'state' && onStateCb) {
          var adNow = !!msg.adShowing;
          var rawPlaying = !!msg.playing;
          var pMs = Number(msg.posMs || 0);
          if (!adNow && rawPlaying && pMs > 100) {
            everStartedGen = gen;
          }
          var allowPauseSync = adNow || (everStartedGen === gen) || !wantPlaying || (Date.now() - loadStampMs > 12000);
          var effPlaying = rawPlaying || (!allowPauseSync && wantPlaying);
          if (!adNow && !rawPlaying && allowPauseSync) {
            wantPlaying = false;
          }
          onStateCb({
            playing: effPlaying,
            posMs: pMs,
            durMs: Number(msg.durMs || 0),
            adShowing: adNow,
            adRemainSec: Number(msg.adRemainSec || 0),
            adSkippable: !!msg.adSkippable
          });
        }
      });
    }

    if (initPromise) return initPromise;
    initPromise = window.Bridge.invoke('ytm.syncCookies')
      .catch(function () { return window.Bridge.invoke('vault.has', { key: 'ytm_cookie' }); })
      .then(function (has) {
        signedIn = !!has;
        window.Bridge.emit('ytm.updated');
        return signedIn;
      }).catch(function () { return false; });
    return initPromise;
  }

  function login() {
    return window.Bridge.invoke('ytm.login').then(function (has) {
      signedIn = !!has;
      cache.clear();
      clearDiskHome();
      window.Bridge.emit('ytm.updated');
      return signedIn;
    });
  }

  function logout() {
    return window.Bridge.invoke('ytm.logout').then(function () {
      signedIn = false;
      cache.clear();
      clearDiskHome();
      window.Bridge.emit('ytm.updated');
      window.Bridge.toast('YouTube Music 로그아웃 완료');
    });
  }

  function hasYtmContent(j) {
    if (!j || typeof j !== 'object') return false;
    var s = JSON.stringify(j);
    return s.indexOf('musicCarouselShelfRenderer') >= 0
      || s.indexOf('musicShelfRenderer') >= 0
      || s.indexOf('musicPlaylistShelfRenderer') >= 0
      || s.indexOf('musicResponsiveListItemRenderer') >= 0
      || s.indexOf('musicTwoRowItemRenderer') >= 0
      || s.indexOf('gridRenderer') >= 0
      || s.indexOf('musicResponsiveHeaderRenderer') >= 0
      || s.indexOf('musicDetailHeaderRenderer') >= 0
      || s.indexOf('musicEditablePlaylistDetailHeaderRenderer') >= 0
      || s.indexOf('searchSuggestionRenderer') >= 0
      || s.indexOf('activeAccountHeaderRenderer') >= 0;
  }

  var inFlightPosts = new Map();
  var nextPostTs = 0;
  var POST_GAP = 220, POST_BURST = 4;

  /** Start time of the next request: a few at once when it was quiet, then one per POST_GAP. */
  function postTurn() {
    var now = Date.now();
    nextPostTs = Math.max(now, nextPostTs);
    var wait = Math.max(0, nextPostTs - now - (POST_BURST - 1) * POST_GAP);
    nextPostTs += POST_GAP;
    return wait > 0 ? new Promise(function (r) { setTimeout(r, wait); }) : Promise.resolve();
  }

  function post(endpoint, bodyObj, cacheKey, continuation) {
    var staleHit = cacheKey ? cache.get(cacheKey) : null;
    if (staleHit && (Date.now() - staleHit.t < 420000)) {
      return Promise.resolve(staleHit.v);
    }
    if (Date.now() < rateLimitedUntil) {
      return staleHit ? Promise.resolve(staleHit.v) : Promise.reject(new Error('YTM cooldown active'));
    }
    var payload = Object.assign({ context: CTX }, bodyObj || {});
    var bodyJson = JSON.stringify(payload);
    var flightKey = endpoint + '|' + bodyJson + '|' + (continuation || '');
    if (inFlightPosts.has(flightKey)) return inFlightPosts.get(flightKey);

    var sendAttempt = function () {
      return postTurn().then(function () {
        return window.Bridge.invoke('ytm.api', {
          endpoint: endpoint,
          body: bodyJson,
          continuation: continuation || '',
          auth: true
        });
      }).then(function (r) {
        if (r.status === 429 || r.status === 403) {
          rateLimitedUntil = Date.now() + 60000;
          if (staleHit) return staleHit.v;
          throw new Error('YTM HTTP ' + r.status);
        }
        if (r.status >= 400) throw new Error('YTM HTTP ' + r.status);
        var j = JSON.parse(r.body || '{}');
        if (cacheKey && hasYtmContent(j)) cache.set(cacheKey, { t: Date.now(), v: j });
        return j;
      });
    };

    var p = sendAttempt().then(function (v) {
      inFlightPosts.delete(flightKey);
      return v;
    }, function (err) {
      inFlightPosts.delete(flightKey);
      throw err;
    });
    inFlightPosts.set(flightKey, p);
    return p;
  }

  // ---- InnerTube JSON Helpers (Strict cover extraction — avoids straplineThumbnail artist bug!)
  function textOf(node) {
    if (!node) return '';
    if (typeof node === 'string') return node;
    if (node.simpleText) return node.simpleText;
    if (Array.isArray(node.runs)) return node.runs.map(function (r) { return r.text || ''; }).join('');
    return '';
  }

  function bestThumb(node) {
    var list = (node && node.musicThumbnailRenderer && node.musicThumbnailRenderer.thumbnail && node.musicThumbnailRenderer.thumbnail.thumbnails)
      || (node && node.croppedSquareThumbnailRenderer && node.croppedSquareThumbnailRenderer.thumbnail && node.croppedSquareThumbnailRenderer.thumbnail.thumbnails)
      || (node && node.thumbnail && node.thumbnail.thumbnails)
      || (node && node.thumbnails);
    if (!Array.isArray(list) || !list.length) return '';
    var u = list[list.length - 1].url || list[0].url || '';
    if (u.indexOf('=w') >= 0) u = u.replace(/=w\d+-h\d+[^&]*/, '=w1200-h1200-l90-rj');
    else if (u.indexOf('=s') >= 0) u = u.replace(/=s\d+[^&]*/, '=s1200-l90-rj');
    return u;
  }

  function parseDurMs(str) {
    var m = /(\d+):(\d{2})(?::(\d{2}))?/.exec(String(str || ''));
    if (!m) return 0;
    if (m[3]) return (Number(m[1]) * 3600 + Number(m[2]) * 60 + Number(m[3])) * 1000;
    return (Number(m[1]) * 60 + Number(m[2])) * 1000;
  }

  function findBrowseId(nav) {
    return (nav && nav.browseEndpoint && nav.browseEndpoint.browseId) || '';
  }
  function findVideoId(nav) {
    return (nav && nav.watchEndpoint && nav.watchEndpoint.videoId) || '';
  }

  function cleanSubtitleArtist(sub) {
    if (!sub) return '';
    var parts = String(sub).split(/[•·]/);
    for (var i = 0; i < parts.length; i++) {
      var t = parts[i].trim();
      if (!t) continue;
      if (/^\d+:\d{2}(?::\d{2})?$/.test(t)) continue;
      if (/^(노래|동영상|앨범|싱글|EP|재생목록|아티스트|에피소드|팟캐스트|Song|Video|Album|Single|Playlist|Artist|Episode|Podcast)$/i.test(t)) continue;
      if (/(조회|재생|시청자|구독자|views|plays|listeners|subscribers)/i.test(t)) continue;
      return t;
    }
    return '';
  }

  function readDisk(k) {
    try {
      var raw = localStorage.getItem('prism_ytm_' + k);
      if (!raw) return null;
      var o = JSON.parse(raw);
      return o && o.v ? o.v : null;
    } catch (_) { return null; }
  }
  function writeDisk(k, v) {
    try { localStorage.setItem('prism_ytm_' + k, JSON.stringify({ t: Date.now(), v: v })); } catch (_) {}
  }

  // Parses musicTwoRowItemRenderer (Cards: Album / Playlist / Artist / Song)
  function parseTwoRow(r) {
    if (!r) return null;
    var title = textOf(r.title);
    var sub = textOf(r.subtitle);
    var art = bestThumb(r.thumbnailRenderer);
    var nav = r.navigationEndpoint;
    var browseId = findBrowseId(nav);
    var videoId = findVideoId(nav);
    var wpId = nav && nav.watchPlaylistEndpoint && nav.watchPlaylistEndpoint.playlistId;
    var pageType = (nav && nav.browseEndpoint && nav.browseEndpoint.browseEndpointContextSupportedConfigs
      && nav.browseEndpoint.browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig
      && nav.browseEndpoint.browseEndpointContextSupportedConfigs.browseEndpointContextMusicConfig.pageType) || '';

    if (videoId && !browseId) {
      return {
        kind: 'track',
        id: 'ytm:' + videoId,
        rawId: videoId,
        source: 'ytm',
        title: title,
        artist: cleanSubtitleArtist(sub) || sub.split('•')[0].trim() || 'YouTube Music',
        album: '',
        art: art,
        duration: 0
      };
    }
    if (browseId.indexOf('UC') === 0 || pageType === 'MUSIC_PAGE_TYPE_ARTIST') {
      return { kind: 'artist', id: 'ytm_artist:' + browseId, rawId: browseId, source: 'ytm', name: title, sub: sub, art: art };
    }
    if (browseId.indexOf('MPRE') === 0 || pageType === 'MUSIC_PAGE_TYPE_ALBUM') {
      return { kind: 'album', id: 'ytm_album:' + browseId, rawId: browseId, source: 'ytm', title: title, artist: cleanSubtitleArtist(sub) || sub, art: art };
    }
    if (browseId) {
      return { kind: 'playlist', id: 'ytm_pl:' + browseId, rawId: browseId, source: 'ytm', title: title, desc: sub, art: art };
    }
    if (wpId) {
      var bid2 = wpId.indexOf('VL') === 0 ? wpId : ('VL' + wpId);
      return { kind: 'playlist', id: 'ytm_pl:' + bid2, rawId: bid2, source: 'ytm', title: title, desc: sub, art: art };
    }
    return null;
  }

  // Parses musicResponsiveListItemRenderer (Track / Album / Artist / Playlist rows)
  function parseListItem(r, fallbackAlbum, fallbackArt, fallbackArtist) {
    if (!r) return null;
    var cols = r.flexColumns || [];
    var col0 = cols[0] && cols[0].musicResponsiveListItemFlexColumnRenderer && cols[0].musicResponsiveListItemFlexColumnRenderer.text;
    var col1 = cols[1] && cols[1].musicResponsiveListItemFlexColumnRenderer && cols[1].musicResponsiveListItemFlexColumnRenderer.text;
    var col2 = cols[2] && cols[2].musicResponsiveListItemFlexColumnRenderer && cols[2].musicResponsiveListItemFlexColumnRenderer.text;
    var fixed = r.fixedColumns && r.fixedColumns[0] && r.fixedColumns[0].musicResponsiveListItemFixedColumnRenderer && r.fixedColumns[0].musicResponsiveListItemFixedColumnRenderer.text;

    var title = textOf(col0);
    if (!title) return null;
    var runsAll = ((col1 && col1.runs) || []).concat((col2 && col2.runs) || []);
    var artist = '';
    var artistId = '';
    var album = fallbackAlbum || '';
    var albumId = '';
    var durStr = textOf(fixed) || textOf(col2);

    runsAll.forEach(function (run) {
      var t = (run.text || '').trim();
      if (!t || t === '•' || t === '·' || t === ',') return;
      var bid = findBrowseId(run.navigationEndpoint);
      if (bid.indexOf('UC') === 0 || bid.indexOf('MPLA') === 0) {
        if (!artistId) artistId = bid.indexOf('MPLA') === 0 ? bid.slice(4) : bid;
        artist = artist ? (artist + ', ' + t) : t;
      } else if (bid.indexOf('MPRE') === 0 && !albumId) {
        albumId = bid; album = t;
      } else if (/^\d+:\d{2}(?::\d{2})?$/.test(t)) {
        durStr = t;
      }
    });
    if (!artist) artist = cleanSubtitleArtist(textOf(col1)) || cleanSubtitleArtist(textOf(col2));

    var videoId = (r.playlistItemData && r.playlistItemData.videoId)
      || findVideoId(r.overlay && r.overlay.musicItemThumbnailOverlayRenderer && r.overlay.musicItemThumbnailOverlayRenderer.content
        && r.overlay.musicItemThumbnailOverlayRenderer.content.musicPlayButtonRenderer
        && r.overlay.musicItemThumbnailOverlayRenderer.content.musicPlayButtonRenderer.playNavigationEndpoint)
      || findVideoId(col0 && col0.runs && col0.runs[0] && col0.runs[0].navigationEndpoint)
      || findVideoId(r.navigationEndpoint)
      || (function () {
        var foundWe = findFirstKey(r.menu, 'watchEndpoint') || findFirstKey(cols, 'watchEndpoint');
        return (foundWe && foundWe.videoId) || '';
      })();

    var browseId = findBrowseId(r.navigationEndpoint)
      || findBrowseId(col0 && col0.runs && col0.runs[0] && col0.runs[0].navigationEndpoint)
      || findBrowseId(r.overlay && r.overlay.musicItemThumbnailOverlayRenderer && r.overlay.musicItemThumbnailOverlayRenderer.content
        && r.overlay.musicItemThumbnailOverlayRenderer.content.musicPlayButtonRenderer
        && r.overlay.musicItemThumbnailOverlayRenderer.content.musicPlayButtonRenderer.playNavigationEndpoint);
    var art = bestThumb(r.thumbnail) || fallbackArt || '';

    if (videoId) {
      return {
        kind: 'track',
        id: 'ytm:' + videoId,
        rawId: videoId,
        source: 'ytm',
        title: title,
        artist: artist || fallbackArtist || 'YouTube Music',
        artistId: artistId,
        album: album,
        albumId: albumId,
        art: art,
        duration: parseDurMs(durStr),
        codec: 'OPUS',
        bitrate: 256
      };
    }
    if (browseId.indexOf('UC') === 0 || browseId.indexOf('MPLA') === 0) {
      var aid = browseId.indexOf('MPLA') === 0 ? browseId.slice(4) : browseId;
      return { kind: 'artist', id: 'ytm_artist:' + aid, rawId: aid, source: 'ytm', name: title, sub: textOf(col1), art: art };
    }
    if (browseId.indexOf('MPRE') === 0) {
      return { kind: 'album', id: 'ytm_album:' + browseId, rawId: browseId, source: 'ytm', title: title, artist: artist || cleanSubtitleArtist(textOf(col1)) || textOf(col1), art: art };
    }
    if (browseId) {
      return { kind: 'playlist', id: 'ytm_pl:' + browseId, rawId: browseId, source: 'ytm', title: title, desc: textOf(col1), art: art };
    }
    return null;
  }

  function extractAnyItems(rootObj, limit) {
    var out = [];
    var seen = new Set();
    var max = limit || 50;
    function push(it) {
      if (!it || !it.id || seen.has(it.id) || out.length >= max) return;
      seen.add(it.id);
      out.push(it);
    }
    function walk(node) {
      if (!node || typeof node !== 'object' || out.length >= max) return;
      if (node.musicCardShelfRenderer) {
        var cs = node.musicCardShelfRenderer;
        push(parseTwoRow({ title: cs.title, subtitle: cs.subtitle, thumbnailRenderer: cs.thumbnail, navigationEndpoint: cs.title && cs.title.runs && cs.title.runs[0] && cs.title.runs[0].navigationEndpoint }));
        (cs.contents || []).forEach(function (c) {
          if (c.musicResponsiveListItemRenderer) push(parseListItem(c.musicResponsiveListItemRenderer));
        });
        return;
      }
      if (node.musicResponsiveListItemRenderer) { push(parseListItem(node.musicResponsiveListItemRenderer)); return; }
      if (node.musicTwoRowItemRenderer) { push(parseTwoRow(node.musicTwoRowItemRenderer)); return; }
      if (Array.isArray(node)) { node.forEach(walk); return; }
      Object.keys(node).forEach(function (k) {
        if (k !== 'responseContext' && k !== 'trackingParams' && k !== 'menu' && k !== 'overlay') walk(node[k]);
      });
    }
    walk(rootObj);
    return out;
  }

  function extractShelves(rootObj) {
    var shelves = [];
    function walk(node) {
      if (!node || typeof node !== 'object') return;
      if (node.musicCarouselShelfRenderer) {
        var sh = node.musicCarouselShelfRenderer;
        var title = textOf(sh.header && sh.header.musicCarouselShelfBasicHeaderRenderer && sh.header.musicCarouselShelfBasicHeaderRenderer.title);
        var items = [];
        (sh.contents || []).forEach(function (c) {
          var it = c.musicTwoRowItemRenderer ? parseTwoRow(c.musicTwoRowItemRenderer)
            : (c.musicResponsiveListItemRenderer ? parseListItem(c.musicResponsiveListItemRenderer) : null);
          if (it) items.push(it);
        });
        if (items.length) shelves.push({ title: title || '추천', items: items });
        return;
      }
      if (node.musicCardShelfRenderer) {
        var cs = node.musicCardShelfRenderer;
        var cItems = [];
        var topIt = parseTwoRow({ title: cs.title, subtitle: cs.subtitle, thumbnailRenderer: cs.thumbnail, navigationEndpoint: cs.title && cs.title.runs && cs.title.runs[0] && cs.title.runs[0].navigationEndpoint });
        if (topIt) cItems.push(topIt);
        (cs.contents || []).forEach(function (c) {
          var it = c.musicResponsiveListItemRenderer ? parseListItem(c.musicResponsiveListItemRenderer) : null;
          if (it) cItems.push(it);
        });
        if (cItems.length) shelves.push({ title: '상위 검색 결과', items: cItems });
        return;
      }
      if (node.musicShelfRenderer) {
        var ms = node.musicShelfRenderer;
        var mTitle = textOf(ms.title);
        var mItems = [];
        (ms.contents || []).forEach(function (c) {
          var it = c.musicResponsiveListItemRenderer ? parseListItem(c.musicResponsiveListItemRenderer) : null;
          if (it) mItems.push(it);
        });
        if (mItems.length) shelves.push({ title: mTitle || '목록', items: mItems });
        return;
      }
      if (node.gridRenderer) {
        var gr = node.gridRenderer;
        var gTitle = textOf(gr.header && gr.header.gridHeaderRenderer && gr.header.gridHeaderRenderer.title);
        var gItems = [];
        (gr.items || []).forEach(function (c) {
          var it = c.musicTwoRowItemRenderer ? parseTwoRow(c.musicTwoRowItemRenderer) : null;
          if (it) gItems.push(it);
        });
        if (gItems.length) shelves.push({ title: gTitle || '보관함', items: gItems });
        return;
      }
      if (Array.isArray(node)) { node.forEach(walk); return; }
      Object.keys(node).forEach(function (k) {
        if (k !== 'responseContext' && k !== 'trackingParams') walk(node[k]);
      });
    }
    walk(rootObj);
    return shelves;
  }

  function getCachedHome() { return readDisk('home'); }

  function findContinuationToken(node) {
    if (!node || typeof node !== 'object') return '';
    if (node.nextContinuationData && node.nextContinuationData.continuation) return node.nextContinuationData.continuation;
    if (node.continuationCommand && node.continuationCommand.token) return node.continuationCommand.token;
    if (Array.isArray(node)) {
      for (var i = 0; i < node.length; i++) {
        var c = findContinuationToken(node[i]);
        if (c) return c;
      }
      return '';
    }
    var ks = Object.keys(node);
    for (var j = 0; j < ks.length; j++) {
      if (ks[j] === 'header' || ks[j] === 'menu' || ks[j] === 'responseContext') continue;
      var c2 = findContinuationToken(node[ks[j]]);
      if (c2) return c2;
    }
    return '';
  }

  function fetchAllBrowsePages(browseId, cacheKey, maxPages, maxItems, filterKind) {
    var out = [];
    var seen = new Set();
    var seenCont = new Set();
    function collect(doc) {
      var before = out.length;
      if (!doc) return 0;
      extractShelves(doc).forEach(function (s) {
        s.items.forEach(function (it) {
          if (it && it.id && (!filterKind || it.kind === filterKind) && !seen.has(it.id) && out.length < maxItems) {
            seen.add(it.id); out.push(it);
          }
        });
      });
      if (out.length === before) {
        extractAnyItems(doc, maxItems).forEach(function (it) {
          if (it && it.id && (!filterKind || it.kind === filterKind) && !seen.has(it.id) && out.length < maxItems) {
            seen.add(it.id); out.push(it);
          }
        });
      }
      return out.length - before;
    }
    function step(doc, pageIdx) {
      var cont = doc ? findContinuationToken(doc) : '';
      if (!cont || pageIdx >= maxPages || out.length >= maxItems || seenCont.has(cont)) return Promise.resolve(out);
      seenCont.add(cont);
      return post('browse', {}, cacheKey + '_p' + (pageIdx + 1), cont).then(function (cj) {
        var added = collect(cj);
        if (added <= 0) return out;
        return step(cj, pageIdx + 1);
      }).catch(function () { return out; });
    }
    return post('browse', { browseId: browseId }, cacheKey).then(function (j) {
      collect(j);
      return step(j, 0);
    }).catch(function () { return null; });
  }

  function mergeShelves(dst, add) {
    var byTitle = new Map();
    dst.forEach(function (s) { byTitle.set(s.title, s); });
    (add || []).forEach(function (s) {
      if (!s || !s.items || !s.items.length) return;
      var ex = byTitle.get(s.title);
      if (!ex) {
        var copy = { title: s.title, items: s.items.slice() };
        dst.push(copy);
        byTitle.set(s.title, copy);
      } else {
        var seen = new Set(ex.items.map(function (it) { return it.id; }));
        s.items.forEach(function (it) { if (it && !seen.has(it.id)) { seen.add(it.id); ex.items.push(it); } });
      }
    });
  }

  function getHome() {
    var key = signedIn ? 'home_auth' : 'home_guest';
    var cachedDisk = readDisk('home');
    return post('browse', { browseId: 'FEmusic_home' }, key).then(function (j) {
      var shelves = [];
      mergeShelves(shelves, extractShelves(j));
      var cont = findContinuationToken(j);
      var contP = cont && shelves.length < 8
        ? post('browse', {}, key + '_c1', cont).then(function (cj) { mergeShelves(shelves, extractShelves(cj)); }).catch(function () {})
        : Promise.resolve();
      return contP.then(function () {
        if (shelves.length < 3) {
          return post('browse', { browseId: 'FEmusic_explore' }, 'explore').then(function (ej) {
            mergeShelves(shelves, extractShelves(ej));
          }).catch(function () {});
        }
      }).then(function () {
        if (!shelves.length) {
          return post('browse', { browseId: 'FEmusic_charts' }, 'charts').then(function (chj) {
            mergeShelves(shelves, extractShelves(chj));
          }).catch(function () {});
        }
      }).then(function () {
        if (shelves.length) {
          var out = { shelves: shelves };
          writeDisk('home', out);
          return out;
        }
        if (cachedDisk && cachedDisk.shelves && cachedDisk.shelves.length) {
          return { shelves: cachedDisk.shelves, stale: true };
        }
        if (signedIn) return { shelves: [], authError: true };
        return search('인기 K-Pop 히트').then(function (sr) {
          var fb = [];
          if (sr.tracks && sr.tracks.length) fb.push({ title: '인기 추천 곡', items: sr.tracks.slice(0, 12) });
          if (sr.albums && sr.albums.length) fb.push({ title: '추천 앨범', items: sr.albums.slice(0, 10) });
          if (sr.playlists && sr.playlists.length) fb.push({ title: '추천 플레이리스트', items: sr.playlists.slice(0, 10) });
          return { shelves: fb };
        });
      });
    });
  }

  function getExplore() {
    return post('browse', { browseId: 'FEmusic_explore' }, 'explore').then(function (j) {
      var shelves = extractShelves(j);
      if (shelves.length) return { shelves: shelves };
      return Promise.all([
        search('최신 인기 차트 Top 100').catch(function () { return null; }),
        search('인기 신규 앨범').catch(function () { return null; })
      ]).then(function (res) {
        var fb = [];
        if (res[0] && res[0].tracks && res[0].tracks.length) fb.push({ title: '인기 차트 & 추천 곡', items: res[0].tracks.slice(0, 12) });
        if (res[1] && res[1].albums && res[1].albums.length) fb.push({ title: '새 앨범 및 싱글', items: res[1].albums.slice(0, 12) });
        if (res[0] && res[0].playlists && res[0].playlists.length) fb.push({ title: '인기 플레이리스트', items: res[0].playlists.slice(0, 10) });
        return { shelves: fb };
      });
    });
  }

  function getLibrary() {
    var cachedLib = readDisk('library');
    return Promise.all([
      fetchAllBrowsePages('FEmusic_liked_videos', 'lib_liked', 20, 2000, 'track'),
      fetchAllBrowsePages('FEmusic_liked_playlists', 'lib_pl', 8, 400, 'playlist'),
      fetchAllBrowsePages('FEmusic_liked_albums', 'lib_al', 8, 400, 'album'),
      fetchAllBrowsePages('FEmusic_history', 'lib_hist', 4, 400, 'track'),
      fetchAllBrowsePages('FEmusic_library_corpus_artists', 'lib_ar', 6, 400, 'artist')
        .then(function (a) { return (a && a.length) ? a : fetchAllBrowsePages('FEmusic_library_corpus_track_artists', 'lib_ar2', 6, 400, 'artist'); })
    ]).then(function (r) {
      var liked = r[0] || [];
      var playlists = r[1] || [];
      var albums = r[2] || [];
      var history = r[3] || [];
      var artists = r[4] || [];
      if (!artists.length) {
        var seenAr = new Set();
        liked.concat(history).forEach(function (t) {
          if (t.artistId && t.artist && !seenAr.has(t.artistId)) {
            seenAr.add(t.artistId);
            artists.push({ kind: 'artist', id: 'ytm_artist:' + t.artistId, rawId: t.artistId, source: 'ytm', name: t.artist, sub: '아티스트', art: t.art });
          }
        });
      }
      if (!r[0] && !r[1] && !r[2] && !r[3] && !r[4] && cachedLib) return cachedLib;
      var out = {
        liked: liked,
        playlists: playlists,
        albums: albums,
        history: history,
        artists: artists
      };
      if (liked.length || playlists.length || albums.length || history.length || artists.length) {
        writeDisk('library', out);
      }
      return out;
    });
  }

  function search(query) {
    var q = String(query || '').trim();
    if (!q) return Promise.resolve({ tracks: [], albums: [], artists: [], playlists: [] });
    return Promise.all([
      post('search', { query: q }).catch(function () { return null; }),
      post('search', { query: q, params: 'EgWKAQIIAWoMEAMQBBAJEAoQBRAV' }).catch(function () { return null; })
    ]).then(function (rs) {
      var res = { tracks: [], albums: [], artists: [], playlists: [] };
      var seen = new Set();
      var add = function (it) {
        if (!it || !it.id || seen.has(it.id)) return;
        seen.add(it.id);
        if (it.kind === 'track') res.tracks.push(it);
        else if (it.kind === 'album') res.albums.push(it);
        else if (it.kind === 'artist') res.artists.push(it);
        else if (it.kind === 'playlist') res.playlists.push(it);
      };
      if (rs[1]) extractAnyItems(rs[1], 24).forEach(add);
      if (rs[0]) extractAnyItems(rs[0], 45).forEach(add);
      return res;
    });
  }

  function getSearchSuggestions(query) {
    var q = String(query || '').trim();
    if (!q) return Promise.resolve([]);
    return post('music/get_search_suggestions', { input: q }).then(function (j) {
      var out = [];
      var seen = new Set();
      var addText = function (txt) {
        var t = String(txt || '').trim();
        if (t && !seen.has(t.toLowerCase())) { seen.add(t.toLowerCase()); out.push(t); }
      };
      findAllKey(j, 'searchSuggestionRenderer').forEach(function (r) {
        addText(textOf(r.suggestion) || (r.navigationEndpoint && r.navigationEndpoint.searchEndpoint && r.navigationEndpoint.searchEndpoint.query));
      });
      findAllKey(j, 'historySuggestionRenderer').forEach(function (r) {
        addText(textOf(r.suggestion) || (r.navigationEndpoint && r.navigationEndpoint.searchEndpoint && r.navigationEndpoint.searchEndpoint.query));
      });
      return out.slice(0, 8);
    }).catch(function () { return []; });
  }

  function stripYtmPrefix(id) {
    return String(id || '').replace(/^ytm_(pl|album|artist):/, '').trim();
  }

  function extractCollectionHeader(j) {
    if (!j || typeof j !== 'object') return null;
    var ed = (j.header && j.header.musicEditablePlaylistDetailHeaderRenderer) || findFirstKey(j, 'musicEditablePlaylistDetailHeaderRenderer');
    if (ed && ed.header) {
      return ed.header.musicResponsiveHeaderRenderer || ed.header.musicDetailHeaderRenderer || ed.header;
    }
    if (j.header) {
      if (j.header.musicResponsiveHeaderRenderer) return j.header.musicResponsiveHeaderRenderer;
      if (j.header.musicDetailHeaderRenderer) return j.header.musicDetailHeaderRenderer;
    }
    return findFirstKey(j, 'musicResponsiveHeaderRenderer') || findFirstKey(j, 'musicDetailHeaderRenderer');
  }

  /** onPage (optional) gets the same object each time more songs of it have loaded. */
  function getAlbumOrPlaylist(browseId, fallbackMeta, onPage) {
    var raw = stripYtmPrefix(browseId);
    if (!raw) return Promise.resolve(null);
    if (raw === 'LM') raw = 'VLLM';
    var bid = raw.indexOf('VL') === 0 || raw.indexOf('MPRE') === 0 || raw.indexOf('FE') === 0
      ? raw : ('VL' + raw);
    var parseDoc = function (j) {
      var hdr = extractCollectionHeader(j);
      var fbTitle = (fallbackMeta && (fallbackMeta.title || fallbackMeta.name)) || '';
      var fbArt = (fallbackMeta && fallbackMeta.art) || '';
      var title = textOf(hdr && hdr.title) || fbTitle || '앨범 / 플레이리스트';
      var sub = textOf(hdr && (hdr.subtitle || hdr.straplineTextOne));
      var albumArtist = cleanSubtitleArtist(textOf(hdr && hdr.straplineTextOne)) || cleanSubtitleArtist(sub);
      var art = bestThumb(hdr && hdr.thumbnail) || fbArt;
      var tracks = [];
      var seenIds = new Set();
      var addRows = function (rootNode) {
        findAllKey(rootNode, 'musicResponsiveListItemRenderer').forEach(function (r) {
          var t = parseListItem(r, title, art, albumArtist);
          if (t && t.kind === 'track' && !seenIds.has(t.id)) { seenIds.add(t.id); tracks.push(t); }
        });
      };
      addRows(j);
      return { hdr: hdr, title: title, sub: sub, desc: textOf(hdr && hdr.description), art: art, tracks: tracks, addRows: addRows, j: j };
    };

    function followDetailConts(parsed, firstDoc, cachePrefix) {
      var seenCont = new Set();
      function nextStep(doc, pageIdx) {
        var cont = doc ? findContinuationToken(doc) : '';
        if (!cont || pageIdx >= 25 || parsed.tracks.length >= 2500 || seenCont.has(cont)) return Promise.resolve(parsed);
        seenCont.add(cont);
        if (onPage) onPage(describe(parsed));
        var before = parsed.tracks.length;
        return post('browse', {}, cachePrefix + '_c' + (pageIdx + 1), cont).then(function (cj) {
          parsed.addRows(cj);
          if (parsed.tracks.length <= before) return parsed;
          return nextStep(cj, pageIdx + 1);
        }).catch(function () { return parsed; });
      }
      return nextStep(firstDoc, 0);
    }

    return post('browse', { browseId: bid }, 'col_' + bid).then(function (j) {
      var parsed = parseDoc(j);
      if (parsed.tracks.length === 0 && bid === 'VLLM') {
        return post('browse', { browseId: 'FEmusic_liked_videos' }, 'lib_liked').then(function (lj) {
          var p2 = parseDoc(lj);
          if (p2.tracks.length > 0) {
            if (!textOf(p2.hdr && p2.hdr.title)) {
              p2.title = textOf(parsed.hdr && parsed.hdr.title) || (fallbackMeta && (fallbackMeta.title || fallbackMeta.name)) || '좋아요 표시한 음악';
            }
            return followDetailConts(p2, lj, 'lib_liked');
          }
          return parsed;
        }).catch(function () { return parsed; });
      }
      return followDetailConts(parsed, j, 'col_' + bid);
    }).then(function (parsed) {
      if (!parsed.tracks.length && !parsed.hdr) cache.delete('col_' + bid);
      return describe(parsed);
    });

    function describe(parsed) {
      return {
        id: (bid.indexOf('MPRE') === 0 ? 'ytm_album:' : 'ytm_pl:') + bid,
        rawId: bid,
        source: 'ytm',
        title: parsed.title,
        artist: parsed.sub,
        desc: parsed.desc,
        art: parsed.art || (parsed.tracks[0] && parsed.tracks[0].art) || '',
        tracks: parsed.tracks
      };
    }
  }

  // Full Artist Detail (Songs, Albums, Singles, Videos — 1:1 Spotify parity!)
  function getArtist(browseId) {
    var raw = stripYtmPrefix(browseId);
    if (!raw) return Promise.resolve(null);
    return post('browse', { browseId: raw }, 'artist_' + raw).then(function (j) {
      var hdr = j.header && (j.header.musicImmersiveHeaderRenderer || j.header.musicVisualHeaderRenderer);
      var name = textOf(hdr && hdr.title) || '아티스트';
      var art = bestThumb(hdr && hdr.thumbnail);
      var desc = textOf(hdr && hdr.description);
      var shelves = extractShelves(j);
      var topTracks = [], albums = [], singles = [], videos = [];
      shelves.forEach(function (sh) {
        var t = (sh.title || '').toLowerCase();
        sh.items.forEach(function (it) {
          if (it.kind === 'track') {
            if (t.indexOf('동영상') >= 0 || t.indexOf('video') >= 0) videos.push(it);
            else topTracks.push(it);
          } else if (it.kind === 'album') {
            if (t.indexOf('싱글') >= 0 || t.indexOf('single') >= 0) singles.push(it);
            else albums.push(it);
          }
        });
      });
      // B1A2: subscribe button of the artist / channel header
      var sub = hdr && hdr.subscriptionButton && hdr.subscriptionButton.subscribeButtonRenderer;
      return {
        id: 'ytm_artist:' + raw,
        rawId: raw,
        source: 'ytm',
        name: name,
        desc: desc,
        channelId: (sub && sub.channelId) || (raw.indexOf('UC') === 0 ? raw : ''),
        subscribed: !!(sub && sub.subscribed),
        subscriberText: sub ? (textOf(sub.subscriberCountText) || textOf(sub.shortSubscriberCountText)) : '',
        art: art,
        topTracks: topTracks,
        albums: albums,
        singles: singles,
        videos: videos
      };
    });
  }

  function getOfficialRecap() {
    var out = {
      fromOfficial: false,
      signedIn: signedIn,
      headline: 'YouTube Music 공식 리캡',
      periodLabel: '전체 기간',
      statSummary: '',
      playlists: [],
      topArtists: [],
      topAlbums: [],
      topTracks: [],
      shelves: []
    };
    if (!signedIn) return Promise.resolve(out);

    var pushUniq = function (arr, it) {
      if (!it || !it.id) return;
      if (!arr.some(function (x) { return x.id === it.id; })) arr.push(it);
    };

    return post('browse', { browseId: 'FEmusic_listening_review' }, 'recap_review').then(function (j) {
      var hdr = j && j.header && (j.header.musicHeaderRenderer || j.header.musicVisualHeaderRenderer || findFirstKey(j, 'musicResponsiveHeaderRenderer'));
      var hTitle = textOf(hdr && hdr.title);
      if (hTitle) out.headline = hTitle;
      var shelves = extractShelves(j);
      out.shelves = shelves;
      shelves.forEach(function (sh) {
        var k = String(sh.title || '').toLowerCase();
        (sh.items || []).forEach(function (it) {
          if (it.kind === 'playlist') pushUniq(out.playlists, it);
          else if (it.kind === 'artist' || k.indexOf('artist') >= 0 || k.indexOf('아티스트') >= 0) pushUniq(out.topArtists, it);
          else if (it.kind === 'album' || k.indexOf('album') >= 0 || k.indexOf('앨범') >= 0) pushUniq(out.topAlbums, it);
          else if (it.kind === 'track') pushUniq(out.topTracks, it);
        });
      });
      if (!out.shelves.length) {
        extractAnyItems(j, 40).forEach(function (it) {
          if (it.kind === 'playlist') pushUniq(out.playlists, it);
          else if (it.kind === 'artist') pushUniq(out.topArtists, it);
          else if (it.kind === 'album') pushUniq(out.topAlbums, it);
          else if (it.kind === 'track') pushUniq(out.topTracks, it);
        });
      }
      if (out.topTracks.length || out.topArtists.length || out.playlists.length) out.fromOfficial = true;
    }).catch(function () {}).then(function () {
      // Stage 2: Official Recap playlists in FEmusic_liked_playlists
      return post('browse', { browseId: 'FEmusic_liked_playlists' }, 'lib_pl').then(function (plJ) {
        var allPls = [];
        extractShelves(plJ).forEach(function (s) { s.items.forEach(function (it) { if (it.kind === 'playlist') allPls.push(it); }); });
        allPls.forEach(function (pl) {
          var tl = String(pl.title || '').toLowerCase();
          if (tl.indexOf('recap') >= 0 || tl.indexOf('리캡') >= 0) pushUniq(out.playlists, pl);
        });
        if (!out.topTracks.length && out.playlists.length) {
          var firstPl = out.playlists[0];
          return getAlbumOrPlaylist(firstPl.rawId || firstPl.id).then(function (col) {
            if (col && col.tracks && col.tracks.length) {
              col.tracks.forEach(function (tr) { pushUniq(out.topTracks, tr); });
              out.fromOfficial = true;
              if (firstPl.title) out.headline = firstPl.title;
            }
          }).catch(function () {});
        }
      }).catch(function () {});
    }).then(function () {
      // Stage 3: Fallback to official server-side YouTube Music History
      if (out.topTracks.length) return;
      return post('browse', { browseId: 'FEmusic_history' }, 'lib_hist').then(function (hj) {
        var hist = extractAnyItems(hj, 40).filter(function (x) { return x.kind === 'track'; });
        hist.forEach(function (tr) { pushUniq(out.topTracks, tr); });
        if (out.topTracks.length) {
          out.fromOfficial = true;
          out.headline = 'YouTube Music 공식 감상 기록';
        }
      }).catch(function () {});
    }).then(function () {
      // Synthesize topArtists from topTracks if artist shelf wasn't provided
      if (!out.topArtists.length && out.topTracks.length) {
        out.topTracks.forEach(function (tr) {
          if (out.topArtists.length >= 10) return;
          if (!tr.artist || tr.artist === 'YouTube Music') return;
          if (!out.topArtists.some(function (a) { return a.name.toLowerCase() === tr.artist.toLowerCase(); })) {
            out.topArtists.push({
              kind: 'artist',
              id: tr.artistId ? ('ytm_artist:' + tr.artistId) : ('ytm_artist_name:' + tr.artist),
              rawId: tr.artistId || '',
              source: 'ytm',
              name: tr.artist,
              sub: 'YouTube Music',
              art: tr.art || ''
            });
          }
        });
      }
      if (out.fromOfficial) {
        out.statSummary = (out.topTracks.length || out.playlists.length) + (out.topTracks.length ? '곡' : '개 플레이리스트') + ' · 공식 YouTube Music';
      }
      return out;
    });
  }

  /** B1A2: subscribe to / unsubscribe from an artist or channel on the signed-in account. */
  function subscribe(channelId, on) {
    if (!channelId || !signedIn) return Promise.resolve(false);
    return post(on ? 'subscription/subscribe' : 'subscription/unsubscribe', { channelIds: [channelId] })
      .then(function () { cache.clear(); return true; })
      .catch(function () { return false; });
  }

  function likeTrack(videoId, like) {
    if (!videoId || !signedIn) return Promise.resolve(false);
    return post(like ? 'like/like' : 'like/removelike', { target: { videoId: videoId } })
      .then(function () { cache.clear(); return true; })
      .catch(function () { return false; });
  }

  function getAccountInfo() {
    if (!signedIn) return Promise.resolve(null);
    return post('account/account_menu', {}, 'account_menu').then(function (j) {
      var hdr = findFirstKey(j, 'activeAccountHeaderRenderer');
      var name = textOf(hdr && hdr.accountName);
      var handle = textOf(hdr && hdr.channelHandle);
      var thumbs = hdr && hdr.accountPhoto && hdr.accountPhoto.thumbnails;
      var avatar = Array.isArray(thumbs) && thumbs.length ? (thumbs[thumbs.length - 1].url || thumbs[0].url || '') : '';
      return name ? { name: name, handle: handle, avatar: avatar } : null;
    }).catch(function () { return null; });
  }

  function findFirstKey(obj, key) {
    if (!obj || typeof obj !== 'object') return null;
    if (obj[key]) return obj[key];
    if (Array.isArray(obj)) {
      for (var i = 0; i < obj.length; i++) {
        var f = findFirstKey(obj[i], key);
        if (f) return f;
      }
      return null;
    }
    var ks = Object.keys(obj);
    for (var j = 0; j < ks.length; j++) {
      var f2 = findFirstKey(obj[ks[j]], key);
      if (f2) return f2;
    }
    return null;
  }

  function findAllKey(obj, key, out) {
    out = out || [];
    if (!obj || typeof obj !== 'object') return out;
    if (obj[key]) out.push(obj[key]);
    if (Array.isArray(obj)) { obj.forEach(function (x) { findAllKey(x, key, out); }); return out; }
    Object.keys(obj).forEach(function (k) { findAllKey(obj[k], key, out); });
    return out;
  }

  // ---- Playback via Hidden Official HTML5 WebView2 ----
  function playTrack(track, startSec) {
    if (!track || !track.rawId) return;
    gen++;
    wantPlaying = true;
    everStartedGen = -1;
    loadStampMs = Date.now();
    var vol = (window.Bridge && window.Bridge.prefs && typeof window.Bridge.prefs.volume === 'number')
      ? window.Bridge.prefs.volume : 0.85;
    window.Bridge.invoke('ytm.play', {
      videoId: track.rawId,
      gen: gen,
      seekSec: Math.max(0, Number(startSec || 0)),
      adBlock: window.Bridge.prefs.ytmAdBlock !== false,
      volume: vol
    }).catch(function () {});
  }

  function pause()  { wantPlaying = false; window.Bridge.invoke('ytm.cmd', { cmd: 'pause', arg: 0 }).catch(function () {}); }
  function resume() { wantPlaying = true; window.Bridge.invoke('ytm.cmd', { cmd: 'play', arg: 0 }).catch(function () {}); }
  function stop()   { wantPlaying = false; gen++; window.Bridge.invoke('ytm.cmd', { cmd: 'stop', arg: 0 }).catch(function () {}); }
  function seek(ms) { window.Bridge.invoke('ytm.cmd', { cmd: 'seek', arg: ms }).catch(function () {}); }
  function setVolume(v) { window.Bridge.invoke('ytm.cmd', { cmd: 'vol', arg: v }).catch(function () {}); }
  function skipAd() { window.Bridge.invoke('ytm.cmd', { cmd: 'skipAd', arg: 0 }).catch(function () {}); }
  function setAdBlock(on) { window.Bridge.invoke('ytm.cmd', { cmd: 'adblock', arg: on ? 1 : 0 }).catch(function () {}); }

  window.YouTubeMusic = {
    init: init,
    subscribe: subscribe,
    login: login,
    logout: logout,
    isSignedIn: function () { return signedIn; },
    getHome: getHome,
    getCachedHome: getCachedHome,
    getExplore: getExplore,
    getLibrary: getLibrary,
    search: search,
    getSearchSuggestions: getSearchSuggestions,
    getAlbumOrPlaylist: getAlbumOrPlaylist,
    getArtist: getArtist,
    getOfficialRecap: getOfficialRecap,
    likeTrack: likeTrack,
    getAccountInfo: getAccountInfo,
    playTrack: playTrack,
    pause: pause,
    resume: resume,
    stop: stop,
    seek: seek,
    setVolume: setVolume,
    skipAd: skipAd,
    setAdBlock: setAdBlock,
    clearCache: function () { cache.clear(); }
  };
})();

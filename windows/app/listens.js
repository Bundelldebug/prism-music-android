/* ==========================================================================
   Prism PC ListenBrainz (listens.js) — B1E2
   Sends the songs heard to the listener's own ListenBrainz account, only after
   they entered its token. A song counts once half of it or four minutes were
   heard; songs under 30 seconds or without an artist are left out. What cannot
   be sent now waits in 'listens_waiting'. The token stays in the host. Same
   rules as Listens.java on Android.
   ========================================================================== */
(function () {
  'use strict';

  var STEP = 5000, MAX_WAITING = 1000, PER_REQUEST = 100;
  var song = null, heard = 0, startedAt = 0, timer = 0;
  var waiting = [], ready = null, sending = false, refused = false;

  function on() { return !!window.Bridge.prefs.listenbrainzUser; }
  function needed(length) { return Math.min(length / 2, 240000); }

  function load() {
    if (!ready) ready = window.Bridge.invoke('store.read', { name: 'listens_waiting', fallback: '[]' }).then(function (raw) {
      var kept = JSON.parse(raw || '[]');
      if (Array.isArray(kept)) waiting = kept.concat(waiting);
    }).catch(function () {});
    return ready;
  }

  function save() {
    return window.Bridge.invoke('store.write', { name: 'listens_waiting', data: JSON.stringify(waiting) }).catch(function () {});
  }

  /** A song began. */
  function started(track) {
    song = null;
    clearInterval(timer);
    if (!on() || !(track.duration >= 30000) || !window.LocalMusic.knownArtist(track.artist)) return;
    song = track;
    heard = 0;
    startedAt = Math.floor(Date.now() / 1000);
    post('playing_now', [listen(track, 0)]).catch(function () {});
    timer = setInterval(check, STEP);
  }

  /** Adds up the time really heard: pauses do not count. */
  function check() {
    var P = window.Player, now = P.currentTrack;
    if (!song || !now || now.id !== song.id) { clearInterval(timer); song = null; return; }
    if (!P.isPlaying) return;
    heard += STEP;
    if (heard < needed(song.duration)) return;
    var done = listen(song, startedAt);
    clearInterval(timer);
    song = null;
    load().then(function () {
      waiting.push(done);
      if (waiting.length > MAX_WAITING) waiting = waiting.slice(-MAX_WAITING);
      return save();
    }).then(send);
  }

  function listen(track, at) {
    var more = { media_player: 'Prism', submission_client: 'Prism', submission_client_version: window.Bridge.info.version || '9.5', duration_ms: Math.round(track.duration) };
    var service = { spotify: 'spotify.com', ytm: 'music.youtube.com', tidal: 'tidal.com' }[track.source];
    if (service) more.music_service = service;
    var meta = { artist_name: window.LocalMusic.knownArtist(track.artist), track_name: track.title, additional_info: more };
    if (track.album) meta.release_name = track.album;
    var out = { track_metadata: meta };
    if (at) out.listened_at = at;
    return out;
  }

  function post(type, list) {
    return window.Bridge.invoke('listens.send', { body: JSON.stringify({ listen_type: type, payload: list }) });
  }

  /** Oldest first; stops at the first failure and goes on with the next song heard. */
  function send() {
    if (sending || !waiting.length || !on()) return Promise.resolve();
    sending = true;
    var part = waiting.slice(0, PER_REQUEST);
    return post(part.length === 1 ? 'single' : 'import', part).then(function (r) {
      sending = false;
      if (r.status === 401) { refused = true; return; }
      if (r.status !== 200 && r.status !== 400) return;   // 400: this part will never be taken
      waiting = waiting.slice(part.length);
      return save().then(send);
    }).catch(function () { sending = false; });
  }

  /** The account name, '' when the token is not valid; rejects when ListenBrainz cannot be reached. */
  function connect(token) {
    return window.Bridge.invoke('listens.connect', { token: token }).then(function (r) {
      if (r.status === 400 || r.status === 401) return '';
      if (r.status !== 200) throw new Error('HTTP ' + r.status);
      var o = JSON.parse(r.body || '{}');
      if (!o.valid || !o.user_name) return '';
      window.Bridge.prefs.listenbrainzUser = o.user_name;
      window.Bridge.savePrefs();
      refused = false;
      load().then(send);
      return o.user_name;
    });
  }

  /** Also forgets what still waited: it belonged to that account. */
  function disconnect() {
    song = null;
    waiting = [];
    refused = false;
    window.Bridge.prefs.listenbrainzUser = '';
    window.Bridge.savePrefs();
    return Promise.all([save(), window.Bridge.invoke('listens.forget')]);
  }

  window.Listens = {
    started: started, connect: connect, disconnect: disconnect, send: send, load: load,
    get waiting() { return waiting.length; },
    get refused() { return refused; }
  };
})();

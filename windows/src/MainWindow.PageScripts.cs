namespace PrismPC
{
    /// <summary>Scripts and pages that run inside the hidden players. __PRISM_...__ marks are filled in by the host.</summary>
    public sealed partial class MainWindow
    {
        // Spotify Web Playback SDK page
        const string SPOTIFY_SDK_HTML =
            "<!doctype html><html><head><meta charset='utf-8'><title>프리즘</title>"
            + "<script>\n"
            + "var __N = '__PRISM_SPOTIFY_NONCE__';\n"
            + "function __post(o){ try{ o.nonce=__N; window.chrome.webview.postMessage(JSON.stringify(o)); }catch(e){} }\n"
            + "function __pickBestImg(imgs){ if(!imgs||!imgs.length) return ''; var b=imgs[0]; for(var i=1;i<imgs.length;i++){ if((imgs[i].width||0)>(b.width||0)) b=imgs[i]; } return (b&&b.url)||''; }\n"
            + "function __bindMsHandlers(){\n"
            + "  if(!('mediaSession' in navigator)) return;\n"
            + "  var post = function(cmd, arg){ __post({type:'mediaKey', cmd:cmd, arg:arg||0}); };\n"
            + "  try{ navigator.mediaSession.setActionHandler('play', function(){ post('play'); }); }catch(e){}\n"
            + "  try{ navigator.mediaSession.setActionHandler('pause', function(){ post('pause'); }); }catch(e){}\n"
            + "  try{ navigator.mediaSession.setActionHandler('nexttrack', function(){ post('next'); }); }catch(e){}\n"
            + "  try{ navigator.mediaSession.setActionHandler('previoustrack', function(){ post('prev'); }); }catch(e){}\n"
            + "  try{ navigator.mediaSession.setActionHandler('seekto', function(d){ if(d&&typeof d.seekTime==='number') post('seek', d.seekTime*1000); }); }catch(e){}\n"
            + "}\n"
            + "window.__setMeta = function(m){\n"
            + "  if(!('mediaSession' in navigator)) return;\n"
            + "  if(!m||!m.hasTrack){ try{ navigator.mediaSession.metadata=null; navigator.mediaSession.playbackState='none'; }catch(e){} return; }\n"
            + "  try{\n"
            + "    var artUrl = m.art || 'https://prism.local/assets/icon.png';\n"
            + "    navigator.mediaSession.metadata = new MediaMetadata({\n"
            + "      title: m.title || '프리즘', artist: m.artist || '', album: m.album || '',\n"
            + "      artwork: [{ src: artUrl, sizes: '640x640' }]\n"
            + "    });\n"
            + "    navigator.mediaSession.playbackState = m.playing ? 'playing' : 'paused';\n"
            + "    __bindMsHandlers();\n"
            + "  }catch(e){}\n"
            + "};\n"
            + "window.__setTimeline = function(pos, dur){\n"
            + "  if(!('mediaSession' in navigator)||!(dur>0)) return;\n"
            + "  try{ navigator.mediaSession.setPositionState({ duration: dur, playbackRate: 1, position: Math.max(0, Math.min(dur, pos||0)) }); }catch(e){}\n"
            + "};\n"
            + "window.onSpotifyWebPlaybackSDKReady = function() {\n"
            + "  var tokenCbs = [];\n"
            + "  window.__resolveToken = function(t){ var arr=tokenCbs.splice(0,tokenCbs.length); arr.forEach(function(f){ try{ f(t||''); }catch(e){} }); };\n"
            + "  var p = new Spotify.Player({ name: '__PRISM_DEVICE_NAME__', volume: 1.0,\n"
            + "    getOAuthToken: function(cb){ tokenCbs.push(cb); __post({type:'needToken'}); } });\n"
            + "  window.__sp = p;\n"
            + "  p.addListener('ready', function(e){ try{ if(p.activateElement) p.activateElement(); }catch(_){} __post({type:'ready', deviceId:e.device_id}); });\n"
            + "  p.addListener('not_ready', function(e){ __post({type:'notReady', deviceId:e.device_id}); setTimeout(function(){ try{ if(window.__sp===p) p.connect(); }catch(_){} }, 2500); });\n"
            + "  ['initialization_error','authentication_error','account_error','playback_error'].forEach(function(ev){\n"
            + "    p.addListener(ev, function(e){ __post({type:'error', message:ev+': '+(e&&e.message||'') }); });\n"
            + "  });\n"
            + "  p.addListener('player_state_changed', function(s){\n"
            + "    if(!s) return;\n"
            + "    var t = s.track_window && s.track_window.current_track;\n"
            + "    var al = t && t.album;\n"
            + "    var ars = (t && t.artists) ? t.artists.map(function(a){ return {name:a.name||'', uri:a.uri||''}; }) : [];\n"
            + "    var imgs = (al && al.images) ? al.images.map(function(im){ return {url:im.url||'', width:im.width||0}; }) : [];\n"
            + "    if(t && t.name){\n"
            + "      window.__setMeta({ hasTrack:true, playing:!s.paused, title:t.name, artist:ars.map(function(a){return a.name;}).join(', '), album:(al&&al.name)||'', art:__pickBestImg(imgs) });\n"
            + "      window.__setTimeline((s.position||0)/1000, (s.duration||(t&&t.duration_ms)||0)/1000);\n"
            + "    }\n"
            + "    __post({ type:'state', data:{\n"
            + "      paused:!!s.paused, position:s.position||0, duration:s.duration||(t&&t.duration_ms)||0,\n"
            + "      shuffle:!!s.shuffle, repeat_mode:s.repeat_mode||0,\n"
            + "      context_uri:(s.context&&s.context.uri)||'',\n"
            + "      id:(t&&t.id)||'', uri:(t&&t.uri)||'', name:(t&&t.name)||'',\n"
            + "      album_name:(al&&al.name)||'', album_uri:(al&&al.uri)||'', images:imgs, artists:ars\n"
            + "    }});\n"
            + "  });\n"
            + "  p.connect();\n"
            + "};\n"
            + "</script><script src='https://sdk.scdn.co/spotify-player.js'></script></head><body></body></html>";

        const string TIDAL_SDK_VER = "0.20.1";

        // tidal.com web player bridge
        const string TIDAL_WEB_BRIDGE_JS = @"(function(){
const __N = '__PRISM_TIDAL_NONCE__';
function __post(o){ try{ o.nonce=__N; window.chrome.webview.postMessage(JSON.stringify(o)); }catch(e){} }
if (window.__prismTidalWebHooked) { __post({ type:'ready' }); return; }
window.__prismTidalWebHooked = true;
try {
  if (navigator.mediaSession) {
    navigator.mediaSession.metadata = null;
    navigator.mediaSession.playbackState = 'none';
  }
} catch(_) {}
const mediaSet = new Set();
try {
  const origPlay = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function(){
    try { mediaSet.add(this); } catch(_) {}
    return origPlay.apply(this, arguments);
  };
} catch(_) {}
let cachedStore = null;
function findStore(){
  if (cachedStore && cachedStore.dispatch && cachedStore.getState) return cachedStore;
  try {
    const els = document.body ? document.body.querySelectorAll('*') : [];
    for (let i = 0; i < els.length && i < 400; i++) {
      const el = els[i];
      const fk = Object.keys(el).find(k => k.startsWith('__reactFiber'));
      if (!fk) continue;
      let f = el[fk];
      while (f) {
        const st = f.memoizedProps && f.memoizedProps.store;
        if (st && typeof st.dispatch === 'function' && typeof st.getState === 'function') { cachedStore = st; return st; }
        f = f.return;
      }
    }
  } catch(_) {}
  return null;
}
function dispatchRedux(type, payload){
  const st = findStore();
  if (!st) return false;
  try { st.dispatch(payload === undefined ? { type } : { type, payload }); return true; } catch(_) { return false; }
}
function allPlayers(){
  const out = [];
  try { document.querySelectorAll('video, audio').forEach(p => out.push(p)); } catch(_) {}
  mediaSet.forEach(p => { if (out.indexOf(p) < 0) out.push(p); });
  return out;
}
function getActivePlayer(){
  const list = allPlayers();
  return list.find(p => !p.paused && Number.isFinite(p.duration) && p.duration > 0)
      || list.find(p => Number.isFinite(p.duration) && p.duration > 0)
      || document.getElementById('video-one')
      || list[0] || null;
}
function pauseAllMedia(){
  dispatchRedux('playbackControls/PAUSE');
  try { const b = document.querySelector('[data-test=""pause""]'); if (b) b.click(); } catch(_) {}
  allPlayers().forEach(p => { try { if (!p.paused) p.pause(); } catch(_) {} });
}
function findTrackRow(tid){
  const esc = (window.CSS && CSS.escape) ? CSS.escape(tid) : tid.replace(/""/g, '');
  let row = document.querySelector('[data-test=""tracklist-row""][data-track-id=""' + esc + '""]')
         || document.querySelector('[data-track-id=""' + esc + '""]');
  if (!row) {
    const link = document.querySelector('a[href*=""/track/' + esc + '""]');
    if (link) row = link.closest('[data-test=""tracklist-row""], [role=""row""], tr') || link.parentElement;
  }
  return row;
}
function findRowPlayBtn(row){
  if (!row) return null;
  return row.querySelector('[data-test=""play-button""], button[data-test*=""play""], [role=""button""][data-test*=""play""]');
}
let curGen = 0, targetId = '', sawTarget = false, clickedGen = -1, endedGen = -1, loggedCtxGen = -1, hardNavGen = -1, pendingSeekSec = 0, loadTimer = null;
function stopLoadTimer(){ clearInterval(loadTimer); loadTimer = null; }
function clickTrackRow(row){
  const btn = findRowPlayBtn(row);
  if (btn) btn.click(); else row.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true }));
}
function retryTrackRow(row){
  row.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true }));
  const btn = findRowPlayBtn(row); if (btn) btn.click();
}
function isTargetPlaying(){
  const st = findStore();
  const pb = st && st.getState() && st.getState().playbackControls;
  const curProd = pb && pb.mediaProduct ? String(pb.mediaProduct.productId || '') : '';
  const curPb = pb ? String(pb.playbackState || '') : '';
  return curProd === targetId && (curPb === 'PLAYING' || curPb === 'STALLED');
}
function trackPageUrl(albumId){
  const base = location.origin || 'https://tidal.com';
  return albumId ? (base + '/album/' + encodeURIComponent(albumId) + '/track/' + encodeURIComponent(targetId)) : (base + '/track/' + encodeURIComponent(targetId));
}
function watchLoad(load){
  if (load.gen !== curGen) { stopLoadTimer(); return; }
  const elapsed = Date.now() - load.startAt;
  if (isTargetPlaying()) { sawTarget = true; stopLoadTimer(); return; }
  const row = findTrackRow(targetId);
  if (row) {
    if (clickedGen !== load.gen) {
      clickedGen = load.gen;
      try { row.scrollIntoView({ block: 'center' }); } catch(_) {}
      clickTrackRow(row);
      load.retryAt = Date.now() + 1800;
    } else if (load.retryAt > 0 && Date.now() > load.retryAt && !sawTarget) {
      load.retryAt = 0;
      retryTrackRow(row);
    }
  } else if (elapsed > 4500 && hardNavGen !== load.gen && location.pathname.indexOf(targetId) < 0) {
    hardNavGen = load.gen;
    stopLoadTimer(); location.href = trackPageUrl(load.albumId); return;
  }
  if (elapsed > 14000) {
    stopLoadTimer();
    if (!sawTarget) __post({ type:'error', message:'tidal.com에서 트랙을 찾지 못했어요' });
  }
}
window.__tidalLoad = function(trackId, seekMs, gen, albumId){
  curGen = gen; targetId = String(trackId || ''); sawTarget = false; clickedGen = -1; endedGen = -1; loggedCtxGen = -1;
  pendingSeekSec = Math.max(0, (seekMs || 0) / 1000);
  if (loadTimer) stopLoadTimer();
  pauseAllMedia();
  const existingRow = findTrackRow(targetId);
  const desiredPath = '/track/' + encodeURIComponent(targetId);
  if (!existingRow && location.pathname !== desiredPath && !location.pathname.endsWith('/track/' + targetId)) {
    try { history.pushState({}, '', desiredPath); window.dispatchEvent(new PopStateEvent('popstate', { state: {} })); } catch(_) {}
  }
  const load = { gen: gen, albumId: albumId, startAt: Date.now(), retryAt: 0 };
  loadTimer = setInterval(() => watchLoad(load), 250);
};
window.__tidalCmd = function(cmd, arg){
  if (cmd === 'play') {
    if (!dispatchRedux('playbackControls/PLAY')) {
      const b = document.querySelector('[data-test=""play""]');
      if (b) b.click(); else { const me = getActivePlayer(); if (me) me.play().catch(()=>{}); }
    }
  } else if (cmd === 'pause') {
    pauseAllMedia();
  } else if (cmd === 'seek') {
    const sec = Math.max(0, (arg || 0) / 1000);
    if (!dispatchRedux('playbackControls/SEEK', sec)) { const me = getActivePlayer(); if (me) me.currentTime = sec; }
  } else if (cmd === 'vol') {
    const v = Math.max(0, Math.min(1, Number(arg || 0)));
    dispatchRedux('playbackControls/SET_VOLUME', { volume: Math.round(v * 100) });
    allPlayers().forEach(p => { try { p.volume = v; } catch(_) {} });
  }
};
function fmtOf(c){
  if(!c) return '';
  const q = String(c.actualAudioQuality || ''), k = String(c.codec || '').toLowerCase(), less = q.indexOf('LOSSLESS') >= 0;
  const name = k.indexOf('flac') >= 0 ? 'FLAC' : (k.indexOf('mp4a') >= 0 || k === 'aac') ? 'AAC' : k ? k.toUpperCase() : less ? 'FLAC' : q ? 'AAC' : '';
  if(!name) return '';
  const bits = Number(c.bitDepth) || (q === 'LOSSLESS' ? 16 : 0), rate = Number(c.sampleRate) || (q === 'LOSSLESS' ? 44100 : 0);
  const res = [name !== 'AAC' && bits ? bits + 'bit' : '', rate ? Math.round(rate / 100) / 10 + 'kHz' : ''].filter(Boolean).join(' / ');
  return [name, name === 'AAC' && q === 'HIGH' ? '320kbps' : name === 'AAC' && q === 'LOW' ? '96kbps' : '', res].filter(Boolean).join(' · ');
}
setInterval(() => {
  try { if (navigator.mediaSession) { navigator.mediaSession.metadata = null; navigator.mediaSession.playbackState = 'none'; } } catch(_) {}
  if (curGen <= 0 || !targetId) return;
  try {
    const st = findStore();
    const pb = st && st.getState() && st.getState().playbackControls;
    const prodId = pb && pb.mediaProduct ? String(pb.mediaProduct.productId || '') : '';
    const pbState = pb ? String(pb.playbackState || '') : '';
    const ctx = pb && pb.playbackContext;
    const me = getActivePlayer();
    if (me && me.muted) me.muted = false;
    if (!sawTarget) {
      if (prodId && prodId === targetId) sawTarget = true;
      else if (!prodId && clickedGen === curGen && me && !me.paused && me.readyState >= 2 && me.currentTime > 0.1) sawTarget = true;
    }
    if (!sawTarget) return;
    if (pendingSeekSec > 0.5 && me && me.readyState >= 2) {
      const s = pendingSeekSec; pendingSeekSec = 0; window.__tidalCmd('seek', s * 1000);
    }
    const durSec = (ctx && ctx.actualDuration > 0) ? ctx.actualDuration : (me && Number.isFinite(me.duration) ? me.duration : 0);
    const durMs = durSec > 0 ? Math.round(durSec * 1000) : 0;
    const posMs = me && Number.isFinite(me.currentTime) ? Math.round(me.currentTime * 1000) : 0;
    if (loggedCtxGen !== curGen && durMs > 0) {
      loggedCtxGen = curGen;
      const aq = ctx && ctx.actualAudioQuality ? String(ctx.actualAudioQuality) : '';
      if (aq) __post({ type:'quality', quality: aq });
    }
    if (endedGen !== curGen) {
      if (prodId && prodId !== targetId) {
        endedGen = curGen; pauseAllMedia(); __post({ type:'ended', gen: curGen }); return;
      }
      if (me && (me.ended || (durMs > 15000 && posMs >= durMs - 700))) {
        endedGen = curGen; pauseAllMedia(); __post({ type:'ended', gen: curGen }); return;
      }
    }
    const playing = pbState ? (pbState === 'PLAYING') : (!!me && !me.paused && !me.ended && me.readyState >= 2);
    __post({ type:'state', gen: curGen, playing: playing, posMs: posMs, durMs: durMs, format: fmtOf(ctx) });
  } catch(_) {}
}, 500);
__post({ type:'ready' });
})();";

        // Reads the sound quality chosen on tidal.com
        const string DETECT_TIDAL_QUALITY_JS = @"(function(){
function fromLabel(s){
  const u = String(s || '').toUpperCase();
  if (u.includes('HI_RES') || u.includes('HIRES') || u.includes('24-BIT') || u.includes('MAX')) return 'HI_RES_LOSSLESS';
  if (u.includes('LOSSLESS') || u.includes('16-BIT') || u.includes('FLAC')) return 'LOSSLESS';
  if (u.includes('LOW') || u.includes('96')) return 'LOW';
  if (u.includes('HIGH') || u.includes('320')) return 'HIGH';
  return '';
}
function fromState(s){
  const cand = JSON.stringify(s.settings || s.userSettings || s.playbackControls || '');
  if (/HI_RES_LOSSLESS|HI_RES/i.test(cand)) return 'HI_RES_LOSSLESS';
  if (/""LOSSLESS""/i.test(cand)) return 'LOSSLESS';
  if (/""HIGH""/i.test(cand)) return 'HIGH';
  if (/""LOW""/i.test(cand)) return 'LOW';
  return '';
}
function fromReact(){
  const els = document.body ? document.body.querySelectorAll('*') : [];
  for (let i = 0; i < els.length && i < 400; i++) {
    const fk = Object.keys(els[i]).find(k => k.startsWith('__reactFiber'));
    if (!fk) continue;
    let f = els[i][fk];
    while (f) {
      const st = f.memoizedProps && f.memoizedProps.store;
      if (st && typeof st.getState === 'function') {
        const q = fromState(st.getState());
        if (q) return q;
        break;
      }
      f = f.return;
    }
  }
  return '';
}
function fromCheckedOption(){
  const checked = document.querySelectorAll('input[type=""radio""]:checked, [role=""radio""][aria-checked=""true""], button[aria-pressed=""true""]');
  for (let i = 0; i < checked.length; i++) {
    const el = checked[i];
    const box = el.closest('label, [role=""radio""], li, div') || el;
    const q = fromLabel((el.value || '') + ' ' + (box.innerText || ''));
    if (q) return q;
  }
  return '';
}
function fromStorage(){
  for (let i = 0; i < localStorage.length; i++) {
    const k = localStorage.key(i) || '';
    if (!/qual|audio|stream/i.test(k)) continue;
    const v = localStorage.getItem(k) || '';
    if (/HI_RES_LOSSLESS|HI_RES/i.test(v)) return 'HI_RES_LOSSLESS';
    if (/LOSSLESS/i.test(v)) return 'LOSSLESS';
    if (/HIGH/i.test(v)) return 'HIGH';
    if (/LOW/i.test(v)) return 'LOW';
  }
  return '';
}
try { return fromReact() || fromCheckedOption() || fromStorage(); } catch(_) {}
return '';
})()";

        // TIDAL player SDK page
        const string TIDAL_SDK_HTML =
            "<!doctype html><html><head><meta charset='utf-8'><title>프리즘 TIDAL</title>"
            + "<script>try{Object.defineProperty(navigator,'mediaSession',{configurable:true,get:function(){return {metadata:null,playbackState:'none',setActionHandler:function(){},setPositionState:function(){}};}});}catch(e){}</script>"
            + "<script type='module'>\n"
            + "const __N = '__PRISM_TIDAL_NONCE__';\n"
            + "function __post(o){ try{ o.nonce=__N; window.chrome.webview.postMessage(JSON.stringify(o)); }catch(e){} }\n"
            + "let playerMod = null; let ready = false; let curGen = 0; let endedGen = -1; let previewGen = -1; let curDurMs = 0;\n"
            + "let credWaiters = [];\n"
            + "window.__resolveTidalCreds = function(c){ const list = credWaiters.splice(0, credWaiters.length); list.forEach(fn => { try{ fn(c); }catch(_){} }); };\n"
            + "function requestCreds(){ return new Promise(resolve => { credWaiters.push(resolve); __post({ type: 'needCreds' }); }); }\n"
            + "async function boot(){\n"
            + "  try {\n"
            + "    const urls = ['https://cdn.jsdelivr.net/npm/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/index.js', 'https://unpkg.com/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/index.js', 'https://esm.sh/@tidal-music/player@" + TIDAL_SDK_VER + "'];\n"
            + "    let lastErr = null;\n"
            + "    for (const u of urls) { try { playerMod = await import(u); if (playerMod) break; } catch(e) { lastErr = e; } }\n"
            + "    if (!playerMod) throw (lastErr || new Error('TIDAL SDK unavailable'));\n"
            + "    const initCreds = await requestCreds();\n"
            + "    const credProvider = { bus: () => ({ unsubscribe: () => {} }), getCredentials: async () => {\n"
            + "      const c = await requestCreds();\n"
            + "      return { clientId: (c&&c.clientId)||'', token: (c&&c.token)||'', userId: (c&&c.userId)||'', expires: (c&&c.expires)||(Date.now()+3600000), requestedScopes: ((c&&c.scopes)||'').split(' ').filter(Boolean) };\n"
            + "    }};\n"
            + "    if (playerMod.setCredentialsProvider) playerMod.setCredentialsProvider(credProvider);\n"
            + "    if (playerMod.setEventSender) playerMod.setEventSender({ sendEvent: async () => {} });\n"
            + "    if (playerMod.setStreamingWifiAudioQuality) playerMod.setStreamingWifiAudioQuality((initCreds && initCreds.quality) || '__PRISM_TIDAL_QUALITY__');\n"
            + "    if (playerMod.setVolumeLevel) playerMod.setVolumeLevel(1.0);\n"
            + "    if (playerMod.events) {\n"
            + "      const onEv = (n, fn) => { try{ playerMod.events.addEventListener(n, fn); }catch(e){ try{ playerMod.events.on(n, fn); }catch(_){} } };\n"
            + "      onEv('ended', () => { if (endedGen !== curGen) { endedGen = curGen; __post({ type:'ended', gen:curGen }); } });\n"
            + "      onEv('media-product-transition', (ev) => { try{ const pc = ev && ev.detail && ev.detail.playbackContext; const d = pc && pc.actualDuration; if (d > 0) curDurMs = Math.round(d*1000); if (pc && pc.actualAssetPresentation === 'PREVIEW' && previewGen !== curGen) { previewGen = curGen; __post({ type:'preview' }); } }catch(_){} });\n"
            + "      onEv('playback-state-change', () => pushState());\n"
            + "      onEv('error', (ev) => { try{ const m = ev && ev.detail && (ev.detail.message || ev.detail.errorCode); if (m) __post({ type:'error', message:String(m) }); }catch(_){} });\n"
            + "    }\n"
            + "    ready = true; __post({ type:'ready' }); setInterval(pushState, 600);\n"
            + "  } catch(err) { __post({ type:'error', message: String(err && err.message || err) }); }\n"
            + "}\n"
            + "function fmtOf(c){\n"
            + "  if(!c) return '';\n"
            + "  const q = String(c.actualAudioQuality || ''), k = String(c.codec || '').toLowerCase(), less = q.indexOf('LOSSLESS') >= 0;\n"
            + "  const name = k.indexOf('flac') >= 0 ? 'FLAC' : (k.indexOf('mp4a') >= 0 || k === 'aac') ? 'AAC' : k ? k.toUpperCase() : less ? 'FLAC' : q ? 'AAC' : '';\n"
            + "  if(!name) return '';\n"
            + "  const bits = Number(c.bitDepth) || (q === 'LOSSLESS' ? 16 : 0), rate = Number(c.sampleRate) || (q === 'LOSSLESS' ? 44100 : 0);\n"
            + "  const res = [name !== 'AAC' && bits ? bits + 'bit' : '', rate ? Math.round(rate / 100) / 10 + 'kHz' : ''].filter(Boolean).join(' / ');\n"
            + "  return [name, name === 'AAC' && q === 'HIGH' ? '320kbps' : name === 'AAC' && q === 'LOW' ? '96kbps' : '', res].filter(Boolean).join(' · ');\n"
            + "}\n"
            + "function pushState(){ if(!ready||!playerMod) return; try{ const st = playerMod.getPlaybackState ? playerMod.getPlaybackState() : 'IDLE'; const pos = playerMod.getAssetPosition ? playerMod.getAssetPosition() : 0; __post({ type:'state', gen:curGen, playing: st==='PLAYING', posMs: Math.round((pos||0)*1000), durMs: curDurMs, format: fmtOf(playerMod.getPlaybackContext ? playerMod.getPlaybackContext() : null) }); }catch(_){} }\n"
            + "window.__tidalLoad = async function(id, seekMs, gen){ curGen=gen; endedGen=-1; previewGen=-1; curDurMs=0; if(!ready||!playerMod){ __post({type:'error',message:'SDK not ready'}); return; } try{ await playerMod.load({ productId:String(id), productType:'track', sourceId:'', sourceType:'' }, Math.max(0,(seekMs||0)/1000)); const pc = playerMod.getPlaybackContext ? playerMod.getPlaybackContext() : null; if (pc && pc.actualAssetPresentation === 'PREVIEW' && previewGen !== curGen) { previewGen = curGen; __post({ type:'preview' }); } await playerMod.play(); pushState(); }catch(e){ __post({type:'error',message:String(e&&e.message||e)}); } };\n"
            + "window.__tidalCmd = function(cmd, arg, str){ if(!playerMod) return; try{ if(cmd==='play') playerMod.play(); else if(cmd==='pause') playerMod.pause(); else if(cmd==='seek') playerMod.seek(Math.max(0,(arg||0)/1000)); else if(cmd==='vol' && playerMod.setVolumeLevel) playerMod.setVolumeLevel(Math.max(0,Math.min(1,arg))); else if(cmd==='quality' && str && playerMod.setStreamingWifiAudioQuality) playerMod.setStreamingWifiAudioQuality(String(str)); }catch(_){} };\n"
            + "boot();\n"
            + "</script></head><body></body></html>";

        // music.youtube.com / www.youtube.com player bridge
        const string YTM_BRIDGE_JS = @"(function(){
if(window.__prismYtmHooked) return;
window.__prismYtmHooked = true;
// Prism: neutralize the site leave-page guard so host-driven navigation (track change / stop / logout) never triggers a Chromium leave-site dialog. Runs at document start, before page scripts.
try {
  var __prismAddEL = EventTarget.prototype.addEventListener;
  EventTarget.prototype.addEventListener = function (t, h, o) {
    try { if (t === 'beforeunload' || t === 'unload') return; } catch (e0) {}
    return __prismAddEL.call(this, t, h, o);
  };
  try {
    Object.defineProperty(window, 'onbeforeunload', {
      configurable: true, enumerable: true,
      get: function () { return null; },
      set: function () {}
    });
  } catch (e1) {}
} catch (e) {}
window.__pNonce = '__PRISM_YTM_NONCE__';
function __post(o){ try{ o.nonce=window.__pNonce; window.chrome.webview.postMessage(JSON.stringify(o)); }catch(e){} }
window.__pTarget = ''; window.__pGen = 0; window.__pWant = false; window.__pSeek = 0; window.__pVid = '';
window.__pSawTarget = false; window.__pSwitchUntil = 0; window.__pSyncAt = 0; window.__pNudgeLeft = 0;
window.__pAdBlock = __PRISM_YTM_ADBLOCK__; window.__pVol = 1.0; window.__pEndedGen = -1; window.__pErrGen = -1;
(function(){
 if(window.__prismPrune)return; window.__prismPrune=1;
 var K=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams'];
 function on(){return !!(window.__pAdBlock||window.__prismAdBlock);}
 function prune(o){
  if(!o||typeof o!=='object')return o;
  for(var i=0;i<K.length;i++){if(K[i] in o){try{delete o[K[i]];}catch(e){}}}
  if(o.playerResponse)prune(o.playerResponse);
  return o;
 }
 window.__prismPruneAds=prune;
 var of=window.fetch;
 if(of){window.fetch=function(input,init){
  var url='';try{url=(input&&input.url)||String(input||'');}catch(e){}
  var pr=of.apply(this,arguments);
  if(url.indexOf('/youtubei/v1/player')<0)return pr;
  return pr.then(function(r){
   if(!on()||!r||!r.ok)return r;
   return r.clone().text().then(function(t){
    try{var j=JSON.parse(t);var had=false;for(var i=0;i<K.length;i++)if(K[i] in j)had=true;
     if(!had)return r;prune(j);
     return new Response(JSON.stringify(j),{status:r.status,statusText:r.statusText,headers:r.headers});
    }catch(e){return r;}
   },function(){return r;});
  });
 };}
 var ip;try{Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,get:function(){return ip;},set:function(v){ip=on()?prune(v):v;}});}catch(e){}
})();
window.__pNavAt = 0; window.__pQualGen = -1; window.__pBootAt = Date.now(); window.__pFbGen = -1;
function getP(){ return document.getElementById('movie_player') || document.querySelector('.html5-video-player'); }
function getV(){ return document.querySelector('video.html5-main-video') || document.querySelector('video'); }
function isVisEl(el){ if(!el || el.offsetParent === null) return false; try{ var r = el.getBoundingClientRect(); return r.width > 1 && r.height > 1; }catch(e){ return false; } }
function getCurVid(p){
  var cv = '';
  try { if(p && p.getVideoData) cv = (p.getVideoData() && p.getVideoData().video_id) || ''; } catch(e){}
  if(cv) return cv;
  try {
    var u = new URL(location.href);
    if(u.pathname === '/watch' || u.pathname === '/embed/') return u.searchParams.get('v') || '';
  } catch(e){}
  return '';
}
function getPlayError(){
  try {
    if(location.pathname.indexOf('music_premium') >= 0 || location.pathname.indexOf('/premium') === 0) return 'YouTube Music Premium required';
    var er = document.querySelector('.ytp-error-content-wrap-reason,.ytp-error-content-wrap-subreason,.ytm-playability-error-supported-renderers,yt-player-error-message-renderer #reason');
    if(er && er.textContent && er.textContent.trim().length > 3) return er.textContent.trim();
    if(window.ytInitialPlayerResponse && window.ytInitialPlayerResponse.playabilityStatus){
      var ps = window.ytInitialPlayerResponse.playabilityStatus;
      if(ps.status && ps.status !== 'OK') return ps.reason || ps.status || '';
    }
  } catch(e){}
  return '';
}
function isUnsupportedYtm(){
  try {
    if(location.hostname !== 'music.youtube.com') return false;
    if(document.querySelector('a[href*=""google.com/chrome""]')) return true;
    var txt = (document.body && document.body.innerText) || '';
    return txt.indexOf('최적화되지 않았') >= 0 || txt.indexOf('not optimized') >= 0 || txt.indexOf('unsupported browser') >= 0;
  } catch(e){ return false; }
}
function isAd(){
  var p = getP();
  if(p && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting'))) return true;
  var mp = document.querySelector('.html5-video-player');
  if(mp && (mp.classList.contains('ad-showing') || mp.classList.contains('ad-interrupting'))) return true;
  var ov = document.querySelector('.ytp-ad-player-overlay,.ytp-ad-player-overlay-layout');
  if(isVisEl(ov) && ((ov.textContent && ov.textContent.trim().length > 0) || ov.querySelector('button,a'))) return true;
  if(document.querySelector('ytmusic-player-bar[is-advertisement]')){
    var cur = ''; try { if(p && p.getVideoData) cur = (p.getVideoData() && p.getVideoData().video_id) || ''; } catch(e){}
    if(cur && window.__pTarget && cur !== window.__pTarget) return true;
  }
  return false;
}
function tryClickSkip(){
  try {
    var sels = '.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-slot button,button[id^=""skip-button""],.ytp-skip-ad-button__text';
    var list = document.querySelectorAll(sels);
    for(var i = 0; i < list.length; i++){
      var sb = list[i]; if(!sb || sb.disabled) continue;
      var cs = window.getComputedStyle ? getComputedStyle(sb) : null;
      if(cs && (cs.display === 'none' || cs.visibility === 'hidden')) continue;
      var btn = sb.closest('button') || sb;
      if(btn && !btn.disabled) btn.click();
    }
    var cb = document.querySelector('.ytp-ad-overlay-close-button');
    if(cb && cb.offsetParent !== null) cb.click();
  } catch(e){}
}
function enforceAdMute(p, v){
  if(!window.__pAdBlock || !isAd()) return false;
  window.__pWasAd = true;
  try { if(v) v.muted = true; if(p && p.mute) p.mute(); } catch(e){}
  tryClickSkip();
  try {
    var now = Date.now();
    var mp = document.querySelector('.html5-video-player');
    var mpAd = !!((p && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting'))) || (mp && (mp.classList.contains('ad-showing') || mp.classList.contains('ad-interrupting'))));
    if(mpAd && v){
      try { if(v.playbackRate !== 16) v.playbackRate = 16; } catch(e){}
      if(v.readyState >= 1 && isFinite(v.duration) && v.duration > 0.5 && v.duration < 86400 && isFinite(v.currentTime) && v.currentTime < v.duration - 0.25 && now - (window.__pLastAdSeek || 0) > 450){
        window.__pLastAdSeek = now;
        v.currentTime = Math.max(v.currentTime, v.duration - 0.15);
        tryClickSkip();
      }
    }
  } catch(e){}
  return true;
}
function suppressMS(){
  try {
    if('mediaSession' in navigator && (navigator.mediaSession.metadata !== null || navigator.mediaSession.playbackState !== 'none')){
      navigator.mediaSession.metadata = null;
      navigator.mediaSession.playbackState = 'none';
    }
  } catch(e){}
}
function fireEnded(){
  if(window.__pGen <= 0 || window.__pEndedGen === window.__pGen) return;
  window.__pEndedGen = window.__pGen;
  window.__pWant = false;
  var p = getP(), v = getV();
  try { if(p && p.pauseVideo) p.pauseVideo(); if(v) v.pause(); } catch(e){}
  __post({ type: 'ended', gen: window.__pGen });
}
function hookV(v){
  if(!v || v.__pEvHooked) return;
  v.__pEvHooked = true;
  var onEv = function(){ enforceAdMute(getP(), v); };
  v.addEventListener('play', function(){ onEv(); if(window.__pSchedule) window.__pSchedule(60); });
  v.addEventListener('playing', function(){ onEv(); if(window.__pSchedule) window.__pSchedule(60); });
  v.addEventListener('volumechange', onEv);
  v.addEventListener('loadedmetadata', onEv);
  v.addEventListener('durationchange', onEv);
  v.addEventListener('timeupdate', onEv);
  v.addEventListener('ended', function(){
    if(!isAd() && window.__pSawTarget && isFinite(v.duration) && v.duration > 5) fireEnded();
  });
}
function ensureObs(){
  if(window.__pObs || typeof MutationObserver !== 'function' || !document.documentElement) return;
  try {
    window.__pObs = new MutationObserver(function(){
      if(!window.__pAdBlock) return;
      var v = getV();
      if(v) hookV(v);
      if(!window.__pWant && (!v || v.paused)) return;
      enforceAdMute(getP(), v);
    });
    window.__pObs.observe(document.documentElement, { attributes: true, attributeFilter: ['class'], childList: true, subtree: true });
  } catch(e){}
}
ensureObs();
document.addEventListener('DOMContentLoaded', ensureObs);
function preferHighAudio(p){
  try {
    if(!p || window.__pQualGen === window.__pGen) return;
    var q = p.getPlaybackQuality ? p.getPlaybackQuality() : '';
    if(q === 'tiny' || q === 'small' || q === 'medium'){
      window.__pQualGen = window.__pGen;
      if(p.setPlaybackQualityRange) p.setPlaybackQualityRange('hd720', 'hd1080');
      else if(p.setPlaybackQuality) p.setPlaybackQuality('hd720');
    } else if(q) {
      window.__pQualGen = window.__pGen;
    }
  } catch(e){}
}
function rememberRequest(vid, seekSec, gen, want){
  var sameTrack = !!(vid && window.__pTarget === vid && window.__pGen === gen);
  window.__pTarget = vid || '';
  window.__pGen = gen;
  window.__pWant = !!want;
  if (!sameTrack) {
    window.__pSeek = seekSec || 0;
    window.__pSawTarget = false;
    window.__pEndedGen = -1;
    window.__pErrGen = -1;
    window.__pQualGen = -1;
    window.__pFbGen = -1;
    window.__pLastStateKey = '';
    window.__pNavAt = Date.now();
    window.__pSwitchUntil = Date.now() + 3500;
    window.__pNudgeLeft = want ? 24 : 0;
  } else if (want) {
    window.__pNudgeLeft = Math.max(window.__pNudgeLeft || 0, 12);
  }
  window.__pVid = vid || '';
  window.__pSyncAt = Date.now();
}
// start: the wanted song is in the page and may play; stop: nothing is wanted, or the page still holds another song
function syncPlayer(p, adMuted, start, stop){
  if(!adMuted){
    try { if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); if(window.__pVol > 0 && p.unMute) p.unMute(); else if(window.__pVol === 0 && p.mute) p.mute(); } catch(e){}
  }
  if(start){ try{ if(p.playVideo) p.playVideo(); if(!adMuted) preferHighAudio(p); }catch(e){} }
  else if(stop){ try{ if(p.pauseVideo) p.pauseVideo(); }catch(e){} }
}
function syncVideo(p, v, adMuted, start, stop, maySeek){
  if(!adMuted){
    try { v.volume = window.__pVol; v.muted = (window.__pVol === 0); } catch(e){}
    if(window.__pSeek > 0 && maySeek && isFinite(v.duration) && v.duration > window.__pSeek) {
      try{ if(p && p.seekTo) p.seekTo(window.__pSeek, true); v.currentTime = window.__pSeek; window.__pSeek = 0; }catch(e){}
    }
  }
  if(start) { try{ v.play().catch(function(){}); }catch(e){} if(window.__pSchedule) window.__pSchedule(80); }
  else if(stop) { try{ v.pause(); }catch(e){} }
}
window.__pSync = function(vid, seekSec, gen, want, adBlock, vol, isSpaLoading){
  if (typeof adBlock !== 'undefined') window.__pAdBlock = !!adBlock;
  if (typeof vol === 'number' && isFinite(vol)) window.__pVol = Math.max(0, Math.min(1, vol));
  rememberRequest(vid, seekSec, gen || 0, want);
  var p = getP(), v = getV();
  var curV = getCurVid(p);
  var staleDoc = !isSpaLoading && !!(curV && vid && curV !== vid);
  ensureObs();
  if(v) hookV(v);
  var adMuted = enforceAdMute(p, v);
  var maySeek = !staleDoc && !isSpaLoading;
  var start = !!(want && maySeek), stop = !want || staleDoc;
  if(p) syncPlayer(p, adMuted, start, stop);
  if(v) syncVideo(p, v, adMuted, start, stop, maySeek);
};
window.__pLoad = function(vid, seekSec, gen, adBlock, vol){
  var p = getP(), v = getV();
  if(location.hostname === 'music.youtube.com'){
    if(getCurVid(p) === vid && v && v.readyState >= 1){
      window.__pSync(vid, seekSec, gen, true, adBlock, vol, false);
      try { if(seekSec > 0 && isFinite(v.duration) && v.duration > seekSec){ if(p && p.seekTo) p.seekTo(seekSec, true); v.currentTime = seekSec; window.__pSeek = 0; } } catch(e){}
      try { if(p && p.playVideo) p.playVideo(); v.play().catch(function(){}); } catch(e){}
      if(window.__pSchedule) window.__pSchedule(80);
      return 'SPA';
    }
    window.__pSync(vid, seekSec, gen, true, adBlock, vol, false);
    return 'NEED_NAV';
  }
  if(p && typeof p.loadVideoById === 'function'){
    try {
      window.__pSync(vid, seekSec, gen, true, adBlock, vol, true);
      p.loadVideoById({ videoId: vid, startSeconds: seekSec || 0, suggestedQuality: 'hd720' });
      if(!enforceAdMute(p, v)){
        if(window.__pVol > 0 && p.unMute) p.unMute();
        if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100));
        preferHighAudio(p);
      }
      if(p.playVideo) p.playVideo();
      if(window.__pSchedule) window.__pSchedule(80);
      return 'SPA';
    } catch(e){}
  }
  window.__pSync(vid, seekSec, gen, true, adBlock, vol, false);
  return 'NEED_NAV';
};
function setPlayerVolume(p, v){
  if(p){ try{ if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); if(window.__pVol === 0 && p.mute) p.mute(); else if(window.__pVol > 0 && p.unMute) p.unMute(); }catch(e){} }
  if(v){ try{ v.volume = window.__pVol; v.muted = (window.__pVol === 0); }catch(e){} }
}
function setAdBlock(p, v, enabled){
  window.__pAdBlock = enabled;
  if(!isAd()) return;
  if(enabled){ enforceAdMute(p, v); return; }
  window.__pWasAd = false;
  try{ if(v){ v.playbackRate = 1; v.muted = (window.__pVol === 0); v.volume = window.__pVol; } }catch(e){}
  if(p){ try{ if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); if(window.__pVol > 0 && p.unMute) p.unMute(); }catch(e){} }
}
function startPlayback(p, v){
  window.__pWant = true;
  window.__pNudgeLeft = 12;
  var adMuted = enforceAdMute(p, v);
  if(p){ try{ if(!adMuted && p.unMute && window.__pVol > 0) p.unMute(); if(!adMuted && p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); if(p.playVideo) p.playVideo(); }catch(e){} }
  if(v){ try{ if(!adMuted){ v.muted = (window.__pVol === 0); v.volume = window.__pVol; } v.play().catch(function(){}); }catch(e){} }
  if(window.__pSchedule) window.__pSchedule(80);
}
function pausePlayback(p, v){
  window.__pWant = false;
  window.__pNudgeLeft = 0;
  if(p){ try{ if(p.pauseVideo) p.pauseVideo(); }catch(e){} }
  if(v){ try{ v.pause(); }catch(e){} }
}
function seekPlayback(p, v, sec){
  window.__pSeek = 0;
  window.__pSeekGuardUntil = Date.now() + 950;
  if(p && p.seekTo){ try{ p.seekTo(sec, true); }catch(e){} }
  if(v){ try{ v.currentTime = isFinite(v.duration) && v.duration > 0 ? Math.min(sec, Math.max(0, v.duration - 0.4)) : sec; }catch(e){} }
}
window.__pCmd = function(cmd, arg){
  var p = getP(), v = getV();
  if(cmd === 'vol'){
    window.__pVol = Math.max(0, Math.min(1, arg));
    if(!enforceAdMute(p, v)) setPlayerVolume(p, v);
  }
  else if(cmd === 'adblock') setAdBlock(p, v, !!arg);
  else if(cmd === 'play') startPlayback(p, v);
  else if(cmd === 'pause') pausePlayback(p, v);
  else if(cmd === 'seek') seekPlayback(p, v, Math.max(0, arg / 1000));
  else if(cmd === 'skipAd') tryClickSkip();
};
window.__pMeta = null;
window.__pLastMetaKey = '';
window.__pLastStateKey = '';
function __applyYtmMeta(){
  if(!('mediaSession' in navigator) || !window.__pMeta) return;
  var m = window.__pMeta;
  var mk = (m.hasTrack?'1':'0')+'|'+(m.playing?'1':'0')+'|'+(m.title||'')+'|'+(m.artist||'')+'|'+(m.art||'');
  if(mk === window.__pLastMetaKey) return;
  window.__pLastMetaKey = mk;
  try{
    if(!m.hasTrack){ navigator.mediaSession.metadata=null; navigator.mediaSession.playbackState='none'; return; }
    var art = (m.art||'').replace(/=w\d+-h\d+[^&]*/,'=w1000-h1000-l90-rj').replace(/=s\d+[^&]*/,'=s1000-l90-rj');
    navigator.mediaSession.metadata = new MediaMetadata({
      title: m.title || '프리즘', artist: m.artist || '', album: m.album || '',
      artwork: art ? [{ src: art, sizes: '1000x1000' }] : []
    });
    navigator.mediaSession.playbackState = m.playing ? 'playing' : 'paused';
  }catch(e){}
}
window.__setMeta = function(m){ window.__pLastMetaKey = ''; window.__pMeta = m; __applyYtmMeta(); };
enforceAdMute(getP(), getV());
function askHost(type, videoId){
  __post({type:type, videoId:videoId, gen:window.__pGen});
}
// The page has no player yet: after a while ask the host for the other site or a fresh load
function tickWithoutPlayer(){
  if(!window.__pWant || !window.__pTarget || !(window.__pGen > 0)) return;
  var unsup = isUnsupportedYtm();
  if(window.__pFbGen !== window.__pGen && (unsup || (location.hostname === 'music.youtube.com' && Date.now() - Math.max(window.__pBootAt || 0, window.__pNavAt || 0) > 4500))){
    window.__pFbGen = window.__pGen;
    askHost('fallback', window.__pTarget);
  } else if(Date.now() - (window.__pNavAt || 0) > 6500){
    window.__pNavAt = Date.now() + 999999;
    askHost('needNav', window.__pTarget);
  }
}
function readPlayer(p, v){
  var now = { ad: isAd(), curVid: getCurVid(p), state: -99, adRemain: 0 };
  var pDur = 0, pCt = 0;
  try { if(p && p.getPlayerState) now.state = p.getPlayerState(); } catch(e){}
  try { if(p && p.getDuration) pDur = p.getDuration() || 0; } catch(e){}
  try { if(p && p.getCurrentTime) pCt = p.getCurrentTime() || 0; } catch(e){}
  var vDur = (v && isFinite(v.duration)) ? v.duration : 0;
  var vCt = (v && isFinite(v.currentTime)) ? v.currentTime : 0;
  var skipBtn = now.ad ? document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-slot button') : null;
  now.adSkippable = !!(skipBtn && skipBtn.offsetParent !== null && !skipBtn.disabled);
  if(now.ad){
    var adD = vDur > 0 ? vDur : pDur;
    var adC = vDur > 0 ? vCt : pCt;
    if(adD > 0) now.adRemain = Math.max(0, Math.ceil(adD - adC));
  }
  now.playerSec = pCt;
  now.videoSec = vCt;
  now.dur = pDur > 0 ? pDur : vDur;
  now.sec = (!now.ad && pCt > 0) ? pCt : vCt;
  return now;
}
function restoreSound(p, v){
  if(window.__pWasAd){
    window.__pWasAd = false;
    try { if(v){ v.playbackRate = 1; v.muted = (window.__pVol === 0); v.volume = window.__pVol; } } catch(e){}
    try { if(p && p.unMute && window.__pVol > 0) p.unMute(); if(p && p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); } catch(e){}
  }
  try {
    if(v){
      if(v.playbackRate !== 1) v.playbackRate = 1;
      if(Math.abs(v.volume - window.__pVol) > 0.02) v.volume = window.__pVol;
      if(window.__pVol > 0 && v.muted) v.muted = false;
    }
    if(p && window.__pVol > 0 && p.isMuted && p.isMuted()){ if(p.unMute) p.unMute(); if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100)); }
  } catch(e){}
}
function closeConfirmDialog(){
  try {
    var dlg = document.querySelector('yt-confirm-dialog-renderer #confirm-button button,yt-confirm-dialog-renderer yt-button-renderer#confirm-button button');
    if(dlg && dlg.offsetParent !== null) dlg.click();
  } catch(e){}
}
function clickPlayButton(){
  try{
    var pbs = document.querySelectorAll('ytmusic-player-bar #play-pause-button,.ytp-large-play-button,.ytp-play-button');
    for(var bi = 0; bi < pbs.length; bi++){
      var b = pbs[bi]; if(!isVisEl(b)) continue;
      var lbl = (b.getAttribute('aria-label') || b.getAttribute('title') || '').toLowerCase();
      if(lbl.indexOf('pause') >= 0 || lbl.indexOf('일시') >= 0) continue;
      window.__pLastPlayClick = Date.now();
      b.click(); break;
    }
  }catch(e){}
}
function keepPlaying(p, v, now){
  if(!((v && (v.paused || (!now.ad && window.__pVol > 0 && v.muted))) || now.state === -1 || now.state === 5 || now.state === 2)) return;
  try{
    if(!now.ad && p){
      if(window.__pVol > 0 && p.unMute) p.unMute();
      if(p.setVolume) p.setVolume(Math.round(window.__pVol * 100));
    }
    if(p && p.playVideo) p.playVideo();
  }catch(e){}
  try{
    if(v){
      if(!now.ad){ v.muted = (window.__pVol === 0); v.volume = window.__pVol; }
      if(v.paused) v.play().catch(function(){});
    }
  }catch(e){}
  if(Date.now() - (window.__pSyncAt || 0) > 700 && Date.now() - (window.__pLastPlayClick || 0) > 1400) clickPlayButton();
  if(window.__pNudgeLeft > 0) window.__pNudgeLeft--;
}
function noteTargetStarted(p, v, now, target){
  if(now.ad || !target || (now.curVid && now.curVid !== target)) return;
  if(!((v && !v.paused && now.videoSec > 0.05) || now.state === 1 || now.playerSec > 0.2)) return;
  var firstStart = !window.__pSawTarget;
  window.__pSawTarget = true;
  window.__pVid = target;
  if(firstStart) preferHighAudio(p);
  if(window.__pSeek > 0.5 && now.dur > window.__pSeek){
    try{
      if(p && p.seekTo) p.seekTo(window.__pSeek, true);
      if(v) v.currentTime = window.__pSeek;
      window.__pSeek = 0;
    }catch(e){}
  }
}
// The wanted song has not started: ask the host for the other site, or for a fresh load
function askWhenStuck(v, now, target){
  if(!window.__pWant || now.ad || !target || window.__pSawTarget || !(window.__pGen > 0)) return;
  var stalledMs = Date.now() - Math.max(window.__pNavAt || 0, window.__pBootAt || 0);
  var errMsg = getPlayError();
  if(location.hostname === 'music.youtube.com' && window.__pFbGen !== window.__pGen && (isUnsupportedYtm() || errMsg || (stalledMs > 4000 && now.videoSec < 0.2 && (!v || v.paused || v.readyState < 2)))){
    window.__pFbGen = window.__pGen;
    askHost('fallback', target);
  } else if(Date.now() - (window.__pNavAt || 0) > 6500 && now.videoSec < 0.2 && (!v || v.readyState < 2)){
    window.__pNavAt = Date.now() + 999999;
    askHost('needNav', target);
  }
}
function switchedAway(now, target){
  return !!(!now.ad && window.__pSawTarget && now.curVid && target && now.curVid !== target && Date.now() > (window.__pSwitchUntil || 0));
}
function reachedEnd(v, now, isPl){
  return !now.ad && window.__pSawTarget && (now.state === 0 || (v && v.ended && now.dur > 5) || (window.__pWant && now.dur > 8 && now.sec >= now.dur - 0.35 && (isPl || (v && v.paused))));
}
// What is really playing, from the player itself; asked again now and then because the stream may change
function streamFormat(p, vid){
  if(window.__pFmtVid === vid && Date.now() - window.__pFmtAt < 5000) return window.__pFmt;
  window.__pFmtVid = vid; window.__pFmtAt = Date.now(); window.__pFmt = '';
  try {
    var s = p && p.getStatsForNerds ? p.getStatsForNerds() : null;
    var m = /(opus|mp4a|vorbis)[^(\/]*\((\d+)\)/i.exec((s && s.codecs) || '');
    if(!m) return '';
    var out = [{ opus: 'Opus', mp4a: 'AAC', vorbis: 'Vorbis' }[m[1].toLowerCase()]];
    var r = p.getPlayerResponse ? p.getPlayerResponse() : null;
    ((r && r.streamingData && r.streamingData.adaptiveFormats) || []).some(function(f){
      if(String(f.itag) !== m[2]) return false;
      var rate = f.averageBitrate || f.bitrate || 0;
      if(rate) out.push(Math.round(rate / 1000) + 'kbps');
      if(f.audioSampleRate) out.push(Math.round(f.audioSampleRate / 100) / 10 + 'kHz');
      return true;
    });
    window.__pFmt = out.join(' · ');
  } catch(e){}
  return window.__pFmt;
}
function postState(now, isPl){
  var posMs = isFinite(now.sec) ? Math.round(now.sec * 1000) : 0;
  var durMs = (isFinite(now.dur) && now.dur > 0) ? Math.round(now.dur * 1000) : 0;
  var sk = window.__pGen+'|'+(isPl?'1':'0')+'|'+Math.floor(posMs/500)+'|'+Math.round(durMs/1000)+'|'+(now.ad?1:0)+'|'+now.adRemain+'|'+(now.adSkippable?1:0);
  if(sk === window.__pLastStateKey) return;
  window.__pLastStateKey = sk;
  __post({
    type:'state', gen:window.__pGen, playing:isPl,
    posMs:posMs, durMs:durMs, adShowing:now.ad, adRemainSec:now.adRemain, adSkippable:now.adSkippable,
    format: now.ad ? '' : streamFormat(getP(), now.curVid)
  });
}
function __pTick(){
  ensureObs();
  suppressMS();
  var p = getP(), v = getV();
  if(!p && !v){ tickWithoutPlayer(); return; }
  if(v) hookV(v);
  var now = readPlayer(p, v);
  if(!now.ad) restoreSound(p, v);
  else if(window.__pAdBlock) enforceAdMute(p, v);
  if(window.__pWant) closeConfirmDialog();
  var target = window.__pTarget;
  var pendingSwitch = !!(now.curVid && target && now.curVid !== target && !window.__pSawTarget);
  if(window.__pWant && !pendingSwitch) keepPlaying(p, v, now);
  noteTargetStarted(p, v, now, target);
  if(switchedAway(now, target)){ fireEnded(); return; }
  askWhenStuck(v, now, target);
  var isPl = !!(v && !v.paused && !v.ended) || now.state === 1;
  if(reachedEnd(v, now, isPl)){ fireEnded(); return; }
  if(Date.now() < (window.__pSeekGuardUntil || 0)) return;
  postState(now, isPl);
}
var __pTid = 0;
function __pSchedule(ms){
  if(__pTid){ clearTimeout(__pTid); __pTid = 0; }
  if(typeof ms !== 'number'){
    var v = getV();
    var active = window.__pWant || (v && !v.paused && !v.ended);
    ms = active ? (window.__pWinBg ? 1200 : 400) : 3000;
  }
  __pTid = setTimeout(function(){ __pTid = 0; __pTick(); __pSchedule(); }, ms);
}
window.__pSchedule = __pSchedule;
__pTick();
__pSchedule();
})();";
    }
}

/* ==========================================================================
   Prism PC Exact 1:1 Android Prism Icons.java Vector Set (24x24 viewBox)
   Every path, coordinate, stroke-width, cap/join, and fill matches Icons.java.
   ========================================================================== */
(function () {
  'use strict';

  var S = 'fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round"';

  // Exact 12-tooth gear from Icons.java:129-148
  function buildSettingsGear() {
    var teeth = 12, d = '';
    for (var i = 0; i < teeth * 2; i++) {
      var a = Math.PI * 2 * i / (teeth * 2) - Math.PI / 2;
      var r = (i % 2 === 0) ? 10.2 : 8.6;
      var a1 = a - Math.PI / (teeth * 2) * 0.55;
      var a2 = a + Math.PI / (teeth * 2) * 0.55;
      var x1 = (12 + Math.cos(a1) * r).toFixed(2), y1 = (12 + Math.sin(a1) * r).toFixed(2);
      var x2 = (12 + Math.cos(a2) * r).toFixed(2), y2 = (12 + Math.sin(a2) * r).toFixed(2);
      d += (i === 0 ? 'M' : 'L') + x1 + ' ' + y1 + 'L' + x2 + ' ' + y2;
    }
    d += 'Z';
    var spokes = '';
    for (var k = 0; k < 3; k++) {
      var ak = -Math.PI / 2 + k * Math.PI * 2 / 3 + Math.PI / 3;
      spokes += '<line x1="12" y1="12" x2="' + (12 + Math.cos(ak) * 8.2).toFixed(2) + '" y2="' + (12 + Math.sin(ak) * 8.2).toFixed(2) + '" ' + S + ' stroke-width="1.8"/>';
    }
    return '<path d="' + d + '" ' + S + ' stroke-width="1.8"/>' + spokes;
  }

  // Exact 5-point star from Icons.java:203-215
  function buildStar(filled) {
    var d = '';
    for (var i = 0; i < 10; i++) {
      var a = -Math.PI / 2 + i * Math.PI / 5;
      var r = (i % 2 === 0) ? 9.6 : 4.1;
      var x = (12 + Math.cos(a) * r).toFixed(2), y = (12.6 + Math.sin(a) * r).toFixed(2);
      d += (i === 0 ? 'M' : 'L') + x + ' ' + y;
    }
    d += 'Z';
    return filled
      ? '<path d="' + d + '" fill="currentColor" stroke="currentColor" stroke-width="1.1" stroke-linejoin="round"/>'
      : '<path d="' + d + '" ' + S + ' stroke-width="1.7"/>';
  }

  // Exact 6-bar WAVE from Icons.java:354-362
  function buildWave() {
    var h = [3, 7, 11, 6, 9, 4], out = '';
    for (var i = 0; i < h.length; i++) {
      var x = (3 + i * 3.6).toFixed(1);
      out += '<line x1="' + x + '" y1="' + (12 - h[i] / 2).toFixed(1) + '" x2="' + x + '" y2="' + (12 + h[i] / 2).toFixed(1) + '" ' + S + ' stroke-width="1.9"/>';
    }
    return out;
  }

  var P = {
    // 1. HOME (Icons.java:95) — filled house with rounded corners & doorway cutout
    home: '<path d="M12 2.6L22.4 11.6L19.6 11.6L19.6 21L14.4 21L14.4 15.2L9.6 15.2L9.6 21L4.4 21L4.4 11.6L1.6 11.6Z" fill="currentColor" stroke="currentColor" stroke-width="1.1" stroke-linejoin="round"/>',

    // 2. EXPLORE (Icons.java:104) — filled compass disc with evenodd diamond cutout
    explore: '<path fill="currentColor" fill-rule="evenodd" d="M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20ZM16.6 7.4L13.9 13.9L7.4 16.6L10.1 10.1Z"/>',

    // 3. LIBRARY (Icons.java:113) — stacked album cover with cutout eighth-note + 2 top bars
    library: '<path fill="currentColor" fill-rule="evenodd" d="M7.1 8H16.9A2.6 2.6 0 0 1 19.5 10.6V18.9A2.6 2.6 0 0 1 16.9 21.5H7.1A2.6 2.6 0 0 1 4.5 18.9V10.6A2.6 2.6 0 0 1 7.1 8ZM11.3 10.6H15.6V12.4H12.9V17.2A2.1 2.1 0 1 1 11.3 15.17V10.6Z"/>'
      + '<rect x="6.5" y="5" width="11" height="1.5" rx="0.75" fill="currentColor"/>'
      + '<rect x="8.5" y="2.2" width="7" height="1.5" rx="0.75" fill="currentColor"/>',

    // 4. SETTINGS (Icons.java:129) — 12-tooth gear + 3 spokes
    settings: buildSettingsGear(),

    // 5. SEARCH (Icons.java:149)
    search: '<circle cx="10.4" cy="10.4" r="6.6" ' + S + ' stroke-width="2.5"/><line x1="15.4" y1="15.4" x2="20.6" y2="20.6" ' + S + ' stroke-width="3"/>',

    // 6. QUEUE (Icons.java:156) — 3 lines + eighth-note
    queue: '<line x1="3" y1="6" x2="11.5" y2="6" ' + S + ' stroke-width="2.1"/>'
      + '<line x1="3" y1="10.6" x2="11.5" y2="10.6" ' + S + ' stroke-width="2.1"/>'
      + '<line x1="3" y1="15.2" x2="8.5" y2="15.2" ' + S + ' stroke-width="2.1"/>'
      + '<line x1="16.4" y1="3.8" x2="16.4" y2="17.2" ' + S + ' stroke-width="2.3"/>'
      + '<line x1="16.4" y1="3.8" x2="20.6" y2="5.4" ' + S + ' stroke-width="2.3"/>'
      + '<circle cx="13.9" cy="17.6" r="2.8" fill="currentColor"/>',

    // 7. PROFILE (Icons.java:168) — outer ring + filled head + clipped shoulders
    profile: '<circle cx="12" cy="12" r="9.8" ' + S + ' stroke-width="2"/>'
      + '<circle cx="12" cy="9.6" r="3.6" fill="currentColor"/>'
      + '<path d="M5.75 17.95C6.8 15.65 9.15 14.6 12 14.6C14.85 14.6 17.2 15.65 18.25 17.95A8.6 8.6 0 0 1 5.75 17.95Z" fill="currentColor"/>',

    // 8. PLAY (Icons.java:181) — rounded filled triangle
    play: '<path d="M6.5 3.8L20.4 12L6.5 20.2Z" fill="currentColor" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>',

    // 9. PAUSE (Icons.java:188)
    pause: '<rect x="5.6" y="4" width="4.3" height="16" rx="1.3" fill="currentColor"/><rect x="14.1" y="4" width="4.3" height="16" rx="1.3" fill="currentColor"/>',

    // 10-11. NEXT / PREV (Icons.java:194) — double filled triangles!
    next: '<path d="M2.2 5.6L12 12L2.2 18.4ZM11.8 5.6L21.6 12L11.8 18.4Z" fill="currentColor" stroke="currentColor" stroke-width="1.1" stroke-linejoin="round"/>',
    prev: '<g transform="translate(24,0) scale(-1,1)"><path d="M2.2 5.6L12 12L2.2 18.4ZM11.8 5.6L21.6 12L11.8 18.4Z" fill="currentColor" stroke="currentColor" stroke-width="1.1" stroke-linejoin="round"/></g>',

    // 12-13. STAR / STAR_FILL (Icons.java:203)
    star: buildStar(false),
    starFill: buildStar(true),

    // 14. MORE (Icons.java:216)
    more: '<circle cx="4.6" cy="12" r="1.9" fill="currentColor"/><circle cx="12" cy="12" r="1.9" fill="currentColor"/><circle cx="19.4" cy="12" r="1.9" fill="currentColor"/>',

    // 15. LYRICS (Icons.java:223) — speech bubble with quote marks
    lyrics: '<rect x="3" y="3.6" width="18" height="13.4" rx="4.5" ' + S + ' stroke-width="1.7"/>'
      + '<path d="M7.6 16.2L7.2 21L12.4 16.2Z" fill="currentColor"/>'
      + '<circle cx="9.2" cy="10.1" r="1.6" fill="currentColor"/><circle cx="14.8" cy="10.1" r="1.6" fill="currentColor"/>'
      + '<line x1="10.6" y1="10.1" x2="9.6" y2="13" ' + S + ' stroke-width="1.3"/>'
      + '<line x1="16.2" y1="10.1" x2="15.2" y2="13" ' + S + ' stroke-width="1.3"/>',

    // 16. SHUFFLE (Icons.java:239)
    shuffle: '<path d="M3 17H6.5C11 17 12.5 7 17 7H20.5M3 7H6.5C8.6 7 9.9 9.2 10.9 11.2M13.1 12.8C14.1 14.8 15.4 17 17 17H20.5M18 4.4L20.8 7L18 9.6M18 14.4L20.8 17L18 19.6" ' + S + ' stroke-width="1.8"/>',

    // 17. LIST (Icons.java:251)
    list: '<circle cx="4.4" cy="6" r="1.4" fill="currentColor"/><circle cx="4.4" cy="12" r="1.4" fill="currentColor"/><circle cx="4.4" cy="18" r="1.4" fill="currentColor"/>'
      + '<line x1="8.6" y1="6" x2="20.6" y2="6" ' + S + ' stroke-width="1.8"/><line x1="8.6" y1="12" x2="20.6" y2="12" ' + S + ' stroke-width="1.8"/><line x1="8.6" y1="18" x2="20.6" y2="18" ' + S + ' stroke-width="1.8"/>',

    // 18-19. CHEVRON / BACK (Icons.java:258, 264)
    chevron: '<path d="M9.2 5L16 12L9.2 19" ' + S + ' stroke-width="2"/>',
    chevronRight: '<path d="M9.2 5L16 12L9.2 19" ' + S + ' stroke-width="2"/>',
    chevronLeft: '<path d="M15.2 4.6L7.8 12L15.2 19.4" ' + S + ' stroke-width="2.4"/>',
    back: '<path d="M15.2 4.6L7.8 12L15.2 19.4" ' + S + ' stroke-width="2.4"/>',
    chevronDown: '<path d="M5 9.2L12 16L19 9.2" ' + S + ' stroke-width="2"/>',

    // 20. CHECK (Icons.java:270)
    check: '<path d="M4.4 12.6L9.4 17.6L19.6 6.6" ' + S + ' stroke-width="2.2"/>',

    // 21 & 38. REPEAT / REPEAT_ONE (Icons.java:276)
    repeat: '<path d="M4 12.5V10C4 8.3 5.3 7 7 7H19.5M17 4.5L19.5 7L17 9.5M20 11.5V14C20 15.7 18.7 17 17 17H4.5M7 14.5L4.5 17L7 19.5" ' + S + ' stroke-width="1.8"/>',
    repeat1: '<path d="M4 12.5V10C4 8.3 5.3 7 7 7H19.5M17 4.5L19.5 7L17 9.5M20 11.5V14C20 15.7 18.7 17 17 17H4.5M7 14.5L4.5 17L7 19.5" ' + S + ' stroke-width="1.8"/><text x="12" y="14.6" text-anchor="middle" font-size="7.5" font-weight="800" fill="currentColor">1</text>',

    // 22. DEVICE (Icons.java:292) — speaker tower
    device: '<rect x="5.5" y="2.5" width="13" height="19" rx="2.8" ' + S + ' stroke-width="1.8"/><circle cx="12" cy="14.6" r="3.4" ' + S + ' stroke-width="1.8"/><circle cx="12" cy="6.8" r="1.3" fill="currentColor"/>',

    // 23. NOTE / music (Icons.java:301)
    note: '<line x1="14.6" y1="3.6" x2="14.6" y2="16.4" ' + S + ' stroke-width="2.6"/><line x1="14.6" y1="3.6" x2="19.4" y2="5.6" ' + S + ' stroke-width="2.6"/><circle cx="11.4" cy="16.8" r="3.4" fill="currentColor"/>',
    music: '<line x1="14.6" y1="3.6" x2="14.6" y2="16.4" ' + S + ' stroke-width="2.6"/><line x1="14.6" y1="3.6" x2="19.4" y2="5.6" ' + S + ' stroke-width="2.6"/><circle cx="11.4" cy="16.8" r="3.4" fill="currentColor"/>',

    // 24. CLOCK (Icons.java:309)
    clock: '<circle cx="12" cy="12" r="9.2" ' + S + ' stroke-width="1.8"/><path d="M12 6.8V12L15.6 14.2" ' + S + ' stroke-width="1.8"/>',

    // 25-26. HEART / HEART_FILL (Icons.java:316)
    heart: '<path d="M12 20.4C5 15.6 2.4 12.2 2.4 8.6C2.4 5.6 4.8 3.6 7.4 3.6C9.4 3.6 11 4.8 12 6.6C13 4.8 14.6 3.6 16.6 3.6C19.2 3.6 21.6 5.6 21.6 8.6C21.6 12.2 19 15.6 12 20.4Z" ' + S + ' stroke-width="1.8"/>',
    heartFill: '<path d="M12 20.4C5 15.6 2.4 12.2 2.4 8.6C2.4 5.6 4.8 3.6 7.4 3.6C9.4 3.6 11 4.8 12 6.6C13 4.8 14.6 3.6 16.6 3.6C19.2 3.6 21.6 5.6 21.6 8.6C21.6 12.2 19 15.6 12 20.4Z" fill="currentColor"/>',

    // 27. GLOBE (Icons.java:329)
    globe: '<circle cx="12" cy="12" r="9.2" ' + S + ' stroke-width="1.7"/><ellipse cx="12" cy="12" rx="4" ry="9.2" ' + S + ' stroke-width="1.7"/><line x1="3" y1="12" x2="21" y2="12" ' + S + ' stroke-width="1.7"/>',

    // 28. APPEARANCE (Icons.java:337) — tilted paintbrush
    appearance: '<path d="M14.5 3.4L20.6 9.5L11.5 18.6L5.4 12.5Z" ' + S + ' stroke-width="1.7"/>'
      + '<path d="M5.6 15.2L8.8 18.4C7.6 20.4 5 21.2 3 21C3.6 19.4 3.4 16.8 5.6 15.2Z" fill="currentColor"/>',

    // 29. CONTENT (Icons.java:348) — 2 stacked horizontal cards
    content: '<rect x="3.4" y="4" width="17.2" height="6.4" rx="1.8" ' + S + ' stroke-width="1.8"/><rect x="3.4" y="13.6" width="17.2" height="6.4" rx="1.8" ' + S + ' stroke-width="1.8"/>',

    // 30. WAVE (Icons.java:354) — 6 waveform bars (BitPerfect Assist!)
    wave: buildWave(),
    sparkle: buildWave(),

    // 31. DOWNLOAD (Icons.java:363)
    download: '<circle cx="12" cy="12" r="9.2" ' + S + ' stroke-width="1.8"/><line x1="12" y1="6.8" x2="12" y2="16" ' + S + ' stroke-width="1.8"/><path d="M8.4 12.6L12 16.2L15.6 12.6" ' + S + ' stroke-width="1.8"/>',

    // 32. STORAGE (Icons.java:371) — filled drive chassis
    storage: '<rect x="2.6" y="11" width="18.8" height="9.4" rx="2.6" fill="currentColor"/><path d="M5.4 4H18.6L21.2 10H2.8Z" fill="currentColor" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/>',

    // 33. INFO (Icons.java:379)
    info: '<circle cx="12" cy="12" r="9.2" ' + S + ' stroke-width="1.8"/><line x1="12" y1="11" x2="12" y2="16.6" ' + S + ' stroke-width="2.1"/><circle cx="12" cy="7.6" r="1.3" fill="currentColor"/>',

    // 34. LOGOUT (Icons.java:388)
    logout: '<path d="M10 3.6H5.6C4.4 3.6 3.6 4.4 3.6 5.6V18.4C3.6 19.6 4.4 20.4 5.6 20.4H10M9.6 12H20.4M16.4 8L20.4 12L16.4 16" ' + S + ' stroke-width="1.8"/>',

    // 35. ALBUM (Icons.java:397)
    album: '<circle cx="12" cy="12" r="9.2" ' + S + ' stroke-width="1.8"/><circle cx="12" cy="12" r="3" ' + S + ' stroke-width="1.8"/><circle cx="12" cy="12" r="0.9" fill="currentColor"/>',

    // 36. ARTIST (Icons.java:405)
    artist: '<circle cx="12" cy="8" r="4.2" ' + S + ' stroke-width="1.8"/><path d="M4 20.6C4.6 16.4 8 14.2 12 14.2C16 14.2 19.4 16.4 20 20.6" ' + S + ' stroke-width="1.8"/>',

    // 37. CLOSE (Icons.java:412)
    close: '<line x1="6" y1="6" x2="18" y2="18" ' + S + ' stroke-width="2.2"/><line x1="18" y1="6" x2="6" y2="18" ' + S + ' stroke-width="2.2"/>',

    // 40. HEADPHONES (Icons.java:418)
    headphones: '<path d="M4 15V12C4 7.4 7.6 3.8 12 3.8C16.4 3.8 20 7.4 20 12V15" ' + S + ' stroke-width="1.8"/><rect x="3" y="13" width="5" height="7.6" rx="2" fill="currentColor"/><rect x="16" y="13" width="5" height="7.6" rx="2" fill="currentColor"/>',

    // 41. KEY (Icons.java:428)
    key: '<circle cx="8" cy="15.6" r="4.4" ' + S + ' stroke-width="1.8"/><path d="M11.2 12.4L20.4 3.4M16.8 7L19.4 9.6M14.6 9.2L16.6 11.2" ' + S + ' stroke-width="1.8"/>',

    // 42. LINK (Icons.java:437)
    link: '<path d="M10.4 13.6C11.6 15 13.8 15.2 15.2 13.8L18.6 10.4C20 9 20 6.8 18.6 5.4C17.2 4 15 4 13.6 5.4L12.4 6.6M13.6 10.4C12.4 9 10.2 8.8 8.8 10.2L5.4 13.6C4 15 4 17.2 5.4 18.6C6.8 20 9 20 10.4 18.6L11.6 17.4" ' + S + ' stroke-width="1.9"/>',

    // 43. CHEVRON_UP (Icons.java:446)
    chevronUp: '<line x1="12" y1="20" x2="12" y2="5" ' + S + ' stroke-width="2"/><path d="M5.5 11L12 4.5L18.5 11" ' + S + ' stroke-width="2"/>',

    // 44. INFINITY (Icons.java:453)
    infinity: '<path d="M12 12C9.5 8.5 4 8.2 4 12C4 15.8 9.5 15.5 12 12C14.5 8.5 20 8.2 20 12C20 15.8 14.5 15.5 12 12" ' + S + ' stroke-width="2"/>',

    // 45. DRAG (Icons.java:461)
    drag: '<line x1="5" y1="8.5" x2="19" y2="8.5" ' + S + ' stroke-width="1.8"/><line x1="5" y1="12" x2="19" y2="12" ' + S + ' stroke-width="1.8"/><line x1="5" y1="15.5" x2="19" y2="15.5" ' + S + ' stroke-width="1.8"/>',

    // 46. SIDEBAR (Icons.java:87)
    sidebar: '<rect x="2.8" y="4.6" width="18.4" height="14.8" rx="3.6" ' + S + ' stroke-width="1.9"/><line x1="9.2" y1="5" x2="9.2" y2="19" ' + S + ' stroke-width="1.9"/>',

    // 47-48. VOLUME / VOLUME_LOW (Icons.java:50)
    volume: '<path d="M3 9H7L12 4.5V19.5L7 15H3Z" fill="currentColor" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/><path d="M16.25 9.32A3.5 3.5 0 0 1 16.25 14.68" ' + S + ' stroke-width="1.9"/><path d="M19.29 6.48A7 7 0 0 1 19.29 17.52" ' + S + ' stroke-width="1.9"/>',
    volumeLow: '<path d="M3 9H7L12 4.5V19.5L7 15H3Z" fill="currentColor" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/><path d="M16.25 9.32A3.5 3.5 0 0 1 16.25 14.68" ' + S + ' stroke-width="1.9"/>',
    mute: '<path d="M3 9H7L12 4.5V19.5L7 15H3Z" fill="currentColor" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/><path d="M16 9.5L21 14.5M21 9.5L16 14.5" ' + S + ' stroke-width="1.9"/>',

    // 49. OUTPUT (Icons.java:63)
    output: '<circle cx="12" cy="12" r="8.6" ' + S + ' stroke-width="1.9"/><path d="M10 8.2L16 12L10 15.8Z" fill="currentColor"/>',

    // 50. AOD (Icons.java:72) — crescent moon + sparkle dot
    aod: '<path d="M18.6 14.8C16.9 18.2 12.8 20.1 8.8 18.8C4.7 17.5 2.7 13 4.1 8.8C5.1 5.7 7.8 3.8 10.9 3.6C9.2 6.2 9.3 9.8 11.5 12.2C13.5 14.3 16.3 15.1 18.6 14.8Z" ' + S + ' stroke-width="1.8"/><circle cx="18.2" cy="6.4" r="1.3" fill="currentColor"/>',
    moon: '<path d="M18.6 14.8C16.9 18.2 12.8 20.1 8.8 18.8C4.7 17.5 2.7 13 4.1 8.8C5.1 5.7 7.8 3.8 10.9 3.6C9.2 6.2 9.3 9.8 11.5 12.2C13.5 14.3 16.3 15.1 18.6 14.8Z" ' + S + ' stroke-width="1.8"/><circle cx="18.2" cy="6.4" r="1.3" fill="currentColor"/>',

    // 52-53. EARBUDS / DAC & Image-1 Desktop Audio Icons
    earbuds: '<circle cx="7.4" cy="6.4" r="2.7" ' + S + ' stroke-width="1.65"/><circle cx="7.4" cy="6.4" r="0.8" fill="currentColor"/>'
      + '<circle cx="16.6" cy="6.4" r="2.7" ' + S + ' stroke-width="1.65"/><circle cx="16.6" cy="6.4" r="0.8" fill="currentColor"/>'
      + '<path d="M9.1 8.8V16.8C9.1 19 14.9 19 14.9 16.8V8.8" ' + S + ' stroke-width="1.6"/>',
    earphones: '<circle cx="7.4" cy="6.4" r="2.7" ' + S + ' stroke-width="1.65"/><circle cx="7.4" cy="6.4" r="0.8" fill="currentColor"/>'
      + '<circle cx="16.6" cy="6.4" r="2.7" ' + S + ' stroke-width="1.65"/><circle cx="16.6" cy="6.4" r="0.8" fill="currentColor"/>'
      + '<path d="M9.1 8.8V16.8C9.1 19 14.9 19 14.9 16.8V8.8" ' + S + ' stroke-width="1.6"/>',
    dac: '<rect x="3" y="5.5" width="18" height="13" rx="2.2" ' + S + ' stroke-width="1.75"/>'
      + '<rect x="5.4" y="8" width="6.2" height="3.2" rx="0.8" ' + S + ' stroke-width="1.35"/>'
      + '<circle cx="7.4" cy="14.6" r="1.2" ' + S + ' stroke-width="1.35"/>'
      + '<circle cx="15.8" cy="12.6" r="2.3" ' + S + ' stroke-width="1.55"/>',
    displayAudio: '<rect x="3" y="4" width="18" height="11.8" rx="2" ' + S + ' stroke-width="1.75"/>'
      + '<line x1="12" y1="15.8" x2="12" y2="19.6" ' + S + ' stroke-width="1.75"/>'
      + '<line x1="7.5" y1="19.8" x2="16.5" y2="19.8" ' + S + ' stroke-width="1.85"/>',
    pebble: '<circle cx="12" cy="11.2" r="7.4" ' + S + ' stroke-width="1.7"/>'
      + '<circle cx="12" cy="11.2" r="4" ' + S + ' stroke-width="1.45"/>'
      + '<circle cx="12" cy="11.2" r="1.3" fill="currentColor"/>'
      + '<path d="M6.8 19.8H17.2" ' + S + ' stroke-width="1.85"/>',
    pebbleRgb: '<circle cx="12" cy="11.2" r="7.6" ' + S + ' stroke-width="1.75"/>'
      + '<circle cx="12" cy="11.2" r="5.5" ' + S + ' stroke-width="1.25"/>'
      + '<circle cx="12" cy="11.2" r="2.9" ' + S + ' stroke-width="1.4"/>'
      + '<path d="M6.8 19.8H17.2" ' + S + ' stroke-width="1.85"/>',
    pebbleNova: '<circle cx="12" cy="8.8" r="5.6" ' + S + ' stroke-width="1.7"/>'
      + '<circle cx="12" cy="8.8" r="2.6" ' + S + ' stroke-width="1.35"/>'
      + '<line x1="12" y1="14.4" x2="12" y2="20.2" ' + S + ' stroke-width="1.7"/>'
      + '<line x1="7.6" y1="20.4" x2="16.4" y2="20.4" ' + S + ' stroke-width="1.85"/>',
    edifierClassic: '<rect x="5.8" y="2.6" width="12.4" height="18.8" rx="1.6" ' + S + ' stroke-width="1.7"/>'
      + '<circle cx="12" cy="7.5" r="1.8" ' + S + ' stroke-width="1.45"/>'
      + '<circle cx="12" cy="15" r="3.5" ' + S + ' stroke-width="1.55"/><circle cx="12" cy="15" r="1.1" fill="currentColor"/>',
    edifierAngled: '<path d="M9.4 2.8H17.4V21.2H5.8Z" ' + S + ' stroke-width="1.7"/>'
      + '<circle cx="12.7" cy="8.2" r="1.7" ' + S + ' stroke-width="1.4"/>'
      + '<circle cx="11.9" cy="15.4" r="3.1" ' + S + ' stroke-width="1.5"/><circle cx="11.9" cy="15.4" r="1.0" fill="currentColor"/>',
    edifierMonitor: '<rect x="5.4" y="2.6" width="13.2" height="18.8" rx="1.2" ' + S + ' stroke-width="1.7"/>'
      + '<circle cx="12" cy="7.5" r="2.2" ' + S + ' stroke-width="1.35"/><circle cx="12" cy="7.5" r="0.8" fill="currentColor"/>'
      + '<circle cx="12" cy="15.2" r="3.6" ' + S + ' stroke-width="1.55"/><circle cx="12" cy="15.2" r="1.1" fill="currentColor"/>',
    edifierG2000: '<path d="M7.2 4.2H16.8L19.4 8.2V18.8H4.6V8.2Z" ' + S + ' stroke-width="1.7"/>'
      + '<circle cx="12" cy="12.4" r="3.6" ' + S + ' stroke-width="1.55"/><circle cx="12" cy="12.4" r="1.4" ' + S + ' stroke-width="1.3"/>'
      + '<line x1="6.2" y1="20.4" x2="17.8" y2="20.4" ' + S + ' stroke-width="1.7"/>',
    fiioK11: '<rect x="2.8" y="7.5" width="18.4" height="9.8" rx="1.8" ' + S + ' stroke-width="1.7"/>'
      + '<rect x="5" y="10.6" width="6.2" height="3.6" rx="0.8" ' + S + ' stroke-width="1.3"/>'
      + '<circle cx="13.1" cy="12.4" r="0.8" fill="currentColor"/>'
      + '<circle cx="16.9" cy="12.4" r="2" ' + S + ' stroke-width="1.5"/>',
    fiioK7: '<rect x="2.8" y="6.2" width="18.4" height="12" rx="2" ' + S + ' stroke-width="1.7"/>'
      + '<circle cx="6.2" cy="10.2" r="1" fill="currentColor"/><circle cx="6.2" cy="14.4" r="1" fill="currentColor"/>'
      + '<circle cx="9.8" cy="12.3" r="1.1" ' + S + ' stroke-width="1.35"/>'
      + '<circle cx="16.2" cy="12.3" r="2.4" ' + S + ' stroke-width="1.55"/>',
    ifiZenDac: '<path d="M6.4 7H17.6C20 7 21.4 9.6 20.9 13L20.1 16.1C19.7 17.3 18.4 17.8 17 17.8H7C5.6 17.8 4.3 17.3 3.9 16.1L3.1 13C2.6 9.6 4 7 6.4 7Z" ' + S + ' stroke-width="1.7"/>'
      + '<circle cx="7.2" cy="12.5" r="1.1" ' + S + ' stroke-width="1.35"/>'
      + '<circle cx="10.4" cy="12.5" r="1.1" ' + S + ' stroke-width="1.35"/>'
      + '<circle cx="15.8" cy="12.5" r="2.5" ' + S + ' stroke-width="1.55"/>',
    toppingDx3: '<rect x="2.8" y="6.2" width="18.4" height="12" rx="2" ' + S + ' stroke-width="1.7"/>'
      + '<rect x="5.2" y="9" width="5" height="4.4" rx="0.8" ' + S + ' stroke-width="1.35"/>'
      + '<circle cx="7.7" cy="15.6" r="1" fill="currentColor"/>'
      + '<circle cx="16.2" cy="12.2" r="2.4" ' + S + ' stroke-width="1.55"/>',
    override: '<rect x="3.2" y="6" width="10.2" height="12" rx="2.2" ' + S + ' stroke-width="1.7"/>'
      + '<path d="M12.5 12H20.5M17.2 8.6L20.6 12L17.2 15.4" ' + S + ' stroke-width="1.85"/>',
    devicePhone: '<rect x="6.8" y="2.6" width="10.4" height="18.8" rx="2.5" ' + S + ' stroke-width="1.75"/>'
      + '<rect x="10.3" y="4.4" width="3.4" height="1" rx="0.5" fill="currentColor"/>'
      + '<line x1="9.8" y1="19.2" x2="14.2" y2="19.2" ' + S + ' stroke-width="1.4"/>',
    deviceFoldable: '<rect x="3.2" y="4.2" width="17.6" height="15.6" rx="2.3" ' + S + ' stroke-width="1.75"/>'
      + '<line x1="12" y1="4.4" x2="12" y2="19.6" ' + S + ' stroke-width="1.25"/>'
      + '<rect x="11.1" y="3.3" width="1.8" height="1.7" rx="0.6" fill="currentColor"/>'
      + '<rect x="11.1" y="19" width="1.8" height="1.7" rx="0.6" fill="currentColor"/>'
      + '<circle cx="17.8" cy="6.2" r="0.7" fill="currentColor"/>',
    deviceTablet: '<rect x="2.8" y="4.8" width="18.4" height="14.4" rx="2.2" ' + S + ' stroke-width="1.75"/>'
      + '<circle cx="12" cy="6.5" r="0.65" fill="currentColor"/>'
      + '<line x1="9.5" y1="17.3" x2="14.5" y2="17.3" ' + S + ' stroke-width="1.3"/>',
    devicePc: '<rect x="2.8" y="3.6" width="18.4" height="12.4" rx="2.1" ' + S + ' stroke-width="1.75"/>'
      + '<line x1="12" y1="16" x2="12" y2="19.6" ' + S + ' stroke-width="1.75"/>'
      + '<line x1="7.6" y1="20" x2="16.4" y2="20" ' + S + ' stroke-width="1.75"/>',

    // 58. VIDEO (Icons.java:663)
    video: '<rect x="2.8" y="4.8" width="18.4" height="14.4" rx="3.2" ' + S + ' stroke-width="1.8"/><path d="M10 8.8L15.6 12L10 15.2Z" fill="currentColor" stroke="currentColor" stroke-width="1" stroke-linejoin="round"/>',

    // 59. RECAP (Icons.java:674) — 3 filled rounded bars
    recap: '<rect x="4" y="12.6" width="3.2" height="7" rx="1.4" fill="currentColor"/><rect x="10.4" y="7.8" width="3.2" height="11.8" rx="1.4" fill="currentColor"/><rect x="16.8" y="4.4" width="3.2" height="15.2" rx="1.4" fill="currentColor"/>',

    // 60. YTM (Icons.java:682) — concentric double circle + play
    ytm: '<circle cx="12" cy="12" r="9.2" ' + S + ' stroke-width="1.8"/><circle cx="12" cy="12" r="5.6" ' + S + ' stroke-width="1.8"/><path d="M10.4 9.4L15.2 12L10.4 14.6Z" fill="currentColor"/>',

    // 61. SLIDERS / eq (Icons.java:692) — 3 horizontal faders with filled circles
    sliders: '<line x1="3.5" y1="7" x2="20.5" y2="7" ' + S + ' stroke-width="1.8"/><line x1="3.5" y1="12" x2="20.5" y2="12" ' + S + ' stroke-width="1.8"/><line x1="3.5" y1="17" x2="20.5" y2="17" ' + S + ' stroke-width="1.8"/><circle cx="8.5" cy="7" r="2.2" fill="currentColor"/><circle cx="15.5" cy="12" r="2.2" fill="currentColor"/><circle cx="10.5" cy="17" r="2.2" fill="currentColor"/>',
    eq: '<line x1="3.5" y1="7" x2="20.5" y2="7" ' + S + ' stroke-width="1.8"/><line x1="3.5" y1="12" x2="20.5" y2="12" ' + S + ' stroke-width="1.8"/><line x1="3.5" y1="17" x2="20.5" y2="17" ' + S + ' stroke-width="1.8"/><circle cx="8.5" cy="7" r="2.2" fill="currentColor"/><circle cx="15.5" cy="12" r="2.2" fill="currentColor"/><circle cx="10.5" cy="17" r="2.2" fill="currentColor"/>',

    // 62. PLAYLIST_GO (Icons.java:704)
    playlistGo: '<line x1="3.5" y1="6.5" x2="14.5" y2="6.5" ' + S + ' stroke-width="1.85"/><line x1="3.5" y1="11.5" x2="12" y2="11.5" ' + S + ' stroke-width="1.85"/><line x1="3.5" y1="16.5" x2="10.5" y2="16.5" ' + S + ' stroke-width="1.85"/><line x1="14" y1="14.5" x2="20.4" y2="14.5" ' + S + ' stroke-width="1.85"/><path d="M17.4 11.4L20.6 14.5L17.4 17.6" ' + S + ' stroke-width="1.85"/>',

    // 63. SPOTIFY (Icons.java:715)
    spotify: '<circle cx="12" cy="12" r="9.6" ' + S + ' stroke-width="1.8"/><path d="M6.8 9.5Q12 7.6 17.5 10.1" ' + S + ' stroke-width="1.85"/><path d="M7.7 12.6Q12 11.1 16.4 13.1" ' + S + ' stroke-width="1.65"/><path d="M8.7 15.5Q12 14.4 15.3 16" ' + S + ' stroke-width="1.5"/>',

    // Unified playlist (uses LIST in Android Sidebar/Library; keep clean alias)
    unified: '<circle cx="4.4" cy="6" r="1.4" fill="currentColor"/><circle cx="4.4" cy="12" r="1.4" fill="currentColor"/><circle cx="4.4" cy="18" r="1.4" fill="currentColor"/><line x1="8.6" y1="6" x2="20.6" y2="6" ' + S + ' stroke-width="1.8"/><line x1="8.6" y1="12" x2="20.6" y2="12" ' + S + ' stroke-width="1.8"/><line x1="8.6" y1="18" x2="20.6" y2="18" ' + S + ' stroke-width="1.8"/>',

    // PC utility & macOS 26 Music UI + hardware Bluetooth device icons
    filterSort: '<line x1="4" y1="6.5" x2="20" y2="6.5" ' + S + ' stroke-width="1.8"/><line x1="6.5" y1="12" x2="17.5" y2="12" ' + S + ' stroke-width="1.8"/><line x1="9.5" y1="17.5" x2="14.5" y2="17.5" ' + S + ' stroke-width="1.8"/>',
    pipToggle: '<rect x="3" y="4.5" width="18" height="15" rx="2.6" ' + S + ' stroke-width="1.75"/><rect x="11.2" y="11" width="7.2" height="5.6" rx="1.4" fill="currentColor"/>',
    speaker: '<rect x="5" y="2.8" width="14" height="18.4" rx="2.8" ' + S + ' stroke-width="1.75"/><circle cx="12" cy="7.2" r="1.4" fill="currentColor"/><circle cx="12" cy="14.5" r="3.4" ' + S + ' stroke-width="1.65"/><circle cx="12" cy="14.5" r="1.1" fill="currentColor"/>',
    prism: '<polygon points="12,3.4 21,19.4 3,19.4" ' + S + ' stroke-width="1.85"/><line x1="12" y1="3.4" x2="14.8" y2="19.4" ' + S + ' stroke-width="1.2"/>',
    airplay: '<path d="M5.5 16.5H4.8A2.2 2.2 0 0 1 2.6 14.3V6.8A2.2 2.2 0 0 1 4.8 4.6H19.2A2.2 2.2 0 0 1 21.4 6.8V14.3A2.2 2.2 0 0 1 19.2 16.5H18.5" ' + S + ' stroke-width="1.75"/><path d="M12 14.2L17.2 20H6.8Z" fill="currentColor"/>',
    airpodsClassic: '<path d="M7.1 5.1C4 5.1 3 7.6 3.7 9.8C4.2 11.2 5.7 11.4 6.8 11.2L6.9 19.3C6.9 20.5 8.9 20.5 8.9 19.3L9.1 8.2C9.2 6.1 8.3 5.1 7.1 5.1Z" ' + S + ' stroke-width="1.5"/>'
      + '<path d="M16.9 5.1C20 5.1 21 7.6 20.3 9.8C19.8 11.2 18.3 11.4 17.2 11.2L17.1 19.3C17.1 20.5 15.1 20.5 15.1 19.3L14.9 8.2C14.8 6.1 15.7 5.1 16.9 5.1Z" ' + S + ' stroke-width="1.5"/>',
    airpodsGen3: '<path d="M6.8 5.1C3.9 5.3 3 7.9 3.8 10.2C4.4 11.7 6.1 11.7 7.2 11.4L7.9 17.8C8.1 19 9.9 18.8 9.8 17.5L9.4 10.6C9.5 7.2 8.5 5 6.8 5.1Z" ' + S + ' stroke-width="1.5"/>'
      + '<path d="M17.2 5.1C20.1 5.3 21 7.9 20.2 10.2C19.6 11.7 17.9 11.7 16.8 11.4L16.1 17.8C15.9 19 14.1 18.8 14.2 17.5L14.6 10.6C14.5 7.2 15.5 5 17.2 5.1Z" ' + S + ' stroke-width="1.5"/>',
    airpodsPro: '<path d="M5.2 6C8.8 5.4 10.5 7.2 10 10.6L9.2 18C9 19.2 7.1 19 7.1 17.8L7.2 12.1C5.6 12.1 4.4 11.3 4.3 9.9Z" ' + S + ' stroke-width="1.55"/><path d="M4.5 6.6C1.7 6.8 1.6 11.4 4.4 11.2" ' + S + ' stroke-width="1.5"/><path d="M18.8 6C15.2 5.4 13.5 7.2 14 10.6L14.8 18C15 19.2 16.9 19 16.9 17.8L16.8 12.1C18.4 12.1 19.6 11.3 19.7 9.9Z" ' + S + ' stroke-width="1.55"/><path d="M19.5 6.6C22.3 6.8 22.4 11.4 19.6 11.2" ' + S + ' stroke-width="1.5"/>',
    airpodsMax: '<path d="M5.3 8.8C5.3 4.3 8 3 12 3C16 3 18.7 4.3 18.7 8.8" ' + S + ' stroke-width="1.65"/><line x1="5.4" y1="8.8" x2="5.4" y2="12" ' + S + ' stroke-width="1.3"/><line x1="18.6" y1="8.8" x2="18.6" y2="12" ' + S + ' stroke-width="1.3"/><rect x="3" y="12" width="4.8" height="8.6" rx="2" ' + S + ' stroke-width="1.55"/><rect x="16.2" y="12" width="4.8" height="8.6" rx="2" ' + S + ' stroke-width="1.55"/>',
    sonyXm: '<path d="M5 10C5 4.4 7.8 3 12 3C16.2 3 19 4.4 19 10" ' + S + ' stroke-width="1.85"/><rect x="2.8" y="12" width="4.8" height="8.6" rx="2.4" ' + S + ' stroke-width="1.6"/><rect x="16.4" y="12" width="4.8" height="8.6" rx="2.4" ' + S + ' stroke-width="1.6"/>',
    budsPro: '<circle cx="7" cy="11.5" r="3.6" ' + S + ' stroke-width="1.6"/><line x1="7" y1="15.1" x2="7.6" y2="20" ' + S + ' stroke-width="1.6"/><circle cx="17" cy="11.5" r="3.6" ' + S + ' stroke-width="1.6"/><line x1="17" y1="15.1" x2="16.4" y2="20" ' + S + ' stroke-width="1.6"/>',
    nothingEar: '<path d="M4.9 5.8C8.1 5 10.4 6.8 10.3 10.6L10.3 18.6C10.3 19.8 6.7 19.8 6.7 18.6L6.7 11.6C5 11.6 4 10.4 4 8.6Z" ' + S + ' stroke-width="1.5"/><path d="M19.1 5.8C15.9 5 13.6 6.8 13.7 10.6L13.7 18.6C13.7 19.8 17.3 19.8 17.3 18.6L17.3 11.6C19 11.6 20 10.4 20 8.6Z" ' + S + ' stroke-width="1.5"/><rect x="7.8" y="12.3" width="1.4" height="4.2" rx="0.6" ' + S + ' stroke-width="1"/><rect x="14.8" y="12.3" width="1.4" height="4.2" rx="0.6" ' + S + ' stroke-width="1"/>',
    marshall: '<path d="M5.2 9.8C5.2 4.6 8.1 3.1 12 3.1C15.9 3.1 18.8 4.6 18.8 9.8" ' + S + ' stroke-width="1.7"/><rect x="2.7" y="12.5" width="5.4" height="7.6" rx="1.4" ' + S + ' stroke-width="1.6"/><rect x="15.9" y="12.5" width="5.4" height="7.6" rx="1.6"/><circle cx="5.4" cy="16.3" r="0.9" fill="currentColor"/><circle cx="18.6" cy="16.3" r="0.9" fill="currentColor"/>',
    plus: '<line x1="12" y1="5" x2="12" y2="19" ' + S + ' stroke-width="2.1"/><line x1="5" y1="12" x2="19" y2="12" ' + S + ' stroke-width="2.1"/>',
    trash: '<path d="M4 7h16M9 7V4.5h6V7M6.5 7l1 13h9l1-13" ' + S + ' stroke-width="1.8"/>',
    folder: '<path d="M3.5 6.5A2 2 0 0 1 5.5 4.5h4.2l2 2h6.8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z" ' + S + ' stroke-width="1.8"/>',
    edit: '<path d="M15.5 4.5L19.5 8.5L8.5 19.5H4.5V15.5Z" ' + S + ' stroke-width="1.8"/>',
    refresh: '<path d="M20 12a8 8 0 1 1-2.3-5.6L20 8.5M20 4v4.5h-4.5" ' + S + ' stroke-width="1.9"/>',
    winMin: '<line x1="5" y1="12" x2="19" y2="12" ' + S + ' stroke-width="1.8"/>',
    winMax: '<rect x="5.5" y="5.5" width="13" height="13" rx="2" ' + S + ' stroke-width="1.7"/>',
    winRestore: '<rect x="5" y="7.5" width="10.5" height="10.5" rx="1.8" ' + S + ' stroke-width="1.65"/><path d="M8.5 7.5V6.2A1.7 1.7 0 0 1 10.2 4.5H17.8A1.7 1.7 0 0 1 19.5 6.2V13.8A1.7 1.7 0 0 1 17.8 15.5H15.5" ' + S + ' stroke-width="1.65"/>',
    winClose: '<line x1="6" y1="6" x2="18" y2="18" ' + S + ' stroke-width="2.0"/><line x1="18" y1="6" x2="6" y2="18" ' + S + ' stroke-width="2.0"/>'
  };

  function deviceIconForName(name, kind) {
    var n = String(name || '').toLowerCase();
    var k = String(kind || '').toLowerCase();
    if (!n && !k) return 'device';

    // Desktop DACs (Image 1 specific models before generic dac)
    if (n.indexOf('fiio k11') >= 0 || (n.indexOf('fiio') >= 0 && n.indexOf('k11') >= 0)) return 'fiioK11';
    if (n.indexOf('fiio k7') >= 0 || (n.indexOf('fiio') >= 0 && n.indexOf('k7') >= 0)) return 'fiioK7';
    if (n.indexOf('zen dac') >= 0 || n.indexOf('ifi ') >= 0 || n.indexOf('ifi-') >= 0) return 'ifiZenDac';
    if (n.indexOf('dx3') >= 0 || n.indexOf('topping') >= 0) return 'toppingDx3';

    // Desktop Speakers (Creative Pebble & Edifier variants from Image 1)
    if (n.indexOf('pebble nova') >= 0) return 'pebbleNova';
    if (n.indexOf('pebble se') >= 0 || n.indexOf('pebble pro') >= 0 || n.indexOf('pebble x') >= 0) return 'pebbleRgb';
    if (n.indexOf('pebble') >= 0) return 'pebble';
    if (n.indexOf('g2000') >= 0) return 'edifierG2000';
    if (n.indexOf('r1700') >= 0 || n.indexOf('r1850') >= 0 || n.indexOf('r2000') >= 0) return 'edifierAngled';
    if (n.indexOf('mr3') >= 0 || n.indexOf('mr4') >= 0 || n.indexOf('mr5') >= 0 || n.indexOf('m60') >= 0) return 'edifierMonitor';
    if (n.indexOf('r1280') >= 0 || n.indexOf('edifier') >= 0) return 'edifierClassic';

    // Display Audio / Monitors
    if (n.indexOf('display audio') >= 0 || n.indexOf('displayport') >= 0 || k === 'hdmi') return 'displayAudio';

    // AirPods lineup (Image 1 + Max 2 / 5)
    if (n.indexOf('airpods max') >= 0 || n.indexOf('에어팟 맥스') >= 0) return 'airpodsMax';
    if (n.indexOf('airpods pro') >= 0 || n.indexOf('에어팟 프로') >= 0) return 'airpodsPro';
    if (n.indexOf('airpods 3') >= 0 || n.indexOf('airpods (3') >= 0 || n.indexOf('airpods 4') >= 0 || n.indexOf('airpods 5') >= 0 || n.indexOf('에어팟 3') >= 0 || n.indexOf('에어팟 4') >= 0 || n.indexOf('에어팟 5') >= 0) return 'airpodsGen3';
    if (n.indexOf('airpods') >= 0 || n.indexOf('에어팟') >= 0) return 'airpodsClassic';

    if (n.indexOf('nothing') >= 0 && n.indexOf('headphone') < 0) return 'nothingEar';
    if (n.indexOf('marshall') >= 0) return 'marshall';
    if (n.indexOf('wh-') >= 0 || n.indexOf('quietcomfort') >= 0 || n.indexOf('momentum') >= 0 || n.indexOf('px7') >= 0 || n.indexOf('px8') >= 0 || n.indexOf('beoplay h') >= 0 || n.indexOf('studio pro') >= 0 || n.indexOf('sennheiser') >= 0 || n.indexOf('bose') >= 0 || n.indexOf('hyperx') >= 0 || n.indexOf('steelseries') >= 0 || n.indexOf('arctis') >= 0 || n.indexOf('razer') >= 0) return 'sonyXm';
    if (k === 'headphones' || k === 'headset' || n.indexOf('headphone') >= 0 || n.indexOf('headset') >= 0 || n.indexOf('헤드폰') >= 0 || n.indexOf('헤드셋') >= 0) return 'headphones';
    if (n.indexOf('buds') >= 0 || n.indexOf('버즈') >= 0 || n.indexOf('wf-') >= 0 || n.indexOf('enco') >= 0 || n.indexOf('freebuds') >= 0 || n.indexOf('tws') >= 0 || n.indexOf('pi8') >= 0 || n.indexOf('beoplay e') >= 0 || n.indexOf('linkbuds') >= 0 || n.indexOf('pixel buds') >= 0 || n.indexOf('ear (') >= 0 || n.indexOf('이어폰') >= 0 || n.indexOf('earphone') >= 0) return 'earphones';
    if (k === 'dac' || n.indexOf('dac') >= 0 || n.indexOf('fiio') >= 0 || n.indexOf('moondrop') >= 0 || n.indexOf('dragonfly') >= 0) return 'dac';
    if (k === 'speaker' || n.indexOf('speaker') >= 0 || n.indexOf('스피커') >= 0 || n.indexOf('realtek') >= 0) return 'speaker';
    return 'speaker';
  }

  function connectDeviceIcon(name, type, formFactor) {
    var ff = String(formFactor || '').trim().toLowerCase();
    if (ff === 'foldable') return 'deviceFoldable';
    if (ff === 'tablet') return 'deviceTablet';
    if (ff === 'pc' || ff === 'computer' || ff === 'desktop') return 'devicePc';
    if (ff === 'phone' || ff === 'smartphone') return 'devicePhone';

    var n = String(name || '').toLowerCase();
    var t = String(type || '').toLowerCase();
    if (/z\s*fold|z\s*flip|\bfold\b|\bflip\b|sm-f9|sm-f7|sm-w9|find n|mate x|magic v|mix fold|razr|phantom v|폴드|플립/.test(n)) {
      return 'deviceFoldable';
    }
    if (t === 'tablet' || /ipad|galaxy tab|tab s|tab a|sm-x|sm-t|xiaomi pad|matepad|tablet|태블릿/.test(n)) {
      return 'deviceTablet';
    }
    if (t === 'computer' || /prism pc|windows|macbook|imac|desktop|laptop|\bpc\b|web player/.test(n)) {
      return 'devicePc';
    }
    if (t === 'smartphone' || /iphone|galaxy s|galaxy a|pixel|sm-s|sm-a|sm-g|prism android|android|\bphone\b|휴대전화/.test(n)) {
      return 'devicePhone';
    }
    return deviceIconForName(name, type);
  }

  window.Icons = {
    svg: function (name, cls) {
      var d = P[name] || P.note;
      return '<svg viewBox="0 0 24 24"' + (cls ? ' class="' + cls + '"' : '') + ' aria-hidden="true">' + d + '</svg>';
    },
    deviceIconForName: deviceIconForName,
    connectDeviceIcon: connectDeviceIcon,
    keys: function () { return Object.keys(P); }
  };
})();

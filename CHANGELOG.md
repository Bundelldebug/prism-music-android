# Changelog

All notable changes to Prism are documented in this file.

Versions follow Prism's scheme: the `9.5.x` line evolved into the `9.5 A1xx` series (Android-first releases). Android and Windows PC ship from this single repository. Detailed narratives for selected releases live in the README's *What's New* section.

## [9.5 A1D1] — 2026-12-07

- PC version alignment fixes
- Android-style Light NowPlaying on PC
- Security hardening

## [9.5 A1C8] — 2026-12-07

- Android style "9–13s" UI updates
- TIDAL `eventSender` fix
- PC Override routing fix

## [9.5 A1C7] — 2026-12-07

- **TIDAL support added** (web integration + device queries)
- Local Music Share over Override
- Full pagination for library lists
- Spotify regional language support

## [9.5 A1C6] — 2026-12-07

- Reduced background battery and CPU usage (Android & PC)

## [9.5 A1C5] — 2026-12-06

- Fixed long ads on first YouTube Music play
- Fixed Override receive-side playback
- Zero-config security hardening

## [9.5 A1C4] — 2026-12-06

- Fixed Spotify 404 after VPN disconnect
- Fixed YouTube Music playback and ad-detection / security redirect issues

## [9.5 A1C3] — 2026-12-06

- Fixed YouTube Music ad-block infinite loading (internal YT endpoints no longer blocked; ad seeks guarded)
- Google AI Design aura widgets

## [9.5 A1C2] — 2026-12-06

- YouTube Music ad / seek / Override audio fixes
- One UI default music app role
- Android dark theme default
- Multi-size style widgets

## [9.5 A1C1] — 2026-12-06

- Fixed Override VPN bypass and `A1B7` tag compatibility
- Switched YouTube Music playback to `music.youtube.com`
- Fixed external VPN and JP relay connections

## [9.5 A1B9] — 2026-12-06

- Fixed hidden YouTube Music player
- Restored ad blocking and auto-skip
- Fixed Override YouTube Music / passkey reliability

## [9.5 A1B8] — 2026-12-06

- Playing-row indicator
- Per-source Android accent colors
- One TaskBar Override integration
- YouTube Music first-play ad mute
- Security hardening

## [9.5 A1B7] — 2026-12-06

- Android style refresh
- Selectable main colour
- Folded-bar motion
- PC in-app auto update

## [9.5 A1B2] — 2026-12-03

- Zero-notification cold/background Override wake & playback (`PrismApp` headless bootstrap, `PrismWakeReceiver`)
- `SpotifyWeb.whenReady()` gating for cold background Spotify playback
- Cross-network BLE wake (`0x7052` manufacturer bursts) + encrypted GATT Override fallback (`BleOverride.java`)
- See README → *What's New in 9.5 A1B2* for details

## [9.5 A1B1] — 2026-12-03

- Foldable right safe-area back button placement
- PC **Liked Songs** library section (Spotify + YTM + Local)
- Quarterly & year-end Recap + official Spotify Wrapped integration
- Offline Override peer persistence (30 days) & native SMTC cleanup on PC window close
- Watch / Wear OS device icon mapping
- See README → *What's New in 9.5 A1B1* for details

## [9.5 A1A9] — 2026-12-02

- G-style One UI 8.5/9.0 floating bar & scroll-driven header overhaul
- Solid rotating CD cover pill positioned above Search
- Override reliability & mobile↔PC CD pull fixes
- Smooth translucent Liquid Glass Override pill (zero per-frame allocations)
- Wide foldable right-rail option & safe area
- See README → *What's New in 9.5 A1A9* for details

## [9.5 A1A8] — 2026-12-02

- Fixed severe Android UI lag
- Removed background notifications

## [9.5 A1A7] — 2026-12-02

- Liquid Glass Override animations
- Remote active-peer CD pull pill
- Official device names
- PC audio device icons & anti-aliasing

## [9.5 A1A6] — 2026-12-02

- Local lyrics & template editor
- Suck-in Override handoff
- Hardware/DAC icon catalog expansion
- Startup accent & navigation optimization

## [9.5 A1A5] — 2026-12-02

- 12 bug fixes
- VPN / Tailscale & cover-drag Override
- Ultra mode

## [9.5 A1A4] — 2026-12-02

- **Windows PC edition introduced** (WinForms + WebView2)
- Override cross-device handoff
- DAC / speaker hardware icons
- Ranked Recap

## [9.5 A1A3] — 2026-12-01

- Fixed mini player glass collapse
- Redesigned 44 headset icons

## [9.5 A1A2] — 2026-12-01

- Platform badges
- 30 Bluetooth device icons
- Clear Liquid Glass home-screen widget
- DMCA cleanup & READMEs

## [9.5 A1A1] — 2026-12-01

- Redesigned full-screen AOD
- Per-source accents
- Spotify repeat-one fix
- BT sibilance control
- Unified playlist JSON backup
- Performance optimization, Recap covers, sync & 429 hardening

## [9.5.31] — 2026-11-28

- Lyrics fixes (settings regeneration, Namuwiki section-only extraction)
- Musixmatch provider, lyrics priority & machine translation
- Chip families, search Enter fix, new version scheme, foldable unfolded UI

## [9.5.30] — 2026-11-28

- Namuwiki priority lyrics, lyrics header overlap fix
- YouTube Music search overhaul
- US/JP YTM VPN & monochrome source header icons

## [9.5.29] — 2026-11-27

- Fixed Spotify Web Playback SDK DRM origin & iframe navigation

## [9.5.28] — 2026-11-27

- Security hardening

## [9.5.27] — 2026-11-27

- Fixed YTM fold/unfold playback
- Rich artist/home pages
- A-style marquee
- Unified (mixed-source) playlists

## [9.5.26] — 2026-11-27

- Fixed YTM audio quality/stutter
- Namuwiki lyrics parser
- Animated white queue indicator
- Grouped Bit-Perfect Assist, G-style spacing
- 5s power-saving auto-AOD

## [9.5.25] — 2026-11-27

- Fixed YTM album detail navigation
- Removed AI-generated slop/bugs
- YTM ad indicator & ad blocker

## [9.5.24] — 2026-11-27

- Fixed YouTube Music 1-minute audio cutoff (official HTML5 WebView player engine)

## [9.5.23] — 2026-11-26

- Fixed YTM 256KB EOF / HLS / stall-resume / client-rotation
- Light-mode actionPill icon contrast
- YTM menu / sidebar / like routing, dark status bar
- Tablet mini overlap, pull-refresh cache, GlassMenu leak fix

## [9.5.22] — 2026-11-26

- Fixed YTM 45s playback cutoff
- Official YTM Recap, YTM library
- Home pull-to-refresh
- Tablet pill capsule & clearer player glass

## [9.5.21] — 2026-11-26

- Smooth YTM Range prefetch
- Unified queue selection border
- YTM Recap + All-time default
- Spotify 429 fixes

## [9.5.20] — 2026-11-26

- Chunked HTTP Range `MediaDataSource` for YTM playback
- `home_recap` toggle

## [9.5.19] — 2026-11-26

- Prevented Home RenderNode crash after YTM login
- Fixed YTM audio playback

## [9.5.18] — 2026-11-26

- Glass Recap banner margins
- YTM login IME keyboard fix
- Removed MV, restored Bit-Perfect badge

## [9.5.17] — 2026-11-26

- **YouTube Music source introduced**
- Queue Now Playing, Interlude Lyrics, Search Suggest
- Kyant0 toggle, Recap, Switch to Video
- Bit-Perfect Assist overhaul, Liquid Pill

## [9.5.16] — 2026-11-25

- Playlist cover upload
- Home & PC-like tablet polish
- FiiO KA13 USB DAC fix
- G-style overhaul, Updater Markdown
- Buds2/Live icons, multi-device Connect, AOD overhaul, 10 official chipset arts

## [9.5.15] — 2026-11-23

- Default Classic icon + #3 Obsidian Neon & #5 Spectrum Bloom options
- Match 4-button pill glass & spring animations

## [9.5.14] — 2026-11-23

- 429-immunity cache/dedup
- Fold8 A-pill & clip fix
- 25 SoCs (MT6993M), Rainbow icon, official Buds 3/4/On icons
- UI polish, Namuwiki lyrics

## [9.5.13] — 2026-11-23

- Stopped `/me/player` polling 429 storm (full SpotifyWeb SDK push + 0-API controls)
- 160ms global pacer
- Deterministic owned/collab playlist filter
- Full per-group artist discography

## [9.5.12] — 2026-11-23

- Eliminated startup playlist probe 429 burst
- Isolated playback cooldown
- Fixed playlist `limit=50` & never-block, album track recovery, `context_uri→uris` fallback

## [9.5.11] — 2026-11-23

- Instant track-seeded artist discography rails
- Non-blocking `/artists/{id}/albums` probe
- 429 fast-fail fix

## [9.5.10] — 2026-11-23

- Player cover/title & wide-foldable spacing
- 3-tier artist discography fallback
- LDAC codec fix, ChipArtView alpha fix, official-style Buds icon
- 2026 playlist `/items` API, track switch reliability
- Increased artist-to-seekbar spacing in NowPlaying

## [9.5.9] — 2026-11-23

- Spotify 2026 `/me/library` follow & caching
- 6 lyrics providers without machine translation
- Real-time native DSP + `MODIFY_AUDIO_SETTINGS`
- SSC-UHQ fix, background media control, smooth player timer

## [9.5.8] — 2026-11-22

- Chip badges & Dimensity codes
- Lyrics sync & KO translation
- Artist follow / events / discography
- Real-time Bit-Perfect Assist+, dynamic Explore, search mini pill

## [9.5.7] — 2026-11-22

- BT codec / SSC-UHQ fix
- 15 supported chipsets with official artwork
- Direct session DSP, heart like icon
- Hi-Res glow toggle & enhanced Master backdrop
- Frozen-bg punch-hole-safe AOD & refined foldable UI

## [9.5.6] — 2026-11-22

- Bit-Perfect Assist NPU tuning
- SSC/SSC-UHQ codec badge
- 3-tier Hi-Res effects
- Galaxy Buds / device icons
- Player-mirrored AOD
- Playlist editing & multi-provider word-synced lyrics

## [9.5.4] — 2026-11-20

- Local volume routing, faster first load
- Glass device pill, real-time volume bar
- Cover tap panel & queue dedup

## [9.5.3] — 2026-11-19

- Accent color picker
- One UI 9.x G style redesign
- Full-screen OLED AOD
- Faster Spotify first play

## [9.5.2] — 2026-11-17

- 10-band equalizer for on-device music (released mid-cycle as 9.5.1)
- A/G app styles, G-style wave seek bar
- Multi-disc albums, instant cover swap, long titles
- Album sort & covers, One UI player, volume bar, prism icon

## [9.5.1] — 2026-11-17

- Sidebar above the player WebView
- Header height after fold, smaller covers on short screens
- In-app updates

## [9.5.0] — 2026-11-17

- **First public release of Prism for Android**
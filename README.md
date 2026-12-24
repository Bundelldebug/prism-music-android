<div align="center">

<img src="docs/images/icon.png" width="96" alt="Prism icon">

# Prism

**A Liquid Glass music player for Android, Android TV, Wear OS, Windows & Linux — unifying Spotify, YouTube Music, TIDAL, and local audio with cross-device Override handoff (Wi-Fi, Tailscale, or Bluetooth), mixed playlists, synced lyrics, Bit-Perfect DSP, and hardware-matched device icons**

Android · Android TV · Wear OS (Java · API 31+) · Windows PC (WinForms · WebView2) · Linux (Electron) · AGSL / Shader Liquid Glass · Encrypted LAN / Bluetooth Override

[![Latest release](https://img.shields.io/github/v/release/Bundelldebug/prism-music-android?label=latest)](https://github.com/Bundelldebug/prism-music-android/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Bundelldebug/prism-music-android/total)](https://github.com/Bundelldebug/prism-music-android/releases)
[![License](https://img.shields.io/github/license/Bundelldebug/prism-music-android)](LICENSE)

[**Download Android APK & Windows Setup**](https://github.com/Bundelldebug/prism-music-android/releases/latest) · [All releases](https://github.com/Bundelldebug/prism-music-android/releases) · [한국어](README-ko.md)

<table>
<tr>
<td width="20%"><img src="docs/images/home.png" alt="Android home"></td>
<td width="20%"><img src="docs/images/player.png" alt="Android player"></td>
<td width="20%"><img src="docs/images/sources.png" alt="Source menu"></td>
<td width="20%"><img src="docs/images/artist.png" alt="Artist page"></td>
<td width="20%"><img src="docs/images/mixed-playlist.png" alt="Mixed playlist"></td>
</tr>
<tr>
<td align="center">Android Home</td>
<td align="center">Android Player</td>
<td align="center">Source Switcher</td>
<td align="center">Artist View</td>
<td align="center">Unified Playlist</td>
</tr>
</table>

<table>
<tr>
<td width="50%"><img src="docs/images/pc-home.png" alt="Prism Windows PC home"></td>
<td width="50%"><img src="docs/images/pc-player.png" alt="Prism Windows PC expanded player"></td>
</tr>
<tr>
<td align="center">Windows PC Workspace · Spotify Startup Accent (9.5 A1A9)</td>
<td align="center">Windows PC Player · Ultra Mode &amp; Pebble V3</td>
</tr>
</table>

</div>

> The five top Android screens are real-device captures; Android `9.5 A1A4`–`9.5 B1A5` logic and views are verified via Robolectric (`PrismUiTest`, 40 tests) and an Android emulator (background freeze/network block, foreground listener, always-on BLE advertising and idle stop), and the Windows PC captures (`pc-*.png`) are captured from `Prism.exe` (`9.5 A1A9`–`9.5 A1B2`) via Chromium DevTools Protocol with sample/loopback fixtures. Two-device physical LAN/VPN/Tailscale Override playback, cold background/BLE auto-wake on a physical phone, live hardware audio output, live signed-in Spotify/YouTube Music streaming, and physical-device frame smoothness were verified structurally/via Robolectric and loopback rather than on physical Android hardware.

## Contents

[What's New in 9.5 B1C1](#whats-new-in-95-b1c1) · [9.5 B1B8](#whats-new-in-95-b1b8) · [9.5 B1B5](#whats-new-in-95-b1b5) · [9.5 B1B4](#whats-new-in-95-b1b4) · [Features](#features) · [Home-screen Widget](#home-screen-widget) · [Install](#install) · [Music Services](#music-services) · [Privacy and Security](#privacy-and-security) · [Build](#build)

## What's New in 9.5 B1C1

- **Built-in LUFS loudness analysis & cache** (Android, Windows, Linux): measures tagless on-device songs using ITU-R BS.1770-4 / EBU R128 K-weighted gated loudness, caches the gains locally, analyzes missing songs in the background while playing, and provides a batch analyzer in Settings.
- **Session & queue restore on restart** (Android, Windows, Linux): saves the last track, position, queue (up to 300 tracks), shuffle and repeat state, and restores paused on relaunch (never auto-plays).
- **Embedded & sidecar `.lrc` lyrics** (Android, Windows, Linux): reads sidecar `.lrc` files and embedded tags (ID3v2 `USLT`/`SYLT`, FLAC/Ogg/Opus `LYRICS`/`UNSYNCEDLYRICS`/`SYNCEDLYRICS`, MP4 `©lyr`) before querying online sources.
- **Folder browsing & library filters** (Android, Windows, Linux): browse on-device music by folder, filter out short clips (off / 15s / 30s / 60s), and exclude chosen folders.
- **Queue drag-and-drop reorder & delete** (Android, Windows, Linux): reorder upcoming songs with drag handles and remove non-playing items directly.
- **M3U / M3U8 playlist import & export** (Android, Windows, Linux): import `.m3u`/`.m3u8` playlists into Unified Playlists and export Unified Playlists as UTF-8 `.m3u8`.
- **Cross-platform backup & restore**: adds `format: 1` ZIP backup/restore to Windows and Linux with Android ↔ PC preference key mapping and idempotent merging.
- **DeviceLink extended to Windows & Linux**: adds a QR / 6-digit pairing receiver using BCrypt P-256 ECDH + AES-256-GCM on Windows and `node:crypto` on Linux, plus manual pairing-code entry on Android.
- **Linux BLE Override GATT server**: exports a BlueZ GATT server, persistent peripheral advertising, and unknown-peer GATT discovery.
- **Parity polish**: adds "stop at end of current song" sleep timer on Windows/Linux and exposes the Cover Showcase Home toggle across all platforms.

**Not yet tried:** physical phone/foldable testing, live Bluetooth GATT connections (including Linux), live phone-to-PC QR pairing over LAN, signed-in Spotify/YTM/TIDAL showcase playback, and running the Linux build.

## What's New in 9.5 B1B8

- **Less battery while the app is open** (Android). Moving parts are redrawn only while they are on screen, and only as often as needed. Measured on an emulator, CPU use while playing is about a third or less on the home screen and less than half on the lyrics screen. Settings has a new battery saver (automatic / always / off).
- **Volume leveling uses the ReplayGain and R128 values stored in your files** (music on your device): album values when an album plays in order, song values otherwise. Songs without values are only turned down by the average, so they are not matched to each other.
- **Backup and restore** (Android): settings, playlists, recap, saved lyrics and your own covers in one file. Sign-ins are not included.
- **Windows and Linux**: Spotify, YouTube Music and TIDAL homes also show the large covers, and searching inside an album or playlist folds the header away.
- Fixed the "Recently added" smart playlist, which was empty or listed every song.

**Not yet tried:** battery savings on a real phone, the play buttons on signed-in service homes, and running the Linux build.

## What's New in 9.5 B1B5

- **Much less battery in the background.** Prism no longer rebuilds its notification, lock-screen controls and home-screen widgets every second while a song plays; they change only when something on them changes. Widgets wait while the screen is off. Hidden web players for YouTube Music, Spotify and TIDAL rest 30 seconds after you pause from the notification or lock screen, and crossfade checks run only near the end of a song. Everything works as before.
- **Wear OS**: album covers show on the watch while it controls the phone, also when the phone app was closed or the cover arrived late. The watch's ongoing activity (watch face, recents) is now Prism, and tapping it opens Prism's player.
- **Bit-perfect assist** (from a pull request by ssch71): effects are not rebuilt when nothing changed, the equalizer steps aside while the assist is on, and Snapdragon 865/870 is supported.

## What's New in 9.5 B1B4

- **New home for music on your device: Cover Showcase.** Swipe through big album covers; the top of the screen takes the colour of the cover in front. Play or shuffle right under it, then your smart playlists, recently played, most played and artists.
- **Smart playlists**: playlists that fill themselves from rules — plays, last played, date added, length, title, artist or album — with match all/any, sort order and a song limit. Four come ready: Most played, Recently added, Forgotten favourites and Never played. They use what you listened to in Prism.
- **Move playlists between services**: copy a playlist to Spotify, YouTube Music, TIDAL, a shared Prism playlist or music on this device. Prism looks up each song by title, artist and length and lists the ones it could not find.
- **Gapless playback and crossfade** for music on your device: the next song is loaded in advance and starts without a gap, or the two overlap for up to 12 seconds. Songs from the same album can stay gapless.
- **Android Auto**: browse recently played, smart playlists, albums, artists and shared playlists in the car, and ask for a song by voice.
- **Wear OS tile and watch-face complication**: the song playing with its cover, and previous / play / next, one swipe from the watch face; a complication shows the song on the watch face itself.
- **Android TV home screen**: a Prism row with recently played songs, smart playlists and albums, and a "continue listening" card for a song you stopped part-way. The remote's microphone key searches by voice, and "play … on Prism" plays the best match.
- **Override on the PC**: a phone on another network finds the PC over Bluetooth alone and can send it songs (the PC now answers over Bluetooth too), and the PC no longer treats its own addresses as another device's.

**Not yet tried on real hardware:** the tile, complication and TV voice keys were checked on emulators; Android Auto, the TV home row on a real Google TV, crossfade on a real phone, Bluetooth Override between a real phone and the PC, and creating playlists on the music services (no signed-in account here) are untested.

## Previously in 9.5 B1B3

Prism now runs on your phone, TV, watch, Windows PC and Linux PC, and Override moves the music between all of them.

- **Android TV / Google TV**: a ten-foot interface for the remote control with home rows, search, library, a full-screen player, synced lyrics and the queue. The same APK as on the phone.
- **Wear OS, rebuilt**: player, library, queue, lyrics and the output picker made for a round screen and the crown. The watch controls the phone, plays songs from the watch itself, or takes over what another device is playing. Also the same APK.
- **Linux (x86_64)**: the interface and features of the Windows version, with Widevine for Spotify and TIDAL, desktop media controls (MPRIS), the sound output shown by name, tray and automatic updates.
- **Set up a TV or watch from your phone**: on the TV open **Settings → Get from phone**, then scan the code or pick the TV on the phone. Both screens show the same six digits; after you confirm on both, the TV receives the Override passkey, the YouTube Music sign-in and your Prism settings over an encrypted connection. For Spotify and TIDAL the phone opens the sign-in page and only the TV keeps the result, so neither service signs the other device out. The watch gets the same from the phone it is paired with.
- **Override**: when an old address of a device belongs to another one now, the song is fetched from the right device instead of failing. Messages name the device they are meant for on Windows and Linux too.

**What the watch cannot do:** Spotify and TIDAL do not play on the watch itself, only as a remote for the phone. YouTube Music plays on the watch only for songs whose stream YouTube hands out directly.

**Not yet tried on real hardware:** the TV, watch and Linux versions were checked on emulators and in a virtual machine: the interface, local playback, TV pairing and Override between phone, TV, watch and Linux. Signing in to the music services on the TV, watch and Linux, pairing a real watch with a real phone, and Bluetooth Override on Linux are untested. Google may refuse its sign-in page inside the Linux app.

## Previously in 9.5 B1A5

Covers `9.5 B1A1`–`9.5 B1A5` (Android and Windows PC are released together under the same version).

- **Override that actually finds your devices (Android · PC)**:
  - **Background phones answer again (B1A3)**: Android 15+ freezes a backgrounded app and blocks its network, so a phone in your pocket could not answer a pull ("connection forcibly closed" on PC). While Override is on, a silent, minimized listener notification keeps Prism reachable, it starts again after reboot, and Prism asks once to be excluded from battery optimization.
  - **Phones find each other without a PC or Tailscale (B1A4)**: many routers drop broadcasts between Wi-Fi clients, so phones never saw each other. Prism now checks its own Wi-Fi subnet directly, and devices pass the addresses they know (LAN / Tailscale only) to each other inside the encrypted hello.
  - **Bluetooth Override on any network (B1A5, Android)**: nearby phones/tablets now appear and hand off Spotify, YouTube Music and TIDAL even on different Wi-Fi, mobile data or without Tailscale. Fixed why Bluetooth never worked before: advertising stopped after 12 s, Bluetooth-found devices were never added to the list, a GATT write-ordering bug, unpaced replies, and different accounts not matching (the shared passkey tag is advertised now).
  - **Battery (B1A5)**: the chip-level wake filter now reacts only to real wake requests (it used to wake on every nearby Prism advertisement), two devices no longer wake each other in a loop, advertising stops when the screen is off and nothing is playing, and Bluetooth scans run only while the screen is on.
  - **Your own device name and icon (B1A3)**: set the name and icon (phone, foldable, tablet, PC, watch) other devices see under **Settings → Override**. The output chip turns into a round icon when the name does not fit.
  - Shared passkey key fallback when a peer has no matching account tag (B1A2).
- **Output sheet (B1A2, Android)**: switch between phone speaker, Bluetooth, USB and wired outputs, other Prism devices, Spotify Connect and Cast, with volume and the audio pipeline in one sheet.
- **Lyrics (B1A1–B1A2)**: 8 more sources (lrc.red, BiniLyrics, BetterLyrics/Portato, LyricsPlus, Unison, YouTube Music, Genius) raced in parallel for word sync, romanization/translation button, a one-line lyric strip under the title that follows the song, a source picker that lists only sources that actually found lyrics, saved lyrics for instant display, and lyrics immersion (controls slide away).
- **YouTube Music ad blocking (B1A5, Android · PC)**: the ad schedule (`adPlacements` / `playerAds` / `adSlots`) is removed from player responses so ads are never queued; the earlier mute/skip/16x handling stays as a fallback. Toggle under **Settings → YouTube Music**.
- **More (B1A1–B1A3)**: rich card "More" menu (like/dislike, radio, play next, download, sleep timer, song info), Recap stories with a shareable poster, YouTube Music subscribe button, pull-to-refresh, loading spinner on the cover, new white/dark app icon, TIDAL artist details fix (PR #14), Namuwiki lyrics import (PR #13), foldable unfold layout fix.

## Previously in 9.5 A1B2

- **Zero-Notification Cold/Background Android Override Wake & Playback (Android)**:
  - Fixed `MainActivity.onDestroy()` tearing down `OverrideService` whenever `Override` remained enabled on app close, added headless `PrismApp` bootstrap and `PrismWakeReceiver`, and waited for `SpotifyWeb.whenReady()` before firing cold background Spotify playback — keeping closed/background Override ready without persistent idle notifications.
- **Cross-Network BLE Wake + Encrypted GATT Override Fallback (Android · Windows PC)**:
  - Added unified `0x7052` BLE Manufacturer Wake bursts (`SHA-256` account tag + device hash) + OS hardware passive scan wake (`PendingIntent`) and chunked BLE GATT direct delivery (`BleOverride.java` / `BleOverride.cs`) carrying the existing `AES-256-CBC + HMAC-SHA256` encrypted envelope when LAN/VPN TCP is unreachable (verified structurally & via Robolectric chunk/payload roundtrip tests).

## Previously in 9.5 A1B1

- **Foldable Right Safe-Area Back Button Placement (Android)**:
  - Positioned `Header` Back button (`<`) directly beneath the top-right `[Playback Source | Profile]` vertical glass pill in the foldable/wide-cover right safe-area column (`Dock.railFor`), keeping left-side header titles unobstructed and routing back touches cleanly inside the right column.
- **Liked Songs Library Section Restored (PC)**:
  - Added a dedicated persistent **좋아요 표시한 곡 (`Liked Songs`)** view in the sidebar library section and pinned playlist grid card, aggregating Spotify, YouTube Music, and Local liked tracks in `Prism_PC`.
- **Quarterly & Year-End Recap + Spotify Official Wrapped Integration (Android · PC)**:
  - Added built-in **Quarterly (`분기별`)** (`YYYY-Q1`–`Q4`) and **Year-End (`연말 리캡`)** listening Recap periods with monthly breakdown and unique track/artist counts across Prism unified history, Spotify, YouTube Music, and Local sources.
  - Added official **Spotify Year-End / Wrapped** playlist fetching & selector inside the Spotify Recap tab (matching *"Your Top Songs"*, *"Wrapped"*, *"내 최애 곡"*, *"연말 결산"* across paged `/me/playlists` with on-device fallback).
- **Offline Override Peer Persistence & PC Native SMTC Cleanup (Android · PC)**:
  - Paired same-account Override peers now remain persisted for up to 30 days and stay visible as offline (`앱 꺼짐 (대기)`) targets even when their Prism app is closed, with a 30-second auto-delivery wait window when launching the receiver and zero persistent background Android notifications. Offline peers never trigger the remote spinning CD pull pill.
  - Added Watch / Wear OS icon mapping (`deviceWatch` / `Icons.DEVICE_WATCH`) across Android & PC Override device pickers.
  - Closing or hiding the Windows PC window (`FormClosing` / tray hide / exit) now stops playback and clears both Windows native `SystemMediaTransportControls` (`ctrl.IsEnabled = false` + `ClearAll()`) and WebView2 Chromium `MediaSession` state cleanly.

## Previously in 9.5 A1A9

- **G-Style One UI 8.5/9.0 Floating Bar & Scroll-Driven Header Overhaul (Android · PC)**:
  - Refactored `Header` in G style so back & action icons sit cleanly borderless at scroll top and smoothly morph into luminous floating frosted pills (`22dp` blur + soft elevation shadow) when scrolling.
  - Updated `Dock` in G style (`unifiedG`) to use a soft neutral translucent active-tab capsule (`0x15000000` light / `0x26FFFFFF` dark) matching One UI 8.5/9.0 Phone/Settings navigation bars and smoothly slide the floating bottom tab pill away while scrolling down.
- **Solid Rotating CD Cover Pill Positioned Above Search (Android · PC)**:
  - Removed the center spindle hole from the remote active-peer CD pill so full circular album artwork rotates cleanly, and positioned the circular pill directly above the Search button (above the Search button on A-style, above the rightmost Search slot on G-style, above the right-rail stack on foldables, and at bottom-right on tablet/PC).
- **Override Reliability & Mobile↔PC CD Pull Fixes (Android · PC)**:
  - Fixed Android falsely reporting remote Spotify Connect playback (`!onThisPhone()`) as `playing = true` via `Player.playingLocally()`, preventing remote playback from hiding the spinning CD pill.
  - Fixed PC `handlePullRequest` field mapping (`senderId`/`senderHost`/`senderPort`/`senderPlatform`/`ff`), populated multi-interface IPs on pull-back, and pre-warmed `SpotifyWeb` on pull taps.
- **Smooth Translucent Liquid Glass Override Pill & Zero-Stall Sucks (Android · PC)**:
  - Replaced dark charcoal dock tinting and heavy screen dimming with clear translucent Liquid Glass refracting live `NowPlaying` artwork (`bgNode`), zero per-frame allocations (`ovOuterPill`), spring-eased hover shrinking (`ovHoverSpring`), and instant cover suck-in on release.
- **Wide Foldable Cover Screen Right-Rail Option & Safe Area (Android)**:
  - Added **Right-side buttons on wide cover screen** (`cover_right_rail`) in Settings → Appearance/Interface, grouping tabs/search/actions along the right safe edge (`sideInset()` reserved) just like unfolded foldables.

<table>
<tr>
<td width="50%"><img src="docs/images/pc-override-pill-hover.png" alt="Prism Windows PC Liquid Glass Pill Hover with Lyrics Open"></td>
<td width="50%"><img src="docs/images/pc-remote-cd.png" alt="Prism Windows PC Remote Active-Peer Spinning CD Pill"></td>
</tr>
<tr>
<td align="center">Cover Long-Press Liquid Glass Pill &amp; Color Wave over Open Lyrics (9.5 A1A7 PC)</td>
<td align="center">Remote Active-Peer Spinning Liquid Glass CD Pull Pill (9.5 A1A7 PC)</td>
</tr>
<tr>
<td width="50%"><img src="docs/images/pc-lyrics-editor.png" alt="Prism Windows PC Local Lyrics &amp; Template Editor"></td>
<td width="50%"><img src="docs/images/pc-override-suck.png" alt="Prism Windows PC Override Suck-in &amp; Foldable Icon"></td>
</tr>
<tr>
<td align="center">Local Lyrics Editor &amp; Template Check (9.5 A1A6 PC)</td>
<td align="center">Override Suck-In Handoff &amp; Foldable Target Status (9.5 A1A6 PC)</td>
</tr>
<tr>
<td width="50%"><img src="docs/images/pc-override-drag.png" alt="Prism Windows PC Long-Press Cover Override"></td>
<td width="50%"><img src="docs/images/pc-recap.png" alt="Prism Windows PC Ranked Artists Recap"></td>
</tr>
<tr>
<td align="center">Long-Press Cover Drag-Up Override (PC)</td>
<td align="center">Ranked Top Artists &amp; Tracks in Recap (PC)</td>
</tr>
<tr>
<td width="50%"><img src="docs/images/pc-devices.png" alt="PC Audio Device Icons"></td>
<td width="50%"><img src="docs/images/a1a4_recap_ranked_artists.png" alt="Android Ranked Artists Rows"></td>
</tr>
<tr>
<td align="center">Expanded Hardware &amp; DAC Icon Catalog (PC)</td>
<td align="center">Ranked Top Artists Rows (Android)</td>
</tr>
</table>

<div align="center">
<img src="docs/images/a1a4_device_icons.png" width="820" alt="Android Image-1 Hardware &amp; DAC Icon Grid">
</div>

## Features

- **Three Music Sources in One Player**:
  - **Spotify**: Embedded Web Playback SDK (Widevine DRM), Connect device control, playlist management, artist following, and offline-resilient caching (Spotify Premium required).
  - **YouTube Music**: Native Google sign-in stored encrypted (`SecureVault` Keystore on Android, Windows DPAPI on PC), rich Home/Artist/Channel views, separated song/video search, playlists, and built-in region VPN (`US`/`JP`) or proxy support on Android.
  - **On-Device Audio**: High-res FLAC/WAV/MP3 playback, multi-disc grouping, custom cover art, folder monitoring, and shared unified queues.
- **Unified Mixed Playlists**: Mix Spotify, YouTube Music, and local audio in a single playlist with source badges and automatic engine switching.
- **A Style & G Style**: Liquid Glass (`A Style`, AGSL on Android / shader engine on PC) and translucent rounded surfaces (`G Style`), per-source accent themes, customizable glass translucency, and collapsible desktop sidebar.
- **Synced Lyrics & Translation**: LRCLIB, NetEase (word-synced YRC + translations), QQ, Kugou, SimpMusic, lrc.red, BiniLyrics, BetterLyrics, LyricsPlus, Unison, YouTube Music, Genius, Musixmatch (user API key), Namuwiki lyrics-section extraction, and lyrics.ovh with configurable provider priority, a found-only source picker, romanization, and opt-in translation (`On-Device`, DeepL, Google Cloud Translation, Papago).
- **Override (cross-device handoff)**: Hand playback between Android phones, foldables, tablets and Windows PCs that share the same passkey — over the same Wi-Fi (direct subnet check), Tailscale, or Bluetooth for nearby Android devices on any network. Custom device name and icon. Local music needs the same network or Tailscale; on the PC, Bluetooth only wakes/sends to devices it already knows.
- **Audio Engine & Bit-Perfect DSP**: Hi-Res codec/sample-rate readout, 10-band EQ, 12-band voicing/harmonic/balance DSP (**Bit-Perfect Assist**), Android 14+ USB DAC bit-perfect output, and hardware-matched icons.

## Home-screen Widget (Android)

<table>
<tr>
<td width="50%"><img src="docs/images/widget-prism-light.png" alt="Prism Clear Liquid Glass widget light"></td>
<td width="50%"><img src="docs/images/widget-prism-dark.png" alt="Prism Clear Liquid Glass widget dark"></td>
</tr>
<tr>
<td align="center">Clear Liquid Glass Widget (Light)</td>
<td align="center">Clear Liquid Glass Widget (Dark)</td>
</tr>
</table>

Displays current track artwork, platform badge, progress scrubber, 5-button transport row (`Like`, `Prev`, `Play/Pause`, `Next`, `Queue`), and up to 3 `Playing Next` items.

## Install

### Android (`PrismMusic_Android.apk`)
**Requires:** Android 12 (API 31) or newer
1. Download `PrismMusic_Android.apk` from the [latest release](https://github.com/Bundelldebug/prism-music-android/releases/latest) (or update via in-app **Settings → About → Check for updates**).
2. Allow installing from your browser or file manager if prompted.

> **Self-signed APK:** Play Protect may prompt once because releases are signed with this project's own key. In-app updates verify GitHub Releases HTTPS URLs and match the existing signing certificate SHA-256.

### Windows PC (`Prism_Setup.exe` / `Prism_Windows_Portable.zip`)
**Requires:** Windows 10 / 11 (x64) with Microsoft Edge WebView2 Runtime (preinstalled on Windows 11)
- **Installer:** Download and run `Prism_Setup.exe` from the [latest release](https://github.com/Bundelldebug/prism-music-android/releases/latest).
- **Portable:** Extract `Prism_Windows_Portable.zip` and launch `Prism.exe`.
- Both Android & PC check `Bundelldebug/prism-music-android` GitHub Releases for updates under **Settings → About**.

### Android TV and Wear OS (`PrismMusic_Android.apk`)
**Requires:** Android TV / Google TV 12 or newer, Wear OS 4 or newer
- Install the same APK on the TV or watch (for example with `adb install PrismMusic_Android.apk`, or a file manager on the TV), then connect it to your phone from its settings.

### Linux (`Prism_Linux_amd64.deb` / `Prism_Linux_x86_64.tar.gz`)
**Requires:** a 64-bit PC (x86_64). Debian 12, Ubuntu 22.04 or newer, or another current desktop distribution
- **Debian, Ubuntu, Mint:** `sudo apt install ./Prism_Linux_amd64.deb`. New versions are installed the same way.
- **Others:** extract `Prism_Linux_x86_64.tar.gz` and run `./prism-music/install.sh` (no administrator rights; `--remove` uninstalls). This copy updates itself.
- Ubuntu 23.10 and newer lets only packaged programs use a sandbox: use the `.deb` there.

## Music Services

<details>
<summary><b>Spotify Setup (One-time)</b></summary>

1. Create an app in the [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) and enable **Web API**.
2. Add Redirect URIs: `prismmusic://callback` (Android) and `http://127.0.0.1:43822/callback` (Windows PC).
3. Add your Spotify account under **User Management** while in Development Mode.
4. Open Prism **Settings → Spotify → Enter Client ID → Connect** (uses PKCE; Spotify Premium required).

</details>

<details>
<summary><b>YouTube Music &amp; Local Library</b></summary>

- Sign in under **Settings → YouTube Music** using the embedded Google login flow.
- Select local music folders on Windows PC (`Local Folders`) or grant media storage access on Android to index FLAC/WAV/MP3 tracks.

</details>

## Privacy and Security

- **No telemetry**: Playback history, mixed playlists, and DSP settings never leave your device except encrypted peer-to-peer LAN Override handoffs you initiate on your own local network.
- **Encrypted Credential Storage**:
  - **Android**: Android Keystore AES-256-GCM (`SecureVault`) + strict HTTPS `network_security_config`.
  - **Windows PC**: Windows DPAPI (`DataProtectionScope.CurrentUser`) for Spotify tokens and YouTube Music cookies; JS UI cannot read raw Google session cookies.
- **Override Transport (LAN / Tailscale / Bluetooth)**: The same encrypted envelope is used over TCP and BLE GATT; Bluetooth advertisements carry only an anonymized tag and a 4-byte device hash, and subnet checks only open a TCP connection — the hello itself stays encrypted with your passkey. Account keys derive distinct encryption (`AES-256-CBC`), authentication (`HMAC-SHA256`), and anonymized discovery tags (`SHA-256` prefix) so raw account IDs are never transmitted over UDP multicast, and every TCP command validates HMAC, ±45s clock window, and single-use nonces.

## Build

### Android
Requires JDK 21 and Android SDK Build-Tools 35 (`aapt2`, `d8`, `zipalign`, `apksigner`). No Gradle. One APK serves phone, tablet, TV and watch.

The connection between phone and watch needs these files from [Google's Maven repository](https://maven.google.com) in `<toolchain>\gms`: `play-services-wearable-20.0.1.aar`, `play-services-base-18.5.0.aar`, `play-services-basement-18.9.0.aar`, `play-services-tasks-18.2.0.aar`, `collection-1.0.0.jar`.

The Wear OS tile and complication need AndroidX libraries in `<toolchain>\wear`; `python getwear.py` in the toolchain folder fetches them from Google's Maven repository and Maven Central (Wear Tiles 1.1.0, Wear watch-face complications 1.3.0 and what they depend on).

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1
```

Outputs `dist/PrismMusic_Android.apk` and executes 66 Robolectric UI/unit checks.

### Windows PC
Requires Windows .NET Framework 4.8 (`csc.exe` bundled with Windows) and PowerShell 5.1+:

```powershell
cd windows
powershell -ExecutionPolicy Bypass -File build.ps1
```

Outputs `windows\dist\Prism.exe` (`-Installer` additionally builds `Prism_Setup.exe` when the companion installer stub is present).

### Linux
Requires `node`, `npm`, `curl`, `unzip` and `dpkg-deb`:

```bash
cd linux
./build.sh
```

Outputs `linux/dist/Prism_Linux_x86_64.tar.gz` and `linux/dist/Prism_Linux_amd64.deb`. The interface comes from `windows/app` and the page scripts are read from the Windows sources, so a change there reaches both versions.

## License

[MIT License](LICENSE)

An independent open-source project, not affiliated with Samsung Electronics, Apple Inc., Creative Technology, Edifier, FiiO, iFi audio, Topping, Spotify AB, or Google LLC. Album artwork and titles in sample screenshots belong to their respective rights holders.

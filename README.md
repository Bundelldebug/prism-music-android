<div align="center">

<img src="docs/images/icon.png" width="96" alt="Prism icon">

# Prism

**A Liquid Glass music player for Android & Windows PC — unifying Spotify, YouTube Music, and local audio with cross-device Override handoff, mixed playlists, synced lyrics, Bit-Perfect DSP, and hardware-matched device icons**

Android (Java · API 31+) · Windows PC (WinForms · WebView2) · AGSL / Shader Liquid Glass · Encrypted LAN Override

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
<td align="center">Windows PC Workspace · Spotify Startup Accent (9.5 A1A6)</td>
<td align="center">Windows PC Player · Ultra Mode &amp; Pebble V3</td>
</tr>
</table>

</div>

> The five top Android screens are real-device captures; Android `9.5 A1A4/A1A5/A1A6` logic and views are checked via Robolectric (`PrismUiTest`, 23 tests), and the Windows PC captures (`pc-*.png`) are captured from `Prism.exe` (`9.5 A1A6`) via Chromium DevTools Protocol with sample local/loopback fixtures. Two-device physical LAN/VPN/Tailscale Override playback, live hardware audio output, live signed-in Spotify/YouTube Music streaming, and physical-device frame timing or Cloudflare-protected Namuwiki live fetches were verified structurally/loopback rather than on two live physical devices.

## Contents

[What's New in 9.5 A1A6](#whats-new-in-95-a1a6) · [Features](#features) · [Home-screen Widget](#home-screen-widget) · [Install](#install) · [Music Services](#music-services) · [Privacy and Security](#privacy-and-security) · [Build](#build)

## What's New in 9.5 A1A6

- **Per-Track Local Lyrics & Template Importer (PC · Android)**:
  - Add, edit, and permanently store per-track local lyrics (`LRC`, Enhanced LRC, or plain text with `original || translation` pairs), prioritized ahead of online providers and cache.
  - Fetch editable lyrics templates from **Namuwiki**, **LRCLIB**, **NetEase**, **QQ Music**, **Kugou**, or current loaded lyrics (including direct `https://namu.wiki/w/...` URL input and `.lrc`/`.txt` file import) with instant format/line-count validation before saving.
- **Suck-In Override Handoff & Clean Sender Reset (PC · Android)**:
  - Improved Override peer discovery and reliability (35s peer TTL, parallel direct TCP probes, default `48393` port fallback retry, and `position_ms`/`seekSec` handoff without issuing a global `/me/player/pause` that could pause the receiver).
  - Dragging album artwork onto an Override target card triggers a **suck-in cover animation** straight into the target card, shows the destination device icon and `Sent to <device>` in the album-art slot, and closes Now Playing while hiding the mini player on the sender.
- **Form-Factor Device Icons (PC · Android)**:
  - Override and Spotify Connect device lists/badges distinguish **Bar Phone**, **Foldable** (book-style dual panel with center crease), **Tablet**, and **PC** icons instead of a generic speaker glyph (`pc-override-suck.png`).
- **PC Startup Spotify Accent & Android Navigation Optimization**:
  - Launching Windows PC on **Spotify** now applies Spotify's configured accent color immediately at startup instead of staying red until the first click (`pc-home.png`).
  - Kept visited Android tab views (`View.INVISIBLE`) with GPU hardware-layer transitions (`.withLayer()`), deferred dirty rebuilds and `onResume()` background syncs, cached `SimpleDateFormat` formatters, and reused draw buffers in `NowPlaying` for smoother Settings → Home navigation.

<table>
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
- **Synced Lyrics & Translation**: LRCLIB, NetEase (word-synced YRC + translations), QQ, Kugou, SimpMusic, Musixmatch (user API key), Namuwiki lyrics-section extraction, and lyrics.ovh with configurable provider priority and opt-in translation (`On-Device`, DeepL, Google Cloud Translation, Papago).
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
- **LAN Override Transport**: Account keys derive distinct encryption (`AES-256-CBC`), authentication (`HMAC-SHA256`), and anonymized discovery tags (`SHA-256` prefix) so raw account IDs are never transmitted over UDP multicast, and every TCP command validates HMAC, ±45s clock window, and single-use nonces.

## Build

### Android
Requires JDK 21 and Android SDK Build-Tools 35 (`aapt2`, `d8`, `zipalign`, `apksigner`). Zero Gradle dependencies.

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1
```

Outputs `dist/PrismMusic_Android.apk` and executes 23 Robolectric UI/unit checks.

### Windows PC
Requires Windows .NET Framework 4.8 (`csc.exe` bundled with Windows) and PowerShell 5.1+:

```powershell
cd windows
powershell -ExecutionPolicy Bypass -File build.ps1
```

Outputs `windows\dist\Prism.exe` (`-Installer` additionally builds `Prism_Setup.exe` when the companion installer stub is present).

## License

[MIT License](LICENSE)

An independent open-source project, not affiliated with Samsung Electronics, Apple Inc., Creative Technology, Edifier, FiiO, iFi audio, Topping, Spotify AB, or Google LLC. Album artwork and titles in sample screenshots belong to their respective rights holders.

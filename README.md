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
<td align="center">Windows PC Workspace (9.5 A1A4)</td>
<td align="center">Windows PC Player · Creative Pebble V3 Icon</td>
</tr>
</table>

</div>

> The five top Android screens are real-device captures; Android `9.5 A1A4` previews below (`a1a4_device_icons.png`, `a1a4_recap_ranked_artists.png`) are rendered via Robolectric (`PrismUiTest`), and the five Windows PC captures (`pc-*.png`) are captured from `Prism.exe` (`9.5 A1A4`) via Chromium DevTools Protocol with sample local/loopback fixtures. Live physical-device hardware playback and physical LAN peer handoff between two devices were verified structurally/loopback rather than on two live user-signed physical devices.

## Contents

[What's New in 9.5 A1A4](#whats-new-in-95-a1a4) · [Features](#features) · [Home-screen Widget](#home-screen-widget) · [Install](#install) · [Music Services](#music-services) · [Privacy and Security](#privacy-and-security) · [Build](#build)

## What's New in 9.5 A1A4

- **First Public Windows PC Release (`Prism_Setup.exe` & `Prism_Windows_Portable.zip`)**: Ships in parity with Android `9.5 A1A4`, sharing one codebase repository under [`windows/`](windows/).
- **Cross-Device Override Handoff (ON/OFF Toggle, Android ↔ Windows PC)**:
  - Toggleable under Settings; when enabled, Prism discovers other Prism instances on the same local network signed into the matching Spotify or YouTube Music account (`UDP 48392`) and transfers active queue, playback position, and transport controls (`Pause`, `Play`, `Next`, `Previous`, `Seek`, and `Reclaim back to this device`) over an **AES-256-CBC + HMAC-SHA256** encrypted TCP channel with timestamp + nonce replay protection.
  - Also integrates Spotify Connect device selection alongside direct Prism peer targets, displays live handoff ripple/cover animations (`OverrideOverlay` / `#override-fx`), and updates the sender's output badge.
- **Desktop Audio, DAC & Earphone Icons (`Image-1` Hardware Lineup, PC & Android)**:
  - Added monochrome vector icons and device-matching rules for `Earphones`, `Headphones`, `Speakers`, `DAC`, `Display audio`, `Creative Pebble` (`V2`, `V3`, `Plus`, `SE`, `Pro`, `X`, `X Plus`, `Nova`), `Edifier` (`R1280DB`/`DBs`/`T`, `R1700BT`/`BTs`, `R1850DB`, `R2000DB`, `MR3`/`MR4`/`MR5`/`M60`, `G2000`), `AirPods` (`2nd Gen`, `3/4/5`, `Pro 1/2/3`, `Max`, `Max 2`), `FiiO K11`, `FiiO K7`, `iFi ZEN DAC`, and `Topping DX3 Pro+`.
- **Ranked Top Artists & Official Spotify Recap (PC & Android)**:
  - Top Artists across Local, Spotify, and YouTube Music Recap now display numeric rank numbers (`1, 2, 3...` with top-3 accent highlight) matching Top Tracks.
  - Spotify Recap now automatically includes official `Recap` / `Wrapped` / `Your Top Songs` / `On Repeat` playlists owned by Spotify.
- **PC Security Hardening & Focused UI Cleanup**:
  - `Prism_PC` removes fullscreen AOD to match desktop usage, strips redundant template branding, enforces Content Security Policy (`CSP`), binds loopback media endpoints (`/audio/`, `/cover/`) to a cryptographically random per-session token with path-canonicalization guards, locks WebView2 navigation/autofill/permissions/secret-vault access (`ytm_cookie` cannot be read from page JS), binds Spotify/YTM bridge scripts with 128-bit nonces, and restricts external links & in-app update downloads to verified GitHub Releases HTTPS URLs.

<table>
<tr>
<td width="50%"><img src="docs/images/pc-recap.png" alt="Prism Windows PC Ranked Artists Recap"></td>
<td width="50%"><img src="docs/images/pc-override.png" alt="Prism Windows PC Cross-Device Override"></td>
</tr>
<tr>
<td align="center">Ranked Top Artists &amp; Tracks in Recap (PC)</td>
<td align="center">Encrypted Override Handoff Animation (PC)</td>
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

Outputs `dist/PrismMusic_Android.apk` and executes 21 Robolectric UI/unit checks.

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

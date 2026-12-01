<div align="center">

<img src="docs/images/icon.png" width="96" alt="Prism icon">

# Prism

**A Liquid Glass Android music player for Spotify, YouTube Music, and on-device audio with mixed playlists, synced lyrics, Hi-Res DSP, 44+ hardware Bluetooth device icons, and home-screen widget**

Java · Android 12+ · AGSL Liquid Glass · Spotify SDK · YouTube Music · Bit-Perfect DSP

[![Latest release](https://img.shields.io/github/v/release/Bundelldebug/prism-music-android?label=latest)](https://github.com/Bundelldebug/prism-music-android/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Bundelldebug/prism-music-android/total)](https://github.com/Bundelldebug/prism-music-android/releases)
[![License](https://img.shields.io/github/license/Bundelldebug/prism-music-android)](LICENSE)

[**Download APK**](https://github.com/Bundelldebug/prism-music-android/releases/latest) · [All releases](https://github.com/Bundelldebug/prism-music-android/releases) · [한국어](README-ko.md)

<table>
<tr>
<td width="20%"><img src="docs/images/home.png" alt="Prism home"></td>
<td width="20%"><img src="docs/images/player.png" alt="Prism player"></td>
<td width="20%"><img src="docs/images/sources.png" alt="Source menu"></td>
<td width="20%"><img src="docs/images/artist.png" alt="Artist page"></td>
<td width="20%"><img src="docs/images/mixed-playlist.png" alt="Mixed playlist"></td>
</tr>
<tr>
<td align="center">Home</td>
<td align="center">Player</td>
<td align="center">Source Switcher</td>
<td align="center">Artist View</td>
<td align="center">Unified Playlist</td>
</tr>
</table>

</div>

> The five screens above are real-device captures; the `9.5 A1A3` feature previews, foldable/tablet views, and widget cards below are rendered from Robolectric tests (`PrismUiTest`) using host fallback blur/tint drawing and sample tracks. Physical-device playback, real-hardware HWUI glass transitions, Bluetooth icon hardware matching, and live launcher widgets have not been verified on physical devices for `9.5 A1A3`.

## Contents

[Features](#features) · [9.5 A1A3 Platform Badges &amp; Bluetooth Icons](#95-a1a3-platform-badges--bluetooth-icons) · [Home-screen Widget](#home-screen-widget) · [Install](#install) · [Music Services](#music-services) · [Privacy and network](#privacy-and-network) · [Build](#build)

## Features

- **Three Music Sources in One App**:
  - **Spotify**: Embedded Web Playback SDK (no external app required), Connect device control, playlist editing, artist following, and offline-resilient caching (Spotify Premium required).
  - **YouTube Music**: Native Google sign-in cookies stored in Keystore-encrypted `SecureVault`, enriched Home/Artist feeds, structured search separation, and built-in region routing (`US`/`JP`) or custom proxy.
  - **On-Device Audio**: High-res FLAC/WAV playback, multi-disc album grouping, custom cover art, and shared unified queues.
- **Unified Mixed Playlists**: Blend Spotify, YouTube Music, and local tracks in a single playlist with source badges and automatic cross-engine handoff.
- **Two Styles + Fullscreen OLED AOD**: Switch between **A Style** (AGSL refractive Liquid Glass) and **G Style** (flat rounded translucent pills), set per-source accent colors, and toggle a low-power pixel-shifting OLED Always-On Display ([AOD preview](docs/images/aod-fullscreen.png)).
- **Synced Lyrics & Translation**: Supports LRCLIB, NetEase (word-by-word YRC + translation), QQ, Kugou, SimpMusic, Musixmatch (user key), Namuwiki (lyrics-section extraction), and lyrics.ovh with configurable priority and opt-in machine translation (`On-Device`, DeepL, Google Cloud Translation, Papago).
- **Audio & Bit-Perfect DSP**: Hi-Res codec badges, Android 14+ USB DAC bit-perfect audio, 10-band EQ, and flagship SoC **Bit-Perfect Assist** ([preview](docs/images/bitperfect-assist.png)).

### 9.5 A1A3 Platform Badges & Bluetooth Icons

<table>
<tr>
<td width="25%"><img src="docs/images/mini-platform.png" alt="Mini player platform icon"></td>
<td width="25%"><img src="docs/images/player-a-ytm.png" alt="Expanded player A style platform badge"></td>
<td width="25%"><img src="docs/images/player-g-spotify.png" alt="Expanded player G style platform badge"></td>
<td width="25%"><img src="docs/images/aod-fullscreen.png" alt="Fullscreen OLED AOD"></td>
</tr>
<tr>
<td align="center">Restored Mini Player Glass &amp; Badge</td>
<td align="center">A Style Player + YTM Badge</td>
<td align="center">G Style Player + Spotify Badge</td>
<td align="center">Fullscreen OLED AOD</td>
</tr>
</table>

<div align="center">
<img src="docs/images/bt-icons-gallery.png" width="760" alt="44 hardware-accurate third-party Bluetooth earphone and headphone icons">
</div>

- Fixed a bug in `9.5 A1A3` where collapsing `NowPlaying` could leave the bottom mini player without its Liquid Glass blur/refraction fill (`Glass` RenderNode/backdrop display-list guards and `Dock` cache invalidation).
- Added inline platform source icons on both the collapsed bottom music bar (`Dock`) and expanded players (`NowPlaying`).
- Redesigned **44 hardware-accurate third-party Bluetooth icons** (alongside the Galaxy Buds lineup) covering AirPods (`2nd Gen`, `3/4`, `Pro 1/2/3`, `Max`), Beats (`Studio/Solo`, `Fit Pro`, `Studio Buds`, `Powerbeats 2`), Sony (`WH-1000XM5`, `WH-1000XM6`, `WH-1000XM4`, `WF-1000XM5`, `WF-1000XM6`, `LinkBuds Open`, `LinkBuds Fit`), JBL (`Tour Pro`, `Tour One M2/M3`), AKG (`N5/N400`, `N9/N700`), Bang & Olufsen (`Beoplay H100/H95`, `EX/Eleven`, `EQ`), Bowers & Wilkins (`Px7 S3/Px8 S2`, `Pi8`), OnePlus (`Buds 4/Pro 3`, `Nord Buds 3`), OPPO (`Enco X3`, `Enco Air4`), vivo (`TWS 5`), Huawei (`FreeBuds Pro 4`, `6i/5i/SE`, `5/6`, `FreeClip`, `FreeArc`, `Studio`), Nothing (`Ear/Ear (a)`, `Ear (open)`, `Headphone (1)`), Bose (`QC Ultra Headphones`, `QC Earbuds`), Sennheiser (`Momentum 4`, `MTW4`), Google (`Pixel Buds Pro 2`), and Marshall (`Major/Monitor`).

### Responsive Layouts

<table>
<tr>
<td width="25%"><img src="docs/images/home-dark.jpg" alt="Dark home"></td>
<td width="25%"><img src="docs/images/queue.jpg" alt="Playback queue"></td>
<td width="25%"><img src="docs/images/fold-player.jpg" alt="Foldable player"></td>
<td width="25%"><img src="docs/images/tablet-home.jpg" alt="Tablet home"></td>
</tr>
<tr>
<td align="center">Dark Home</td>
<td align="center">Queue &amp; Loop</td>
<td align="center">Unfolded Foldable</td>
<td align="center">Tablet Workspace</td>
</tr>
</table>

## Home-screen Widget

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

Displays current track artwork, platform source badge, luminous scrubber, 5-button transport row (`Like`, `Prev`, `Play/Pause`, `Next`, `Queue`), and up to 3 `Playing Next` tracks with platform badges.

## Install

**Requires:** Android 12 (API 31) or newer

1. Download `PrismMusic_Android.apk` from the [latest release](https://github.com/Bundelldebug/prism-music-android/releases/latest) (or update via **State** / in-app **Settings → About → Check for updates**).
2. Allow installing from your browser or file manager when prompted.

> **Self-signed APK.** Play Protect may ask you to confirm installation because the APK is signed with the project's own key. In-app updates verify GitHub Releases HTTPS URLs and match the installed signing certificate SHA-256 before launching the installer.

## Music Services

<details>
<summary><b>Spotify Setup (One-time)</b></summary>

1. Create an app in the [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) and enable **Web API**.
2. Add `prismmusic://callback` to Redirect URIs.
3. Add your Spotify account under User Management (while in Development Mode).
4. In Prism: **Settings → Spotify → Enter Client ID → Connect** (uses PKCE; no Client Secret needed; Spotify Premium required).

</details>

<details>
<summary><b>YouTube Music &amp; On-Device Music</b></summary>

- Sign in under **Settings → YouTube Music**; optional region VPN routing (`US`/`JP`) or custom proxy can be enabled when free YouTube Music streaming is restricted by IP.
- Grant media permission to scan and play on-device FLAC/WAV/MP3 tracks.

</details>

## Privacy and network

- **No telemetry**: Playback history, mixed playlists, and DSP settings remain on your device.
- **Encrypted credentials**: Spotify OAuth tokens, YouTube Music cookies, and optional lyrics translation API keys are stored in Android Keystore AES-256-GCM (`SecureVault`) with strict HTTPS `network_security_config`.

## Build

Requires JDK 21 and Android SDK Build-Tools 35 (`aapt2`, `d8`, `zipalign`, `apksigner`). Zero Gradle dependencies.

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
```

Outputs `dist/PrismMusic_Android.apk`. Run Robolectric verification with `.\tests\ui\run.ps1`.

## License

[MIT License](LICENSE)

An independent open-source project, not affiliated with Samsung Electronics, Apple Inc., Spotify AB, or Google LLC. Album art and track titles in screenshots belong to their respective rights holders and appear strictly as sample content.

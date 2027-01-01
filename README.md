<div align="center">

<img src="docs/images/icon.png" width="104" alt="Prism icon">

# Prism

**Spotify, YouTube Music, TIDAL and your own files in one player.**<br>
Start a song on your phone, finish it on your PC.

[![Latest release](https://img.shields.io/github/v/release/Bundelldebug/prism-music-android?label=latest)](https://github.com/Bundelldebug/prism-music-android/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Bundelldebug/prism-music-android/total)](https://github.com/Bundelldebug/prism-music-android/releases)
[![License](https://img.shields.io/github/license/Bundelldebug/prism-music-android)](LICENSE)

[**Download**](https://github.com/Bundelldebug/prism-music-android/releases/latest) · [Features](#features) · [Setup](#connect-your-music) · [Version history](docs/CHANGELOG.md) · [한국어](README-ko.md)

<img src="docs/images/home.png" width="24%" alt="Home screen on a phone">
<img src="docs/images/player.png" width="24%" alt="Player on a phone">
<img src="docs/images/mixed-playlist.png" width="24%" alt="Playlist with songs from Spotify and YouTube Music">
<img src="docs/images/sources.png" width="24%" alt="Menu for switching between music sources">

</div>

## Why Prism

- **One playlist, any source.** Put a Spotify track, a YouTube Music upload and a FLAC file next to each other. Prism switches players between songs by itself.
- **Music that moves with you.** *Override* hands the current song and position to another device, or pulls it from there.
- **No Prism account, no telemetry.** Settings, playlists and listening history stay on your devices.

## Download

Everything is on the [latest release](https://github.com/Bundelldebug/prism-music-android/releases/latest) page.

| Device | File | Needs |
|---|---|---|
| Android phone, foldable, tablet | `PrismMusic_Android.apk` | Android 12 or newer |
| Android TV, Google TV | the same APK | Android 12 or newer |
| Wear OS watch | the same APK | Wear OS 4 or newer |
| Windows | `Prism_Setup.exe`, or `Prism_Windows_Portable.zip` without installing | Windows 10 / 11, 64-bit, WebView2 |
| Debian, Ubuntu, Mint | `Prism_Linux_amd64.deb` | Debian 12, Ubuntu 22.04 or newer |
| Other Linux | `Prism_Linux_x86_64.tar.gz` | 64-bit PC with a current desktop |

<details>
<summary><b>Installation notes</b></summary>

- **Android**: allow installing from your browser or file manager when asked. The APK is signed with this project's own key, so Play Protect may ask once.
- **TV and watch**: install with `adb install PrismMusic_Android.apk` or, on a TV, a file manager. Then bring your setup over with **Get from phone**, in Settings on the TV and under More on the watch.
- **.deb**: `sudo apt install ./Prism_Linux_amd64.deb`. Install new versions the same way.
- **.tar.gz**: extract it and run `./prism-music/install.sh`. No administrator rights needed; `--remove` uninstalls. On Ubuntu 23.10 and newer use the `.deb`, because only packaged programs may use a sandbox there.
- **Updates**: Android, Windows and the `.tar.gz` version update from inside the app.

</details>

## Features

### Override: take the song with you

<img src="docs/images/pc-override-pill-hover.png" alt="Choosing another device from the cover in the Windows player">

Give your devices the same passkey and they find each other over Wi-Fi, Tailscale or Bluetooth. Pick a device from the cover to send the song, or pull what another device is playing. Messages are encrypted with your passkey. Files from your own library need a network connection between the devices; Bluetooth alone is enough only for streaming services.

### Lyrics

Word-by-word or line-by-line lyrics from up to 16 online sources, plus `.lrc` files and lyrics stored inside your music files. Choose the source, show romanization or a translation, or write your own. Translation is off until you turn it on.

### Your own music

- FLAC, WAV, MP3 and more, with folders, multi-disc albums and your own covers
- Gapless playback, crossfade up to 12 seconds, and even volume from ReplayGain tags or Prism's own measurement
- Smart playlists that fill themselves, and M3U import and export

### Sound

A 10-band equalizer, the 12-band *Bit-Perfect Assist* sound shaping, and codec and sample-rate display for the current output. Bit-perfect output to a USB DAC works on Android 14 and newer.

### Made for each screen

<table>
<tr>
<td width="50%"><img src="docs/images/fold-queue.jpg" alt="Player and queue side by side on a foldable"></td>
<td width="50%"><img src="docs/images/pc-player.png" alt="Player on Windows"></td>
</tr>
<tr>
<td align="center">Foldable</td>
<td align="center">Windows</td>
</tr>
<tr>
<td width="50%"><img src="docs/images/widget-prism-light.png" alt="Light home-screen widget with controls and upcoming songs"></td>
<td width="50%"><img src="docs/images/widget-prism-dark.png" alt="Dark home-screen widget with controls and upcoming songs"></td>
</tr>
<tr>
<td align="center">Widget, light</td>
<td align="center">Widget, dark</td>
</tr>
</table>

Pick between three looks: Liquid Glass, a plain style after [OneMusic](https://github.com/fahadalijaved/OneMusic), and one based on Material 3 Expressive. Android also gets Android Auto, an always-on display and a TV interface for the remote. The watch can control the phone or play on its own.

### And also

Copy playlists between services · monthly, quarterly and yearly listening recaps · sleep timer · backup that works between Android and PC · Korean, English and Japanese

## Connect your music

Songs on your device work right away, once you allow access or choose a folder.

<details>
<summary><b>Spotify</b> (Premium required)</summary>

1. Create an app in the [Spotify Developer Dashboard](https://developer.spotify.com/dashboard) and tick **Web API**.
2. Add the Redirect URI. Android: `prismmusic://callback`. PC: the address shown in Prism's Spotify settings, normally `http://127.0.0.1:43821/callback`.
3. Add your own Spotify account under **User Management**.
4. In Prism, open **Settings → Spotify**, enter the Client ID and connect.

</details>

<details>
<summary><b>YouTube Music</b></summary>

Open **Settings → YouTube Music** and sign in with Google.

</details>

<details>
<summary><b>TIDAL</b> (subscription required for full songs)</summary>

Open **Settings → TIDAL account** and follow the steps there: sign in to TIDAL Web, then create an app in the [TIDAL Developer Dashboard](https://developer.tidal.com) with the Redirect URI Prism shows you, and enter its Client ID.

</details>

## Good to know

- **Watch**: Spotify and TIDAL do not play on the watch itself; it controls the phone instead. YouTube Music plays there only for some songs.
- **Linux**: Google may refuse the sign-in inside the app.
- **Tested so far**: the TV, watch and Linux versions were tried on emulators and virtual machines, not on real hardware. The [version history](docs/CHANGELOG.md) lists what has not been checked in each version.

## Privacy and security

- Prism has no server of its own. It connects to the music services you sign in to, to lyrics and artist-event sources, to a translation service if you choose one, and to GitHub for updates.
- On Android, sign-in data is encrypted with a key in the Android Keystore; on Windows, with DPAPI; on Linux, with the desktop keyring, or with a key file only your user can read when there is none. Backups never contain it.
- Override uses AES-256 encryption with message authentication, and rejects old or repeated messages.
- The Android updater only installs a file signed with the same key as the app you have.

## Build from source

<details>
<summary><b>Android</b>: phone, tablet, TV and watch in one APK, without Gradle</summary>

You need JDK 21 and Android SDK Build-Tools 35. Put the toolchain folder in `PRISM_TOOLCHAIN`, or on the first line of a file named `toolchain.path`.

It also needs these libraries from [Google's Maven repository](https://maven.google.com) and Maven Central:

- `<toolchain>\gms`: `play-services-wearable-20.0.1.aar`, `play-services-base-18.5.0.aar`, `play-services-basement-18.9.0.aar`, `play-services-tasks-18.2.0.aar`, `collection-1.0.0.jar`
- `<toolchain>\wear`: Wear Tiles 1.1.0, watch-face complications 1.3.0 and their dependencies (the exact file names are in [`build.ps1`](build.ps1))

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1
```

The first build makes the signing key `keystore.jks` and its password `keystore.pass`. Neither is committed, so keep both somewhere safe. The first command writes `dist/PrismMusic_Android.apk`; the second runs the Robolectric tests.

</details>

<details>
<summary><b>Windows</b></summary>

You need .NET Framework 4.8 and PowerShell 5.1. With Rust installed, the build also compiles the library scanner `prism_scan.dll`.

```powershell
cd windows
powershell -ExecutionPolicy Bypass -File build.ps1
```

This writes `windows\dist\Prism.exe`.

</details>

<details>
<summary><b>Linux</b></summary>

You need `node`, `npm`, `curl`, `unzip` and `dpkg-deb`.

```bash
cd linux
./build.sh
```

The packages appear in `linux/dist`. The interface comes from `windows/app`, so a change there reaches both versions.

</details>

Found a problem or have an idea? [Open an issue](https://github.com/Bundelldebug/prism-music-android/issues).

## License

[GPL-3.0](LICENSE). Versions up to 9.5 B1F1 were released under the MIT License ([notices](NOTICE.md)). Prism is an independent project and is not affiliated with Spotify, Google, TIDAL, Samsung, Apple or any other company named here. Album art and song titles in the screenshots belong to their owners.

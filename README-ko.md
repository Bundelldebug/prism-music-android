<div align="center">

<img src="docs/images/icon.png" width="104" alt="프리즘 아이콘">

# 프리즘

**Spotify, YouTube Music, TIDAL, 내 음악 파일을 하나의 플레이어로.**<br>
휴대폰에서 듣던 곡을 PC에서 이어 들으세요.

[![최신 버전](https://img.shields.io/github/v/release/Bundelldebug/prism-music-android?label=%EC%B5%9C%EC%8B%A0%20%EB%B2%84%EC%A0%84)](https://github.com/Bundelldebug/prism-music-android/releases/latest)
[![다운로드 수](https://img.shields.io/github/downloads/Bundelldebug/prism-music-android/total?label=%EB%8B%A4%EC%9A%B4%EB%A1%9C%EB%93%9C)](https://github.com/Bundelldebug/prism-music-android/releases)
[![라이선스](https://img.shields.io/github/license/Bundelldebug/prism-music-android?label=%EB%9D%BC%EC%9D%B4%EC%84%A0%EC%8A%A4)](LICENSE)

[**다운로드**](https://github.com/Bundelldebug/prism-music-android/releases/latest) · [기능](#기능) · [음악 연결](#음악-연결) · [버전 기록](docs/CHANGELOG-ko.md) · [English](README.md)

<img src="docs/images/home.png" width="24%" alt="휴대폰 홈 화면">
<img src="docs/images/player.png" width="24%" alt="휴대폰 재생 화면">
<img src="docs/images/mixed-playlist.png" width="24%" alt="Spotify와 YouTube Music 곡이 함께 있는 플레이리스트">
<img src="docs/images/sources.png" width="24%" alt="음악 소스를 바꾸는 메뉴">

</div>

## 프리즘이 다른 점

- **플레이리스트 하나에 모든 음악을.** Spotify 곡, YouTube Music 영상, FLAC 파일을 나란히 담으면 프리즘이 알아서 플레이어를 바꿔 가며 이어서 재생합니다.
- **기기를 옮겨도 음악은 그대로.** *오버라이드*로 지금 듣는 곡을 재생 위치까지 다른 기기로 보내거나, 다른 기기에서 가져옵니다.
- **프리즘 계정도, 사용 기록 수집도 없습니다.** 설정, 플레이리스트, 들은 기록은 내 기기에만 남습니다.

## 다운로드

모든 파일은 [최신 릴리스](https://github.com/Bundelldebug/prism-music-android/releases/latest)에 있습니다.

| 기기 | 파일 | 필요한 환경 |
|---|---|---|
| Android 휴대폰·폴더블·태블릿 | `PrismMusic_Android.apk` | Android 12 이상 |
| Android TV·Google TV | 같은 APK | Android 12 이상 |
| Wear OS 워치 | 같은 APK | Wear OS 4 이상 |
| Windows | `Prism_Setup.exe`, 설치 없이 쓰려면 `Prism_Windows_Portable.zip` | Windows 10·11 64비트, WebView2 |
| Debian·Ubuntu·Mint | `Prism_Linux_amd64.deb` | Debian 12, Ubuntu 22.04 이상 |
| 그 밖의 Linux | `Prism_Linux_x86_64.tar.gz` | 최신 데스크톱을 쓰는 64비트 PC |

<details>
<summary><b>설치할 때 참고하세요</b></summary>

- **Android**: 브라우저나 파일 관리자의 앱 설치를 허용해 주세요. 이 프로젝트의 자체 키로 서명한 APK라서 Play 프로텍트가 한 번 물어볼 수 있습니다.
- **TV·워치**: `adb install PrismMusic_Android.apk`로 설치합니다. TV는 파일 관리자로도 됩니다. 그다음 **폰에서 가져오기**로 설정을 옮기세요. TV는 설정, 워치는 더 보기에 있습니다.
- **.deb**: `sudo apt install ./Prism_Linux_amd64.deb`. 새 버전도 같은 방법으로 설치합니다.
- **.tar.gz**: 압축을 풀고 `./prism-music/install.sh`를 실행합니다. 관리자 권한은 필요 없고 `--remove`로 삭제합니다. Ubuntu 23.10 이상은 패키지로 설치한 프로그램만 샌드박스를 쓸 수 있으니 `.deb`를 쓰세요.
- **업데이트**: Android, Windows, `.tar.gz` 버전은 앱 안에서 업데이트합니다.

</details>

## 기능

### 오버라이드: 듣던 곡 그대로 옮기기

<img src="docs/images/pc-override-pill-hover.png" alt="Windows 재생 화면의 커버에서 다른 기기를 고르는 모습">

기기마다 같은 보안 키를 넣으면 Wi-Fi, Tailscale, 블루투스로 서로를 찾습니다. 커버에서 기기를 골라 곡을 보내거나, 다른 기기에서 재생 중인 곡을 가져오세요. 주고받는 내용은 보안 키로 암호화합니다. 기기에 저장된 음악 파일은 두 기기가 네트워크로 연결되어 있어야 하고, 블루투스만으로는 스트리밍 서비스의 곡만 옮길 수 있습니다.

### 가사

온라인 출처 최대 16곳에서 단어 또는 줄 단위로 따라가는 가사를 찾고, `.lrc` 파일과 음악 파일에 든 가사도 읽습니다. 출처를 고르거나, 로마자 표기와 번역을 보거나, 직접 쓸 수도 있습니다. 번역은 직접 켜기 전까지 꺼져 있습니다.

### 내 음악 파일

- FLAC, WAV, MP3 등 재생, 폴더 탐색, 여러 장짜리 앨범 묶기, 커버 직접 지정
- 끊김 없는 재생, 최대 12초 크로스페이드, ReplayGain 태그나 자체 측정으로 고른 음량
- 저절로 채워지는 스마트 플레이리스트, M3U 가져오기와 내보내기

### 소리

10밴드 이퀄라이저, 12밴드로 소리를 다듬는 *비트퍼펙트 어시스트*, 지금 출력의 코덱과 샘플레이트 표시가 있습니다. USB DAC 비트퍼펙트 출력은 Android 14 이상에서 됩니다.

### 화면마다 알맞게

<table>
<tr>
<td width="50%"><img src="docs/images/fold-queue.jpg" alt="폴더블에서 재생 화면과 대기열을 나란히 띄운 모습"></td>
<td width="50%"><img src="docs/images/pc-player.png" alt="Windows 재생 화면"></td>
</tr>
<tr>
<td align="center">폴더블</td>
<td align="center">Windows</td>
</tr>
<tr>
<td width="50%"><img src="docs/images/widget-prism-light.png" alt="조작 버튼과 다음 곡이 있는 밝은 홈 화면 위젯"></td>
<td width="50%"><img src="docs/images/widget-prism-dark.png" alt="조작 버튼과 다음 곡이 있는 어두운 홈 화면 위젯"></td>
</tr>
<tr>
<td align="center">위젯(밝게)</td>
<td align="center">위젯(어둡게)</td>
</tr>
</table>

리퀴드 글래스, [OneMusic](https://github.com/fahadalijaved/OneMusic)을 따른 담백한 스타일, Material 3 Expressive 기반 스타일 중에서 고를 수 있습니다. Android에는 Android Auto, 상시 표시 화면, 리모컨용 TV 화면도 있습니다. 워치는 휴대폰을 조작하거나 혼자서 재생합니다.

### 그 밖에

서비스 사이로 플레이리스트 복사 · 월별·분기별·연말 리캡 · 취침 타이머 · Android와 PC가 함께 쓰는 백업 · 한국어, 영어, 일본어

## 음악 연결

기기에 있는 음악은 접근을 허용하거나 폴더를 고르면 바로 들을 수 있습니다.

<details>
<summary><b>Spotify</b> (Premium 필요)</summary>

1. [Spotify 개발자 대시보드](https://developer.spotify.com/dashboard)에서 앱을 만들고 **Web API**를 선택합니다.
2. Redirect URI를 등록합니다. Android는 `prismmusic://callback`, PC는 프리즘의 Spotify 설정에 나오는 주소(보통 `http://127.0.0.1:43821/callback`)입니다.
3. **User Management**에 내 Spotify 계정을 추가합니다.
4. 프리즘의 **설정 → Spotify**에서 Client ID를 넣고 연결합니다.

</details>

<details>
<summary><b>YouTube Music</b></summary>

**설정 → YouTube Music**에서 Google 계정으로 로그인합니다.

</details>

<details>
<summary><b>TIDAL</b> (전곡 재생은 구독 필요)</summary>

**설정 → TIDAL 계정**의 순서를 따라 하세요. TIDAL 웹에 로그인한 뒤, [TIDAL 개발자 대시보드](https://developer.tidal.com)에서 프리즘이 알려 주는 Redirect URI로 앱을 만들고 Client ID를 넣으면 됩니다.

</details>

## 알아 두세요

- **워치**: Spotify와 TIDAL은 워치에서 직접 재생되지 않고 휴대폰을 조작합니다. YouTube Music은 일부 곡만 워치에서 재생됩니다.
- **Linux**: 앱 안에서 Google이 로그인을 거부할 수 있습니다.
- **확인한 범위**: TV, 워치, Linux 버전은 실제 기기가 아니라 에뮬레이터와 가상 머신에서 확인했습니다. 버전마다 확인하지 못한 것은 [버전 기록](docs/CHANGELOG-ko.md)에 적어 둡니다.

## 개인정보와 보안

- 프리즘은 자체 서버가 없습니다. 로그인한 음악 서비스, 가사와 공연 정보 제공처, 직접 고른 번역 서비스, 업데이트용 GitHub에만 연결합니다.
- 로그인 정보는 Android에서는 Android Keystore의 키로, Windows에서는 DPAPI로, Linux에서는 데스크톱 키링(없으면 내 계정만 읽을 수 있는 키 파일)으로 암호화합니다. 백업 파일에는 넣지 않습니다.
- 오버라이드는 AES-256 암호화와 메시지 인증을 쓰고, 오래되거나 반복된 메시지는 거절합니다.
- Android 업데이트는 지금 설치된 앱과 같은 키로 서명된 파일만 설치합니다.

## 직접 빌드하기

<details>
<summary><b>Android</b>: 휴대폰·태블릿·TV·워치용 APK 하나, Gradle 없음</summary>

JDK 21과 Android SDK Build-Tools 35가 필요합니다. 툴체인 폴더 위치를 `PRISM_TOOLCHAIN` 환경 변수나 `toolchain.path` 파일의 첫 줄에 적습니다.

[Google Maven 저장소](https://maven.google.com)와 Maven Central에서 다음 라이브러리도 받아야 합니다.

- `<toolchain>\gms`: `play-services-wearable-20.0.1.aar`, `play-services-base-18.5.0.aar`, `play-services-basement-18.9.0.aar`, `play-services-tasks-18.2.0.aar`, `collection-1.0.0.jar`
- `<toolchain>\wear`: Wear Tiles 1.1.0, 시계 화면 컴플리케이션 1.3.0과 그 의존 라이브러리(정확한 파일 이름은 [`build.ps1`](build.ps1)에 있습니다)

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1
```

서명 키 `keystore.jks`와 그 비밀번호 `keystore.pass`는 처음 빌드할 때 만들어집니다. 둘 다 저장소에 올라가지 않으니 따로 보관하세요. 첫 명령은 `dist/PrismMusic_Android.apk`를 만들고, 두 번째 명령은 Robolectric 테스트를 실행합니다.

</details>

<details>
<summary><b>Windows</b></summary>

.NET Framework 4.8과 PowerShell 5.1이 필요합니다. Rust가 설치되어 있으면 보관함 스캐너 `prism_scan.dll`도 함께 빌드합니다.

```powershell
cd windows
powershell -ExecutionPolicy Bypass -File build.ps1
```

`windows\dist\Prism.exe`가 만들어집니다.

</details>

<details>
<summary><b>Linux</b></summary>

`node`, `npm`, `curl`, `unzip`, `dpkg-deb`가 필요합니다.

```bash
cd linux
./build.sh
```

패키지는 `linux/dist`에 만들어집니다. 화면은 `windows/app`을 그대로 쓰므로, 그곳을 고치면 두 버전에 모두 반영됩니다.

</details>

문제를 찾았거나 제안이 있으면 [이슈](https://github.com/Bundelldebug/prism-music-android/issues)로 알려 주세요.

## 라이선스

[GPL-3.0](LICENSE). 9.5 B1F1까지는 MIT 라이선스로 배포했습니다([고지](NOTICE.md)). 프리즘은 개인이 만든 독립 프로젝트로 Spotify, Google, TIDAL, 삼성, Apple을 비롯해 여기 나온 회사와 관련이 없습니다. 스크린샷 속 앨범 커버와 곡 제목의 권리는 각 권리자에게 있습니다.

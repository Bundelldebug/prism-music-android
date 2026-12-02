<div align="center">

<img src="docs/images/icon.png" width="96" alt="프리즘 아이콘">

# 프리즘 (Prism)

**Spotify · YouTube Music · 내 기기 음악을 하나로 잇고 기기 간 오버라이드 연동까지 지원하는 Android · Windows 통합 리퀴드 글래스 음악 플레이어**

Android (Java · API 31+) · Windows PC (WinForms · WebView2) · AGSL / 셰이더 리퀴드 글래스 · 암호화 LAN 오버라이드

[![최신 버전](https://img.shields.io/github/v/release/Bundelldebug/prism-music-android?label=%EC%B5%9C%EC%8B%A0%20%EB%B2%84%EC%A0%84)](https://github.com/Bundelldebug/prism-music-android/releases/latest)
[![다운로드 수](https://img.shields.io/github/downloads/Bundelldebug/prism-music-android/total?label=%EB%8B%A4%EC%9A%B4%EB%A1%9C%EB%93%9C)](https://github.com/Bundelldebug/prism-music-android/releases)
[![라이선스](https://img.shields.io/github/license/Bundelldebug/prism-music-android?label=%EB%9D%BC%EC%9D%B4%EC%84%A0%EC%8A%A4)](LICENSE)

[**Android APK · Windows 설치 파일 다운로드**](https://github.com/Bundelldebug/prism-music-android/releases/latest) · [모든 릴리스](https://github.com/Bundelldebug/prism-music-android/releases) · [English](README.md)

<table>
<tr>
<td width="20%"><img src="docs/images/home.png" alt="Android 홈"></td>
<td width="20%"><img src="docs/images/player.png" alt="Android 재생 화면"></td>
<td width="20%"><img src="docs/images/sources.png" alt="음악 소스 전환"></td>
<td width="20%"><img src="docs/images/artist.png" alt="아티스트 상세"></td>
<td width="20%"><img src="docs/images/mixed-playlist.png" alt="공용 플레이리스트"></td>
</tr>
<tr>
<td align="center">Android 홈</td>
<td align="center">Android 재생 화면</td>
<td align="center">소스 전환 메뉴</td>
<td align="center">아티스트 화면</td>
<td align="center">공용 플레이리스트</td>
</tr>
</table>

<table>
<tr>
<td width="50%"><img src="docs/images/pc-home.png" alt="프리즘 Windows PC 홈"></td>
<td width="50%"><img src="docs/images/pc-player.png" alt="프리즘 Windows PC 펼친 재생 화면"></td>
</tr>
<tr>
<td align="center">Windows PC 메인 화면 (9.5 A1A4)</td>
<td align="center">Windows PC 재생 화면 · Creative Pebble V3 아이콘</td>
</tr>
</table>

</div>

> 위 Android 다섯 화면은 실기기 촬영 화면이며, 아래 `9.5 A1A4` 신규 기능 이미지는 Android Robolectric(`PrismUiTest`) 및 Windows PC `Prism.exe` (`9.5 A1A4`) DevTools E2E 환경에서 로컬/루프백 테스트 데이터로 검증한 캡처입니다. 서로 다른 두 실기기 간 물리 네트워크 오버라이드 전송 및 실기기 하드웨어 출력은 실기기 환경에서 직접 확인하지 못했습니다.

## 차례

[9.5 A1A4 주요 변경 사항](#95-a1a4-주요-변경-사항) · [주요 기능](#주요-기능) · [홈 화면 위젯](#홈-화면-위젯-android) · [설치](#설치) · [음악 서비스 연결](#음악-서비스-연결) · [개인정보와 보안](#개인정보와-보안) · [빌드](#빌드)

## 9.5 A1A4 주요 변경 사항

- **Windows PC 정식 첫 릴리스 (`Prism_Setup.exe` · `Prism_Windows_Portable.zip`)**:
  - Android 버전(`9.5 A1A4`)과 버전·UI·핵심 기능을 통합하고 PC 소스를 [`windows/`](windows/) 경로로 함께 배포합니다.
- **기기 간 암호화 오버라이드(Override) 연동 (설정 ON/OFF 지원, Android ↔ Windows PC)**:
  - 같은 로컬 네트워크에서 동일한 Spotify 또는 YouTube Music 계정이 연결된 다른 기기의 프리즘을 자동 탐색(`UDP 48392`)하고, 현재 재생 중인 곡·대기열·재생 위치를 지정한 기기로 넘겨 즉시 이어 재생합니다.
  - 보낸 기기는 로컬 재생을 정지하고 출력 기기 표시를 전송 대상으로 전환하며(`이전/재생·일시정지/다음/탐색` 원격 제어 및 `이 기기로 되돌리기` 지원), 전용 오버라이드 파동·커버 전환 애니메이션(`OverrideOverlay` / `#override-fx`)이 동작합니다.
  - 모든 오버라이드 제어 패킷은 계정 키 기반 **AES-256-CBC + HMAC-SHA256** 및 타임스탬프·논스 재전송 방지로 보호됩니다.
- **데스크톱 스피커 · USB DAC · 이어폰/헤드폰 전용 아이콘 확장 (PC · Android 공통)**:
  - `Earphones`, `Headphones`, `Speakers`, `DAC`, `Display audio`, `Creative Pebble` (`V2`, `V3`, `Plus`, `SE`, `Pro`, `X`, `X Plus`, `Nova`), `Edifier` (`R1280DB`/`DBs`/`T`, `R1700BT`/`BTs`, `R1850DB`, `R2000DB`, `MR3`/`MR4`/`MR5`/`M60`, `G2000`), `AirPods` (`2세대`, `3/4/5세대`, `Pro 1/2/3`, `Max`, `Max 2`), `FiiO K11`, `FiiO K7`, `iFi ZEN DAC`, `Topping DX3 Pro+` 아이콘과 기기명 자동 매칭을 추가했습니다.
- **리캡(Recap) 가장 많이 들은 아티스트 순위 배지 & Spotify 공식 리캡 연동 (PC · Android 공통)**:
  - **가장 많이 들은 아티스트** 목록에 곡 순위와 동일하게 `1, 2, 3…` 순위 번호(1~3위 강조 색상)를 표시합니다.
  - Spotify 리캡에서 Spotify 공식 계정 소유의 `Recap` / `Wrapped` / `Your Top Songs` / `On Repeat` 플레이리스트를 함께 표시합니다.
- **Windows PC 보안 강화 및 데스크톱 화면 정리**:
  - PC 버전에서 모바일 전용 전체 화면 AOD 기능 및 중복 안내 요소를 제거했습니다.
  - 로컬 미디어 HTTP 스트리밍(`/audio/`, `/cover/`)에 세션별 난수 토큰(`?t=`) 검증과 경로 정규화 격리를 적용하고, Content Security Policy(CSP), WebView2 탐색/자동완성/권한 차단, Google 세션 쿠키 JS 접근 차단(`vault.get`), 128비트 브리지 논스, GitHub Releases HTTPS 업데이터 URL 검증을 적용했습니다.

<table>
<tr>
<td width="50%"><img src="docs/images/pc-recap.png" alt="프리즘 PC 리캡 아티스트 순위"></td>
<td width="50%"><img src="docs/images/pc-override.png" alt="프리즘 PC 오버라이드 애니메이션"></td>
</tr>
<tr>
<td align="center">리캡 순위 기반 아티스트 목록 (PC)</td>
<td align="center">기기 간 오버라이드 전환 애니메이션 (PC)</td>
</tr>
<tr>
<td width="50%"><img src="docs/images/pc-devices.png" alt="PC 오디오 출력 기기 아이콘 카탈로그"></td>
<td width="50%"><img src="docs/images/a1a4_recap_ranked_artists.png" alt="Android 리캡 순위 아티스트 행"></td>
</tr>
<tr>
<td align="center">확장 오디오 출력 기기 아이콘 (PC)</td>
<td align="center">리캡 순위 아티스트 행 (Android)</td>
</tr>
</table>

<div align="center">
<img src="docs/images/a1a4_device_icons.png" width="820" alt="Android 데스크톱 스피커 및 DAC 아이콘 격자">
</div>

## 주요 기능

- **세 가지 음악 소스 통합**:
  - **Spotify**: 내장 Web Playback SDK 직접 재생(Widevine DRM), Connect 원격 기기 전환, 플레이리스트 편집, 아티스트 팔로우(Spotify Premium 필요).
  - **YouTube Music**: 공식 Google 로그인 쿠키를 암호화 저장(`SecureVault` / Windows DPAPI)하며 홈/아티스트/채널 정보, 곡·영상 분리 검색, 내장 지역 VPN(`미국`/`일본`, Android) 지원.
  - **내 기기 음악**: FLAC/WAV/MP3 고해상도 재생, 멀티 디스크 앨범 묶기, 폴더 스캔 및 직접 앨범 커버 지정.
- **혼합 공용 플레이리스트**: Spotify, YouTube Music, 로컬 음악을 하나의 플레이리스트에 섞어 출처 아이콘과 함께 연속 재생합니다.
- **2가지 UI 스타일**: **A 스타일**(리퀴드 글래스 굴절·블러)과 **G 스타일**(반투명 둥근 알약), 소스별 강조 색상, 연속 투명도 슬라이더를 제공합니다(Android는 OLED AOD 추가 지원).
- **멀티 가사 & 번역**: LRCLIB · NetEase(단어 단위 YRC/번역) · QQ · Kugou · SimpMusic · Musixmatch · 나무위키(가사 문단 추출) · lyrics.ovh와 선택적 기계 번역(기기 내 번역/DeepL/Google/Papago)을 지원합니다.
- **Hi-Res & 비트퍼펙트 어시스트**: 출력 기기별 코덱·샘플레이트 표시, 10밴드 EQ, 12밴드 보이싱·하모닉·밸런스 기반 **비트퍼펙트 어시스트**, Android 14+ USB DAC 비트퍼펙트를 지원합니다.

## 홈 화면 위젯 (Android)

<table>
<tr>
<td width="50%"><img src="docs/images/widget-prism-light.png" alt="프리즘 클리어 글래스 위젯 라이트"></td>
<td width="50%"><img src="docs/images/widget-prism-dark.png" alt="프리즘 클리어 글래스 위젯 다크"></td>
</tr>
<tr>
<td align="center">클리어 리퀴드 글래스 위젯 (라이트)</td>
<td align="center">클리어 리퀴드 글래스 위젯 (다크)</td>
</tr>
</table>

현재 재생 앨범 아트, 플랫폼 배지, 진행 막대, 5개 컨트롤(좋아요·이전·재생/일시정지·다음·대기열)과 최대 3곡의 **다음 재생** 목록을 홈 화면에서 바로 조작할 수 있습니다.

## 설치

### Android (`PrismMusic_Android.apk`)
**요구 사양:** Android 12 (API 31) 이상
1. [최신 릴리스](https://github.com/Bundelldebug/prism-music-android/releases/latest)에서 `PrismMusic_Android.apk`를 받아 설치합니다(또는 **스테이트** / 앱 내 **설정 → 정보 → 업데이트 확인**).
2. 알 수 없는 출처 앱 설치 안내가 나타나면 허용해 주세요.

> **자체 서명 APK:** 프로젝트 자체 서명 키를 사용하므로 Play 프로텍트 확인 창이 뜰 수 있습니다. 앱 내 업데이터는 GitHub Releases HTTPS URL과 기존 서명 인증서 SHA-256을 검증합니다.

### Windows PC (`Prism_Setup.exe` / `Prism_Windows_Portable.zip`)
**요구 사양:** Windows 10 / 11 (x64), Microsoft Edge WebView2 런타임(Windows 11 기본 내장)
- **설치형:** [최신 릴리스](https://github.com/Bundelldebug/prism-music-android/releases/latest)에서 `Prism_Setup.exe`를 내려받아 실행합니다.
- **무설치(Portable):** `Prism_Windows_Portable.zip` 압축을 풀고 `Prism.exe`를 실행합니다.

## 음악 서비스 연결

<details>
<summary><b>Spotify 연결 (최초 1회)</b></summary>

1. <https://developer.spotify.com/dashboard>에서 앱을 만들고 **Web API**를 체크합니다.
2. Redirect URI에 `prismmusic://callback` (Android) 및 `http://127.0.0.1:43822/callback` (Windows PC)을 등록합니다.
3. (개발 모드) User Management에 본인 Spotify 계정을 추가합니다.
4. 앱 → **설정 → Spotify → Client ID 입력 → 연결** (PKCE 방식, Spotify Premium 필요).

</details>

<details>
<summary><b>YouTube Music 및 내 기기 음악</b></summary>

- **설정 → YouTube Music**에서 공식 Google 로그인으로 연결합니다.
- PC는 로컬 음악 폴더를 추가하고, Android는 미디어 권한을 허용해 FLAC/WAV/MP3를 스캔합니다.

</details>

## 개인정보와 보안

- **원격 수집 서버 없음**: 재생 기록, 공용 플레이리스트, EQ/DSP 설정은 사용자 기기 내부에만 저장되며, 오버라이드는 사용자가 켠 경우에만 동일 로컬 네트워크(LAN) 내에서만 동작합니다.
- **암호화 자격 증명 보관**: Android는 Keystore AES-256-GCM(`SecureVault`), Windows PC는 사용자 단위 DPAPI(`DataProtectionScope.CurrentUser`)로 토큰과 쿠키를 보호합니다.
- **오버라이드 전송 암호화**: 계정 식별자로 암호화 키(`AES-256-CBC`), 무결성 키(`HMAC-SHA256`), 해시 태그(`SHA-256`)를 분리 파생해 UDP 탐색 패킷에 원문 계정 정보가 노출되지 않으며, 45초 시간 창 및 일회용 논스로 재전송 공격을 차단합니다.

## 빌드

### Android
Gradle 없이 JDK 21 및 Android SDK Build-Tools 35(`aapt2`, `d8`, `zipalign`, `apksigner`)로 빌드합니다.

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1
```

빌드 후 `dist/PrismMusic_Android.apk`가 생성되며, 21개 Robolectric 테스트가 실행됩니다.

### Windows PC
Windows 기본 .NET Framework 4.8(`csc.exe`) 및 PowerShell 5.1 이상이 필요합니다.

```powershell
cd windows
powershell -ExecutionPolicy Bypass -File build.ps1
```

실행 시 `windows\dist\Prism.exe`가 생성됩니다.

## 라이선스

[MIT License](LICENSE)

삼성전자, Apple Inc., Creative Technology, Edifier, FiiO, iFi audio, Topping, Spotify AB, Google LLC와 무관한 개인 오픈소스 프로젝트입니다. 스크린샷 속 음원·앨범 아트의 권리는 각 권리자에게 있습니다.

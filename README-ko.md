<div align="center">

<img src="docs/images/icon.png" width="96" alt="프리즘 아이콘">

# 프리즘 (Prism)

**Spotify · YouTube Music · 내 기기 음악을 하나로 잇는 리퀴드 글래스 Android 음악 플레이어**

Java · Android 12+ · AGSL Liquid Glass · 공용 플레이리스트 · 비트퍼펙트 DSP

[![최신 버전](https://img.shields.io/github/v/release/Bundelldebug/prism-music-android?label=%EC%B5%9C%EC%8B%A0%20%EB%B2%84%EC%A0%84)](https://github.com/Bundelldebug/prism-music-android/releases/latest)
[![다운로드 수](https://img.shields.io/github/downloads/Bundelldebug/prism-music-android/total?label=%EB%8B%A4%EC%9A%B4%EB%A1%9C%EB%93%9C)](https://github.com/Bundelldebug/prism-music-android/releases)
[![라이선스](https://img.shields.io/github/license/Bundelldebug/prism-music-android?label=%EB%9D%BC%EC%9D%B4%EC%84%A0%EC%8A%A4)](LICENSE)

[**APK 다운로드**](https://github.com/Bundelldebug/prism-music-android/releases/latest) · [모든 릴리스](https://github.com/Bundelldebug/prism-music-android/releases) · [English](README.md)

<table>
<tr>
<td width="20%"><img src="docs/images/home.png" alt="프리즘 홈"></td>
<td width="20%"><img src="docs/images/player.png" alt="프리즘 재생 화면"></td>
<td width="20%"><img src="docs/images/sources.png" alt="음악 소스 전환"></td>
<td width="20%"><img src="docs/images/artist.png" alt="아티스트 상세"></td>
<td width="20%"><img src="docs/images/mixed-playlist.png" alt="공용 플레이리스트"></td>
</tr>
<tr>
<td align="center">홈</td>
<td align="center">재생 화면</td>
<td align="center">소스 전환 메뉴</td>
<td align="center">아티스트 화면</td>
<td align="center">공용 플레이리스트</td>
</tr>
</table>

</div>

> 위 다섯 장은 실기기 촬영 화면이며, 아래 `9.5 A1A3` 신규 기능·폴더블/태블릿·위젯 이미지는 Robolectric 테스트(`PrismUiTest`) 환경에서 예시 곡으로 렌더링한 캡처입니다. `9.5 A1A3`의 실기기 HWUI 리퀴드 글래스 복구, 블루투스 기기 매칭 및 런처 위젯 배치는 실기기에서 확인하지 못했습니다.

## 차례

[주요 기능](#주요-기능) · [9.5 A1A3 플랫폼 배지 및 블루투스 아이콘](#95-a1a3-플랫폼-배지-및-블루투스-아이콘) · [홈 화면 위젯](#홈-화면-위젯) · [설치](#설치) · [음악 서비스 연결](#음악-서비스-연결) · [개인정보와 네트워크](#개인정보와-네트워크) · [빌드](#빌드)

## 주요 기능

- **세 가지 음악 소스 통합**:
  - **Spotify**: 앱 내장 Web Playback SDK 직접 재생(Spotify 앱 불필요), Connect 원격 제어, 플레이리스트 관리(Premium 필요).
  - **YouTube Music**: 공식 Google 로그인 쿠키를 Keystore 암호화 저장소(`SecureVault`)에 보호 저장하며 홈/아티스트 확장 정보, 검색 분리 및 내장 지역 VPN(`미국`/`일본`)·커스텀 프록시 지원.
  - **내 기기 음악**: 고해상도 FLAC/WAV 재생, 멀티 디스크 앨범 묶기, 직접 커버 지정 지원.
- **혼합 공용 플레이리스트**: Spotify, YouTube Music, 로컬 곡을 한 플레이리스트에 담아 출처 배지와 함께 연속 재생합니다.
- **2가지 스타일 & 저전력 AOD**: **A 스타일**(AGSL 리퀴드 글래스 굴절)과 **G 스타일**(플랫 반투명 알약), 소스별 강조 색상 분리, 번인 방지 픽셀 이동 전체 화면 **OLED AOD**([AOD 미리보기](docs/images/aod-fullscreen.png))를 지원합니다.
- **멀티 가사 & 번역**: LRCLIB · NetEase(단어 단위 YRC/번역) · QQ · Kugou · SimpMusic · Musixmatch · 나무위키(가사 문단 정밀 추출) · lyrics.ovh와 선택적 기계 번역(기기 내 번역/DeepL/Google/Papago)을 지원합니다.
- **Hi-Res & 비트퍼펙트 어시스트**: Bluetooth/USB DAC 코덱·샘플레이트 실시간 표시, Android 14+ USB DAC 비트퍼펙트, 10밴드 EQ, 주요 칩셋 NPU **비트퍼펙트 어시스트**([미리보기](docs/images/bitperfect-assist.png))를 제공합니다.

### 9.5 A1A3 플랫폼 배지 및 블루투스 아이콘

<table>
<tr>
<td width="25%"><img src="docs/images/mini-platform.png" alt="미니 플레이어 플랫폼 아이콘"></td>
<td width="25%"><img src="docs/images/player-a-ytm.png" alt="A 스타일 펼친 재생 화면 배지"></td>
<td width="25%"><img src="docs/images/player-g-spotify.png" alt="G 스타일 펼친 재생 화면 배지"></td>
<td width="25%"><img src="docs/images/aod-fullscreen.png" alt="전체 화면 OLED AOD"></td>
</tr>
<tr>
<td align="center">접힌 미니 플레이어 글래스 복구</td>
<td align="center">A 스타일 YTM 배지</td>
<td align="center">G 스타일 Spotify 배지</td>
<td align="center">전체 화면 OLED AOD</td>
</tr>
</table>

<div align="center">
<img src="docs/images/bt-icons-gallery.png" width="760" alt="44종 실물 기반 블루투스 이어폰 및 헤드폰 아이콘">
</div>

- `9.5 A1A3`에서 전체 화면 재생기(`NowPlaying`)를 접은 뒤 하단 미니 플레이어의 리퀴드 글래스(블러·굴절) 효과가 빠지던 현상을 수정했습니다(`Glass` RenderNode/backdrop 디스플레이 리스트 복구 가드 및 `Dock` 캐시 초기화).
- 접힌 하단 미니 플레이어(`Dock`)와 펼친 전체 재생 화면(`NowPlaying`) 모두에 현재 곡의 플랫폼 아이콘을 표시합니다.
- **44종 실물 비례 기반 블루투스 아이콘** 전면 재설계 및 최신 기종 추가(Galaxy Buds 라인업 포함 총 49종 지원): AirPods(`2세대` · `3/4세대` · `Pro 1/2/3` · `Max`), Beats(`Studio/Solo` · `Fit Pro` · `Studio Buds` · `Powerbeats 2`), Sony(`WH-1000XM5` · `WH-1000XM6` · `WH-1000XM4` · `WF-1000XM5` · `WF-1000XM6` · `LinkBuds Open` · `LinkBuds Fit`), JBL(`Tour Pro` · `Tour One M2/M3`), AKG(`N5/N400` · `N9/N700`), Bang & Olufsen(`Beoplay H100/H95` · `EX/Eleven` · `EQ`), Bowers & Wilkins(`Px7 S3/Px8 S2` · `Pi8`), OnePlus(`Buds 4/Pro 3` · `Nord Buds 3`), OPPO(`Enco X3` · `Enco Air4`), vivo(`TWS 5`), Huawei(`FreeBuds Pro 4` · `6i/5i/SE` · `5/6` · `FreeClip` · `FreeArc` · `Studio`), Nothing(`Ear/Ear (a)` · `Ear (open)` · `Headphone (1)`), Bose(`QC Ultra` · `QC Earbuds`), Sennheiser(`Momentum 4` · `MTW4`), Google(`Pixel Buds Pro 2`), Marshall(`Major/Monitor`)을 지원합니다.

### 다크 모드 · 폴더블 · 태블릿

<table>
<tr>
<td width="25%"><img src="docs/images/home-dark.jpg" alt="다크 모드 홈"></td>
<td width="25%"><img src="docs/images/queue.jpg" alt="대기열"></td>
<td width="25%"><img src="docs/images/fold-player.jpg" alt="폴더블 재생 화면"></td>
<td width="25%"><img src="docs/images/tablet-home.jpg" alt="태블릿 홈"></td>
</tr>
<tr>
<td align="center">다크 모드 홈</td>
<td align="center">대기열 및 반복</td>
<td align="center">폴더블 펼침 화면</td>
<td align="center">태블릿 화면</td>
</tr>
</table>

## 홈 화면 위젯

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

앨범 아트, 플랫폼 배지, 진행 막대, 5개 컨트롤(좋아요·이전·재생/일시정지·다음·대기열)과 최대 3곡의 **다음 재생** 목록을 홈 화면에서 바로 조작할 수 있습니다.

## 설치

**요구 사양:** Android 12 (API 31) 이상

1. [최신 릴리스](https://github.com/Bundelldebug/prism-music-android/releases/latest)에서 `PrismMusic_Android.apk`를 받아 설치합니다(또는 **스테이트** / 앱 내 **설정 → 정보 → 업데이트 확인**).
2. 알 수 없는 출처 앱 설치 안내가 나타나면 허용해 주세요.

> **자체 서명 APK입니다.** Play 프로텍트 확인 창이 뜰 수 있습니다. 앱 내 업데이터는 GitHub Releases HTTPS URL과 기존 서명 인증서 SHA-256을 검증합니다.

## 음악 서비스 연결

<details>
<summary><b>Spotify 연결 (최초 1회)</b></summary>

1. <https://developer.spotify.com/dashboard>에서 앱을 만들고 **Web API**를 체크합니다.
2. Redirect URI에 `prismmusic://callback`을 등록합니다.
3. (개발 모드) User Management에 본인 Spotify 계정을 추가합니다.
4. 앱 → 설정 → Spotify → Client ID 입력 → 연결 (PKCE 방식, Spotify Premium 필요).

</details>

<details>
<summary><b>YouTube Music 및 내 기기 음악</b></summary>

- 설정 → YouTube Music에서 Google 계정으로 로그인할 수 있으며, 무료 재생 IP 제한 시 내장 VPN(`미국`/`일본`) 또는 프록시를 선택할 수 있습니다.
- 내 기기 음악 권한을 허용하면 로컬 FLAC/WAV/MP3를 즉시 스캔하여 재생합니다.

</details>

## 개인정보와 네트워크

- **수집 서버 없음**: 재생 기록, 공용 플레이리스트, EQ/DSP 설정은 기기 내부에만 저장됩니다.
- **암호화 보안**: Spotify OAuth 토큰, Google 쿠키, 번역 API 키는 Android Keystore AES-256-GCM(`SecureVault`)으로 암호화 보관되며 `network_security_config`로 HTTPS를 강제합니다.

## 빌드

Gradle 없이 JDK 21 및 Android SDK Build-Tools 35(`aapt2`, `d8`, `zipalign`, `apksigner`)로 빌드합니다.

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
```

빌드 후 `dist/PrismMusic_Android.apk`가 생성되며 `.\tests\ui\run.ps1`로 20개 Robolectric 테스트를 실행할 수 있습니다.

## 라이선스

[MIT License](LICENSE)

삼성전자, Apple Inc., Spotify AB, Google LLC와 무관한 개인 오픈소스 프로젝트입니다. 스크린샷 속 음원·앨범 아트의 권리는 각 권리자에게 있습니다.

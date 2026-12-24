<div align="center">

<img src="docs/images/icon.png" width="96" alt="프리즘 아이콘">

# 프리즘 (Prism)

**Spotify · YouTube Music · TIDAL · 내 기기 음악을 하나로 잇고 Wi-Fi·Tailscale·블루투스 기기 간 오버라이드까지 지원하는 Android · Android TV · Wear OS · Windows · Linux 통합 리퀴드 글래스 음악 플레이어**

Android · Android TV · Wear OS (Java · API 31+) · Windows PC (WinForms · WebView2) · Linux (Electron) · AGSL / 셰이더 리퀴드 글래스 · 암호화 LAN / 블루투스 오버라이드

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
<td align="center">Windows PC 메인 화면 · Spotify 시작 강조색 (9.5 A1A9)</td>
<td align="center">Windows PC 재생 화면 · Ultra / Hi-Res+ · 새로고침 버튼</td>
</tr>
</table>

</div>

> 위 Android 다섯 화면은 실기기 촬영 화면이며, `9.5 A1A4`–`9.5 B1A5` 신규 기능·최적화는 Android Robolectric(`PrismUiTest`, 40개 테스트)·Android 에뮬레이터(백그라운드 동결/네트워크 차단, 대기 서비스, 상시 BLE 광고와 유휴 시 중지)와 Windows PC `Prism.exe` (`9.5 A1A9`–`9.5 A1B2`) DevTools E2E로 검증했습니다. 실기기 프레임 체감·두 실기기 간 물리 네트워크/BLE 오버라이드 전송·백그라운드 프로세스 부활·실계정 스트리밍 출력은 실기기 환경에서 직접 확인하지 못했습니다.

## 차례

[9.5 B1C1 주요 변경 사항](#95-b1c1-주요-변경-사항) · [9.5 B1B8](#95-b1b8-주요-변경-사항) · [9.5 B1B5](#95-b1b5-주요-변경-사항) · [9.5 B1B4](#95-b1b4-주요-변경-사항) · [주요 기능](#주요-기능) · [홈 화면 위젯](#홈-화면-위젯-android) · [설치](#설치) · [음악 서비스 연결](#음악-서비스-연결) · [개인정보와 보안](#개인정보와-보안) · [빌드](#빌드)

## 9.5 B1C1 주요 변경 사항

- **자체 음량 분석(LUFS) + 캐시**(Android · Windows · Linux): ReplayGain/R128 태그가 없는 기기 음악의 음량을 EBU R128 / ITU-R BS.1770-4 K-가중 게이티드 LUFS로 직접 측정해 캐시에 저장하고 곡마다 맞춥니다. 재생 중 백그라운드 자동 측정 및 설정의 "태그 없는 곡 음량 분석" 일괄 실행을 지원합니다.
- **재시작 시 재생 세션·대기열 복원**(Android · Windows · Linux): 마지막 곡, 재생 위치, 대기열(최대 300곡), 셔플·반복 상태를 저장하고 앱 재시작 시 자동 재생 없이 일시정지 상태로 복원합니다.
- **파일 내장 가사 + 옆 `.lrc` 자동 로드**(Android · Windows · Linux): 같은 폴더의 `.lrc` 파일과 ID3v2 `USLT`/`SYLT`, FLAC/Ogg/Opus `LYRICS`/`UNSYNCEDLYRICS`/`SYNCEDLYRICS`, MP4 `©lyr` 내장 가사를 온라인 조회보다 먼저 불러옵니다.
- **로컬 폴더 탐색 & 필터**(Android · Windows · Linux): 기기 음악을 폴더별로 탐색하고, 최소 곡 길이 필터(끔/15초/30초/60초)와 제외할 폴더를 설정할 수 있습니다.
- **대기열 드래그 순서 변경 & 삭제**(Android · Windows · Linux): 대기열에서 드래그 핸들로 순서를 바꾸고 비재생 곡을 바로 삭제할 수 있습니다.
- **M3U / M3U8 플레이리스트 가져오기·내보내기**(Android · Windows · Linux): `.m3u`/`.m3u8` 파일을 공용 플레이리스트로 가져오거나, 공용 플레이리스트를 표준 UTF-8 `.m3u8`로 내보냅니다.
- **PC 백업/복원 & Android ↔ PC 상호 호환**: Windows·Linux에도 `format: 1` ZIP 백업/복원을 추가했고, 설정 키 매핑 및 `recap`/`smart`/`shared` 병합으로 Android 백업과 호환됩니다.
- **"폰에서 가져오기(`DeviceLink`)" PC 확장**: Windows(BCrypt P-256 ECDH + AES-256-GCM)·Linux(`node:crypto`)에 QR/6자리 확인 코드 수신 서버를 추가했고, Android에 연결 코드 직접 입력을 추가했습니다.
- **Linux BLE 오버라이드 GATT 서버**: Linux(`linux/src/ble.js`)에 BlueZ GATT 서버와 상시 peripheral 광고, 미등록 기기 GATT hello 탐색을 추가했습니다.
- **편의 기능 통일**: Windows/Linux 취침 타이머에 "현재 곡이 끝나면 정지"를 추가했고, 전 플랫폼 설정 → 콘텐츠에 "커버 쇼케이스 홈" 전환 스위치를 노출했습니다.

**확인하지 못한 것:** 실제 휴대폰·폴더블에서의 음량 측정/폴더 탐색/드래그/M3U/백업 실사용, 실제 Bluetooth GATT 연결(Linux 포함), 폰↔PC 실제 네트워크 QR 페어링, 로그인한 Spotify/YTM/TIDAL 쇼케이스 재생, Linux 앱 실행.

## 9.5 B1B8 주요 변경 사항

- **앱을 켜 둔 동안의 배터리 사용을 줄였습니다**(Android). 움직이는 부분은 화면에 보일 때만, 필요한 만큼만 다시 그립니다. 에뮬레이터에서 잰 CPU 사용은 재생 중 홈 화면이 약 3분의 1 이하, 가사 화면이 절반 이하입니다. 설정에 배터리 절약(자동/항상/끔)이 생겼습니다.
- **음량 평준화가 파일에 저장된 ReplayGain·R128 값을 씁니다**(기기 음악). 앨범을 순서대로 들으면 앨범 값, 섞어 들으면 곡 값을 씁니다. 값이 없는 곡은 평균만큼만 줄이므로 곡마다 맞춰지지는 않습니다.
- **백업과 복원**(Android): 설정, 플레이리스트, 리캡, 저장한 가사, 직접 고른 커버를 파일 하나로 저장합니다. 로그인 정보는 들어가지 않습니다.
- **Windows·Linux**: Spotify, YouTube Music, TIDAL 홈에도 큰 커버가 나오고, 앨범·플레이리스트 안에서 검색하면 위쪽이 접힙니다.
- "최근 추가한 곡" 스마트 플레이리스트가 비어 있거나 모든 곡을 보여 주던 문제를 고쳤습니다.

**확인하지 못한 것:** 실제 휴대폰에서의 배터리 절감량, 로그인한 서비스 홈의 재생 버튼, Linux에서의 실행.

## 9.5 B1B5 주요 변경 사항

- **백그라운드 배터리 사용을 크게 줄였습니다.** 재생 중 알림·잠금화면 컨트롤·홈 화면 위젯을 매초 다시 만들지 않고, 내용이 바뀔 때만 고칩니다. 화면이 꺼져 있으면 위젯은 켜질 때 한 번에 맞춥니다. 알림이나 잠금화면에서 멈춘 뒤 30초가 지나면 숨은 YouTube Music·Spotify·TIDAL 플레이어도 쉬고, 크로스페이드 확인은 곡 끝 무렵에만 촘촘히 합니다. 기능은 그대로입니다.
- **Wear OS**: 워치로 폰을 조작할 때 앨범 커버가 나옵니다(폰 앱이 닫혀 있었거나 커버가 늦게 정해진 경우 포함). 워치의 진행 중 활동(워치 페이스·최근 앱)이 프리즘으로 잡히고, 누르면 프리즘 플레이어가 열립니다.
- **비트퍼펙트 어시스트**(ssch71님의 풀 리퀘스트): 바뀐 것이 없으면 효과를 다시 만들지 않고, 어시스트가 켜져 있으면 이퀄라이저가 비켜 주며, 스냅드래곤 865/870을 지원합니다.

## 9.5 B1B4 주요 변경 사항

- **기기 음악 홈 새 디자인: 커버 쇼케이스.** 큰 앨범 커버를 옆으로 넘기면 화면 위쪽이 앞에 있는 커버 색으로 바뀝니다. 바로 아래에서 재생·셔플하고, 그 아래에 스마트 플레이리스트, 최근 재생, 많이 들은 곡, 아티스트가 이어집니다.
- **스마트 플레이리스트**: 규칙(재생 횟수, 마지막 재생, 추가한 날, 길이, 제목, 아티스트, 앨범)으로 저절로 채워지는 플레이리스트입니다. 모든 규칙/하나라도, 정렬, 곡 수 제한을 고를 수 있고, 많이 들은 곡·최근 추가한 곡·한동안 안 들은 곡·아직 안 들은 곡 네 개가 기본으로 들어 있습니다. 프리즘에서 들은 기록을 씁니다.
- **서비스 간 플레이리스트 옮기기**: 플레이리스트를 Spotify, YouTube Music, TIDAL, 프리즘 공용 플레이리스트, 이 기기의 음악으로 복사합니다. 곡마다 제목·아티스트·길이로 찾고, 못 찾은 곡은 목록으로 알려 줍니다.
- **끊김 없는 재생과 크로스페이드**(기기 음악): 다음 곡을 미리 불러 틈 없이 이어 주거나, 최대 12초 동안 두 곡을 겹쳐 줍니다. 같은 앨범 곡끼리는 페이드 없이 이을 수 있습니다.
- **Android Auto**: 차에서 최근 재생, 스마트 플레이리스트, 앨범, 아티스트, 공용 플레이리스트를 고르고 음성으로 곡을 찾을 수 있습니다.
- **Wear OS 타일과 시계 화면 컴플리케이션**: 시계 화면에서 한 번 넘기면 지금 곡과 커버, 이전/재생/다음 버튼이 나오고, 컴플리케이션은 시계 화면에 곡 제목을 보여 줍니다.
- **Android TV 홈 화면**: 최근 들은 곡, 스마트 플레이리스트, 앨범이 담긴 프리즘 줄과, 중간에 멈춘 곡의 "이어서 듣기" 카드가 생깁니다. 리모컨 마이크 버튼으로 음성 검색을 하고, "프리즘에서 … 틀어 줘"는 가장 잘 맞는 곡을 바로 재생합니다.
- **PC 오버라이드**: 다른 네트워크에 있는 휴대폰이 블루투스만으로 PC를 찾아 노래를 보낼 수 있고(PC도 블루투스로 응답), PC가 자기 주소를 다른 기기 주소로 착각하지 않습니다.

**실제 기기에서 확인하지 못한 것:** 타일·컴플리케이션·TV 음성 키는 에뮬레이터에서 확인했습니다. Android Auto, 실제 Google TV의 홈 줄, 실제 휴대폰의 크로스페이드, 실제 휴대폰과 PC 사이의 블루투스 오버라이드, 각 음악 서비스에 플레이리스트 만들기(이 환경에 로그인한 계정 없음)는 확인하지 못했습니다.

## 이전 9.5 B1B3 주요 변경 사항

이제 프리즘을 휴대폰, TV, 워치, Windows PC, Linux PC에서 쓸 수 있고, 오버라이드로 이 기기들 사이에서 음악을 넘길 수 있습니다.

- **Android TV / Google TV**: 리모컨으로 쓰는 큰 화면 UI입니다. 홈, 검색, 보관함, 전체 화면 플레이어, 싱크 가사, 대기열이 있습니다. 휴대폰과 같은 APK를 설치합니다.
- **Wear OS 새로 제작**: 둥근 화면과 크라운에 맞춘 플레이어, 보관함, 대기열, 가사, 출력 기기 선택입니다. 휴대폰을 조작하거나, 워치에서 직접 재생하거나, 다른 기기에서 재생 중인 곡을 끌어올 수 있습니다. 역시 같은 APK입니다.
- **Linux (x86_64)**: Windows판과 같은 화면과 기능입니다. Spotify·TIDAL용 Widevine, 데스크톱 미디어 컨트롤(MPRIS), 출력 기기 이름 표시, 트레이, 자동 업데이트를 지원합니다.
- **휴대폰으로 TV·워치 설정**: TV의 **설정 → 폰에서 가져오기**에서 나온 코드를 휴대폰으로 찍거나, 휴대폰에서 TV를 고릅니다. 두 화면에 같은 숫자 6자리가 나오고, 양쪽에서 확인하면 오버라이드 보안 키, YouTube Music 로그인, 프리즘 설정이 암호화된 연결로 TV에 옮겨집니다. Spotify와 TIDAL은 휴대폰에서 로그인 화면을 열고 결과는 TV만 보관하므로, 한쪽이 로그아웃되지 않습니다. 워치는 페어링된 휴대폰에서 같은 방식으로 가져옵니다.
- **오버라이드**: 기기의 예전 주소를 다른 기기가 쓰고 있을 때 노래를 받지 못하던 문제를 고쳤습니다. Windows와 Linux도 메시지에 받는 기기를 표시합니다.

**워치에서 안 되는 것:** Spotify와 TIDAL은 워치에서 직접 재생되지 않고 휴대폰 리모컨으로만 쓸 수 있습니다. YouTube Music은 YouTube가 스트림을 바로 내주는 곡만 워치에서 재생됩니다.

**실제 기기에서 확인하지 못한 것:** TV·워치·Linux판은 에뮬레이터와 가상 머신에서 화면, 로컬 재생, TV 연결, 휴대폰·TV·워치·Linux 사이의 오버라이드를 확인했습니다. TV·워치·Linux에서의 음악 서비스 로그인, 실제 워치와 휴대폰 연결, Linux의 블루투스 오버라이드는 확인하지 못했습니다. Linux 앱 안에서는 Google이 로그인을 거부할 수도 있습니다.

## 이전 9.5 B1A5 주요 변경 사항

`9.5 B1A1`–`9.5 B1A5` 내용입니다 (Android와 Windows PC는 같은 버전으로 함께 배포).

- **오버라이드가 기기를 제대로 찾도록 (Android · PC)**:
  - **백그라운드 폰이 다시 응답 (B1A3)**: Android 15부터 백그라운드 앱은 얼고 네트워크가 막혀서, 주머니 속 폰이 끌어오기에 응답하지 못했습니다(PC에서 "연결이 강제로 끊김"). 오버라이드가 켜져 있으면 조용히 접힌 대기 알림 하나로 수신을 유지하고, 부팅 후에도 다시 켜지며, 배터리 최적화 제외를 한 번 물어봅니다.
  - **PC·Tailscale 없이 폰끼리 찾기 (B1A4)**: 공유기가 Wi-Fi 기기 사이 신호를 막으면 폰끼리 서로를 못 봤습니다. 이제 같은 Wi-Fi 대역을 직접 찾아보고, 기기끼리 아는 주소(사설망·Tailscale만)를 암호화된 인사 안에서 나눠 가집니다.
  - **와이파이가 달라도 블루투스로 (B1A5, Android)**: 근처 폰·태블릿은 다른 Wi-Fi·모바일 데이터·Tailscale 없음이어도 목록에 뜨고 Spotify·YouTube Music·TIDAL을 이어받습니다. 그동안 블루투스가 실제로 동작하지 않던 원인(12초 뒤 광고 꺼짐, 블루투스로 찾은 기기를 목록에 추가하지 않음, GATT 전송 순서 버그, 응답 유실, 계정이 다르면 못 알아봄 — 이제 보안 키 태그로 광고)을 고쳤습니다.
  - **배터리 (B1A5)**: 하드웨어 깨우기 필터가 진짜 깨우기 요청에만 반응합니다(근처 프리즘 광고마다 깨어나던 문제 해결). 두 기기가 서로를 계속 깨우던 문제를 없앴고, 화면이 꺼져 있고 재생 중이 아니면 광고를 멈추며, 블루투스 스캔은 화면이 켜져 있을 때만 합니다.
  - **이 기기 이름·아이콘 설정 (B1A3)**: **설정 → 오버라이드**에서 다른 기기에 보일 이름과 아이콘(휴대폰·폴더블·태블릿·PC·워치)을 정할 수 있습니다. 이름이 다 안 들어가면 출력 칩은 원형 아이콘만 보입니다.
  - 상대 계정 태그가 없을 때 공용 키로 보내는 폴백 (B1A2).
- **출력 기기 시트 (B1A2, Android)**: 휴대폰 스피커·블루투스·USB·유선, 다른 프리즘 기기, Spotify Connect, 캐스트, 음량, 오디오 파이프라인을 한 시트에서.
- **가사 (B1A1–B1A2)**: 소스 8종 추가(lrc.red·BiniLyrics·BetterLyrics/Portato·LyricsPlus·Unison·YouTube Music·Genius, 단어 싱크 병렬 경주), 로마자/번역 버튼, 제목 아래 곡 진행을 따라가는 한 줄 가사, 실제로 찾은 출처만 보여 주는 출처 선택, 가사 저장(즉시 표시), 가사 몰입(컨트롤이 내려감).
- **YouTube Music 광고 차단 (B1A5, Android · PC)**: 곡 정보 응답에서 광고 일정(`adPlacements`·`playerAds`·`adSlots`)을 빼서 광고가 예약되지 않게 했습니다. 기존 음소거·건너뛰기·16배속은 보조로 유지. **설정 → YouTube Music**에서 켜고 끕니다.
- **그 외 (B1A1–B1A3)**: 카드형 더 보기 메뉴(좋아요/싫어요·라디오·다음에 재생·다운로드·수면 타이머·노래 정보), 공유 가능한 리캡 스토리, YouTube Music 구독 버튼, 당겨서 새로고침, 커버 로딩 스피너, 새 흰색/검은색 앱 아이콘, TIDAL 아티스트 상세 수정(PR #14), 나무위키 가사 가져오기(PR #13), 폴더블 펼침 화면 쏠림 수정.

## 이전 9.5 A1B2 주요 변경 사항

- **안드로이드 앱 종료·백그라운드 상태 오버라이드 송·수신 개선 (Android)**:
  - `MainActivity.onDestroy()`에서 오버라이드가 켜져 있을 때도 리스너를 종료하던 문제를 수정하고, 헤드리스 부팅·웨이크 진입점(`PrismApp`, `PrismWakeReceiver`) 및 `SpotifyWeb.whenReady()` 콜드 스타트 재생 대기를 적용해 상시 알림 없이 백그라운드·종료 상태 오버라이드 송수신을 지원합니다.
- **동일 Wi-Fi 미연결 근거리 BLE Wake + 암호화 GATT 오버라이드 (Android · Windows PC)**:
  - 공유기에 함께 연결되지 않은 상태에서도 블루투스 `0x7052` 하드웨어 패시브 스캔으로 꺼진 앱을 깨우고, TCP(LAN/Tailscale) 연결 불가 시 기존 `AES-256-CBC + HMAC-SHA256` 암호화 봉투를 BLE GATT 분할 청크로 전송하는 폴백(`BleOverride.java` / `BleOverride.cs`)을 추가했습니다(패이로드·청크 재조립 Robolectric 테스트 검증).

## 이전 9.5 A1B1 주요 변경 사항

- **폴더블 UI 뒤로가기(`<`) 버튼 오른쪽 안전 영역 배치 (Android)**:
  - 폴더블 펼침/와이드 커버 오른쪽 레일 환경에서 뒤로가기 버튼을 상단 오른쪽 `[재생 소스 전환 | 계정]` 세로 알약 바로 아래 안전 영역(`Dock.railFor`)에 배치하고 터치 히트 영역과 콘텐츠 안전 여백을 일관되게 맞췄습니다.
- **PC 버전 좋아요 표시한 곡 보관함 섹션 복원 (PC)**:
  - Windows PC판 왼쪽 사이드바 보관함과 플레이리스트 상단 고정 카드에 **좋아요 표시한 곡(`liked`)** 전용 화면을 추가하여 Spotify·YouTube Music·내 기기 좋아요 트랙을 통합 표시·재생합니다.
- **자체 분기별 · 연말 리캡 및 Spotify 공식 연말 결산 연동 (Android · PC)**:
  - 통합(`프리즘`)·Spotify·YT Music·로컬 리캡에 **분기별(`YYYY-Q1`~`Q4`)** 및 **연말 리캡(`YYYY년 연말`)** 기간 필터, 고유 곡/아티스트 수, 월별 최다 감상 통계를 추가했습니다.
  - Spotify 리캡에 **연말 리캡(Wrapped)** 탭을 추가해 Spotify 공식 결산 플레이리스트(*Your Top Songs* / *내 최애 곡* / *연말 결산*)를 페이지네이션 조회로 자동 불러와 표시합니다.
- **오프라인(앱 꺼짐) 기기 오버라이드 목록 유지 & PC 창 닫기 시 Windows 순정 SMTC 정리 (Android · PC)**:
  - 같은 계정으로 페어링되었던 기기가 종료되더라도 30일간 기억해 오버라이드 목록에 **앱 꺼짐 (대기)** 상태로 표시하며(원격 재생 CD 알약은 띄우지 않음), 선택 시 30초 대기 후 상대 앱이 켜지면 자동 전송합니다. Android 상시 백그라운드 알림은 띄우지 않으며 Wear OS 워치 아이콘(`DEVICE_WATCH` / `deviceWatch`)을 추가했습니다.
  - Windows PC판 창을 닫거나 트레이로 숨길 때 재생을 멈추고 Windows 순정 미디어 컨트롤(`SystemMediaTransportControls` `IsEnabled = false` + `ClearAll()`) 및 WebView2 `MediaSession` 상태를 완전히 초기화합니다.

## 이전 9.5 A1A9 주요 변경 사항

- **G 스타일 One UI 8.5/9.0 상·하단 플로팅 바 & 스크롤 전환 풀체인지 (Android · PC)**:
  - 스크롤 최상단에서는 `<` 뒤로가기 및 상단 액션 아이콘이 배경 위에 깔끔하게 직접 놓이고, 아래로 스크롤하면 불투명 유리 원형 버튼과 캡슐 알약이 그림자와 함께 부드럽게 떠오르도록 개편했습니다.
  - 하단 플로팅 탭 알약(`unifiedG`)을 참고 영상의 One UI 8.5/9.0 스타일에 맞춰 부드러운 중립 반투명 선택 캡슐(`0x15000000` 라이트 / `0x26FFFFFF` 다크)과 스크롤 다운 시 아래로 자연스럽게 숨고 올라오는 모션으로 개편했습니다.
- **원격 회전 CD 커버 구멍 제거 & 검색 버튼 위 배치 (Android · PC)**:
  - 중앙 스핀들 구멍을 제거해 원형 앨범 커버 전체가 깔끔하게 회전하며, 배치를 왼쪽 끝이 아닌 검색 버튼 위쪽(A 스타일 검색 버튼 위 / G 스타일 검색 슬롯 위 / 폴더블 오른쪽 레일 위 / 태블릿·PC 우측 하단)으로 변경했습니다.
- **오버라이드 안정성 및 모바일↔PC CD 이어받기 수정 (Android · PC)**:
  - Android에서 다른 기기(PC 등)의 Spotify 재생 폴링을 내 기기 재생으로 오인해 CD 대신 일반 알약으로 덮이던 버그를 `Player.playingLocally()` 판별로 해결했습니다.
  - PC판 `handlePullRequest` 필드 매핑(`senderId`/`senderHost`/`senderPort`) 오류를 수정하고 pull 시 다중 IP 전달 및 Spotify SDK 사전 준비를 추가해 양방향 원터치 CD 끌어오기가 정확히 동작하도록 개선했습니다.
- **부드러운 투명 리퀴드 글래스 알약 오버라이드 애니메이션 (Android · PC)**:
  - 어두운 배경 틴트·어두운 오버레이를 걷어내고 `NowPlaying` 블러 아트워크(`bgNode`)를 직접 굴절시키는 투명한 리퀴드 글래스 알약과 스프링 호버 축소(`ovHoverSpring`), 손 뗄 때 지연 없는 흡수 모션을 적용했습니다.
- **와이드 커버 화면 오른쪽 버튼 배치 & 안전 영역 옵션 (Android)**:
  - 설정 → 화면에 **와이드 커버 화면 오른쪽 버튼 배치**(`cover_right_rail`) 옵션을 추가하고 오른쪽 버튼 열 전체(`sideInset()`)를 콘텐츠 안전 영역으로 분리했습니다.

<table>
<tr>
<td width="50%"><img src="docs/images/pc-override-pill-hover.png" alt="프리즘 PC 가사 열림 상태에서 리퀴드 글래스 알약 드래그"></td>
<td width="50%"><img src="docs/images/pc-remote-cd.png" alt="프리즘 PC 원격 재생 중 원형 리퀴드 글래스 CD 알약"></td>
</tr>
<tr>
<td align="center">가사 열림 상태에서 커버 컬러 웨이브 &amp; 리퀴드 글래스 알약 드래그 (9.5 A1A7 PC)</td>
<td align="center">다른 기기 재생 중 좌하단 회전 CD 커버 원터치 이어받기 알약 (9.5 A1A7 PC)</td>
</tr>
<tr>
<td width="50%"><img src="docs/images/pc-lyrics-editor.png" alt="프리즘 PC 로컬 가사 및 템플릿 편집기"></td>
<td width="50%"><img src="docs/images/pc-override-suck.png" alt="프리즘 PC 오버라이드 빨려들어가기 및 폴더블 아이콘"></td>
</tr>
<tr>
<td align="center">로컬 가사 편집 &amp; 템플릿 가져오기 검사 (9.5 A1A6 PC)</td>
<td align="center">오버라이드 빨려들어가기 &amp; 폴더블 기기 표시 (9.5 A1A6 PC)</td>
</tr>
<tr>
<td width="50%"><img src="docs/images/pc-override-drag.png" alt="프리즘 PC 앨범 커버 롱프레스 오버라이드 드래그"></td>
<td width="50%"><img src="docs/images/pc-override.png" alt="프리즘 PC 오버라이드 애니메이션"></td>
</tr>
<tr>
<td align="center">앨범 커버 롱프레스 &rarr; 상단 독 드래그 오버라이드 (PC)</td>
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
- **멀티 가사 & 번역**: LRCLIB · NetEase(단어 단위 YRC/번역) · QQ · Kugou · SimpMusic · lrc.red · BiniLyrics · BetterLyrics · LyricsPlus · Unison · YouTube Music · Genius · Musixmatch · 나무위키(가사 문단 추출) · lyrics.ovh, 실제로 찾은 출처만 보여 주는 출처 선택, 로마자 표기, 선택적 기계 번역(기기 내 번역/DeepL/Google/Papago)을 지원합니다.
- **오버라이드(기기 간 이어듣기)**: 같은 보안 키를 쓰는 안드로이드 폰·폴더블·태블릿·Windows PC 사이에서 재생을 넘기고 끌어옵니다. 같은 Wi-Fi(대역 직접 탐색)·Tailscale, 근처 안드로이드 기기끼리는 네트워크가 달라도 블루투스로 연결됩니다. 기기 이름·아이콘은 직접 정할 수 있습니다. 로컬 음악은 같은 네트워크나 Tailscale이 필요하고, PC의 블루투스는 이미 아는 기기를 깨우고 보내는 것만 합니다.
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

### Android TV · Wear OS (`PrismMusic_Android.apk`)
**요구 사양:** Android TV / Google TV 12 이상, Wear OS 4 이상
- 같은 APK를 TV나 워치에 설치하고(예: `adb install PrismMusic_Android.apk`, TV의 파일 관리자), 설정에서 휴대폰과 연결합니다.

### Linux (`Prism_Linux_amd64.deb` / `Prism_Linux_x86_64.tar.gz`)
**요구 사양:** 64비트 PC(x86_64). Debian 12, Ubuntu 22.04 이상 또는 다른 최신 데스크톱 배포판
- **Debian·Ubuntu·Mint:** `sudo apt install ./Prism_Linux_amd64.deb`. 새 버전도 같은 방법으로 설치합니다.
- **그 외:** `Prism_Linux_x86_64.tar.gz`를 풀고 `./prism-music/install.sh`를 실행합니다(관리자 권한 불필요, `--remove`로 삭제). 이 설치본은 스스로 업데이트됩니다.
- Ubuntu 23.10 이상은 패키지로 설치한 프로그램만 샌드박스를 쓸 수 있으므로 `.deb`를 사용하세요.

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
- **오버라이드 전송 암호화 (LAN / Tailscale / 블루투스)**: TCP와 BLE GATT 모두 같은 암호화 봉투를 쓰고, 블루투스 광고에는 익명 태그와 4바이트 기기 해시만 담깁니다. 같은 대역 탐색은 TCP 연결만 열어 보고, 인사 자체는 보안 키로 암호화됩니다. 계정 식별자로 암호화 키(`AES-256-CBC`), 무결성 키(`HMAC-SHA256`), 해시 태그(`SHA-256`)를 분리 파생해 UDP 탐색 패킷에 원문 계정 정보가 노출되지 않으며, 45초 시간 창 및 일회용 논스로 재전송 공격을 차단합니다.

## 빌드

### Android
Gradle 없이 JDK 21 및 Android SDK Build-Tools 35(`aapt2`, `d8`, `zipalign`, `apksigner`)로 빌드합니다. APK 하나가 휴대폰·태블릿·TV·워치에서 모두 동작합니다.

휴대폰과 워치 연결에는 [Google Maven 저장소](https://maven.google.com)의 다음 파일이 `<toolchain>\gms`에 필요합니다: `play-services-wearable-20.0.1.aar`, `play-services-base-18.5.0.aar`, `play-services-basement-18.9.0.aar`, `play-services-tasks-18.2.0.aar`, `collection-1.0.0.jar`.

Wear OS 타일과 컴플리케이션에는 `<toolchain>\wear`의 AndroidX 라이브러리가 필요합니다. 툴체인 폴더에서 `python getwear.py`를 실행하면 Google Maven 저장소와 Maven Central에서 받습니다(Wear Tiles 1.1.0, Wear 시계 화면 컴플리케이션 1.3.0과 그 의존 라이브러리).

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1
```

빌드 후 `dist/PrismMusic_Android.apk`가 생성되며, 66개 Robolectric 테스트가 실행됩니다.

### Windows PC
Windows 기본 .NET Framework 4.8(`csc.exe`) 및 PowerShell 5.1 이상이 필요합니다.

```powershell
cd windows
powershell -ExecutionPolicy Bypass -File build.ps1
```

실행 시 `windows\dist\Prism.exe`가 생성됩니다.

### Linux
`node`, `npm`, `curl`, `unzip`, `dpkg-deb`가 필요합니다.

```bash
cd linux
./build.sh
```

`linux/dist/Prism_Linux_x86_64.tar.gz`와 `linux/dist/Prism_Linux_amd64.deb`가 생성됩니다. 화면은 `windows/app`을 그대로 쓰고 페이지 스크립트도 Windows 소스에서 읽으므로, 그곳을 고치면 두 버전에 함께 반영됩니다.

## 라이선스

[MIT License](LICENSE)

삼성전자, Apple Inc., Creative Technology, Edifier, FiiO, iFi audio, Topping, Spotify AB, Google LLC와 무관한 개인 오픈소스 프로젝트입니다. 스크린샷 속 음원·앨범 아트의 권리는 각 권리자에게 있습니다.

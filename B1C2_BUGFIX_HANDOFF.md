# Prism `9.5 B1C2` 긴급 버그 수정 인계 문서

> 버전 유지: Android `9.5 B1C2` (`versionCode="305"`), Windows `9.5 B1C2` (`9.5.2157.0`).
> 기준 커밋: `3103376` (`Prism 9.5 B1C2: 14 feature/UI updates + expanded Rust core for Windows`).
> 규칙: **GitHub push 금지**, **`wear/` 수정 금지**, 사용자 노출 UI에 `"One UI"` 문구 금지.

---

## 진행 체크리스트
- [x] **Phase 1.1**: Rust PBKDF2-SHA256 (`windows/native/prism_scan/src/extra.rs`) + RFC 6070 테스트
- [x] **Phase 1.2**: C# `NativeRust.cs`, `OverrideService.cs`, `Library.cs` 선별 WinRT, `Program.cs`, `MainWindow.WebViews.cs`, `Smtc.cs`, `MainWindow.Commands.cs`
- [x] **Phase 1.3**: Windows PC JS/CSS 버그 수정 + Rust(14/14)/JS(43/43) 검증 + Windows 빌드 & `%LOCALAPPDATA%\Programs\Prism` 설치
- [x] **Phase 2**: Item 9 (SystemUI 미디어 출력 재부팅 치명 버그) + Item 5 (삼성 Now Bar `Notification.ProgressStyle`)
- [x] **Phase 3**: Item 2 (BitChord `bannerBottom` + `0.42` smootherStep 전체화면 커버), Item 3 (폴더블 `topPill` 전체 모프), Item 4 (두 손가락 드래그 오버라이드 + 기기 이름 전체 표시), Item 8 (오버라이드 풀/수신 애니메이션 리디자인)
- [x] **Phase 4**: Item 6 (모바일 아티스트 메뉴 전면 개편 + Spotify 429 차단 방지)
- [x] **Phase 5**: Item 7 (설정→홈 버벅임 재발 수정) + Item 10 (실시간 블러 8건 일괄 수정)
- [x] **Phase 6**: `PrismUiTest.java` 테스트 갱신, APK 빌드(3.38 MB), Robolectric **98/98 통과**, 캡처 PNG 7종 시각 검수(여백 보정 1건 재검증), Windows `Prism_Setup.exe`(1.03 MB) & 설치본 적용 + `prism_scan.dll` 라이브 프로브(9모듈·PBKDF2 RFC 6070 일치), `HANDOFF.md`/`AGENTS.md` 반영, 로컬 커밋

---

## 10개 요청 항목 및 검증된 원인/수정 명세

### Phase 1: Windows PC UI 수정 및 초기 로딩 Rust/병렬 가속 (Item 1, 2-PC, 4-PC, 8-PC)
- **완료 (1.1 & 1.2)**:
  - `windows/native/prism_scan/src/extra.rs`: 순수 `std` `sha256` / `hmac_sha256` / `pbkdf2_hmac_sha256` + `prism_pbkdf2_sha256` C ABI 추가, `core_info_json`에 `"pbkdf2_sha256"` 추가, RFC 6070 벡터 테스트 추가.
  - `windows/src/NativeRust.cs`: `prism_pbkdf2_sha256` P/Invoke + `Pbkdf2Sha256()` 래퍼 추가.
  - `windows/src/OverrideService.cs`: `Pbkdf2Sha256`에서 Rust 고속 경로 + `Pbkdf2RawCache` 메모리 캐시 사용(미지원 시 관리형 폴백).
  - `windows/src/Library.cs`: `ScanRaw()`가 `"winrt"` 비어있지 않을 때 전체 Rust 결과를 버리고 C# 전체 스캔하던 버그 수정 → `"winrt"` 경로만 선별 `ScanSingleFile` 후 `library.json` 원자적 갱신.
  - `windows/src/Program.cs`: `Smtc.RegisterAppIdentity`, `AudioDevice.StartMonitor`를 `Task.Run`으로 이동; `envTask = CreateWebViewEnvironmentAsync()`를 생성자에서 선기동.
  - `windows/src/MainWindow.WebViews.cs`: `envTask` await, `core.Navigate`를 `ConnectMediaControls`보다 먼저 실행, `ytmCookiesSyncedOnce = true` 설정.
  - `windows/src/Smtc.cs`: 일반 시작 시 `smtc.log` 동기 디스크 쓰기 제거(`PRISM_DEBUG_SMTC=1` 또는 에러만 기록).
  - `windows/src/MainWindow.Commands.cs`: `YtmSyncCookies()`에서 이미 초기 동기화되었으면 UI `Invoke` 없이 캐시 반환.
- **남은 작업 (1.3)**:
  - `windows/app/pages.js:631`: `addUnifiedShelf(body)` → `if (typeof addUnifiedShelf === 'function' && window.Unified && window.Unified.list.length) addUnifiedShelf(descs);` (DOM `body`를 배열 `descs` 자리에 넘겨 `TypeError: descs.push is not a function` 발생하던 Spotify 홈 빈 화면 버그!).
  - `windows/app/pages.js:3149-3150`: `.set-title` / `.set-sub` → `.oneui-row-title` / `.oneui-row-sub` (Rust 실험실 상태 표시 먹통 수정).
  - `windows/app/pages.js` `renderArtistDetail`: `.ar-pop-row`의 `.q-add-pl` → `.ar-pop-more`, `.ar-latest-add`에 `window.Icons.svg('plus')` 사용.
  - `windows/app/app.js:603`: `renderRecap(host, current && current.params)` 전달.
  - `windows/app/app.js` `bootstrap()`: `Unified`/`Recap`/`Smart`/`LocalMusic.ready` 기다리지 않고 즉시 크롬·`renderCurrent()` 표시 후 백그라운드 반영; `refreshSourcePlaylistCache()`가 40~70회 페이징 `getLibrary()` 대신 1페이지 `getSidebarPlaylists()`를 홈 시작 600ms 뒤에 호출.
  - `windows/app/spotify.js`: `Spotify.init()`의 즉시 `startSdk()`(숨겨진 WebView2 + Widevine) 제거 → 지연 생성(재생 시 또는 `source==='spotify'`일 때 4.5s 후). `getSidebarPlaylists()` 추가.
  - `windows/app/ytm.js`: `getSidebarPlaylists()` 추가.
  - `windows/app/glass.js`: `.tab-lens`가 없으면 `getOpticalFilter` PNG SDF 생성 생략.
  - `windows/app/local.js`: 백그라운드 `scan(false)` 지연 `180ms` → `1500ms`.
  - `windows/app/player.js`: 중복 `audio.outputDevice` 제거, `maybeRestoreSession()` 일시정지 시 `loadLyrics(false)` 생략, `setNpPane(pane, force)`로 복원 시 토글 버그 수정, 방사형 오버라이드 아이콘 키 `'phone'`/`'tablet'` → `'devicePhone'`/`'deviceTablet'`/`'devicePc'`.
  - `windows/app/prism.css`:
    - `.ar-btn-circle svg` (`20×20`), `.ar-btn-play svg` (`26×26`), `.ar-btn-circle.is-on`, `.ar-latest-add svg` (`18×18`), `overflow: hidden`.
    - `--fg2` → `--fg-2` (`.ar-pop-sub`, `.ar-info-bio`).
    - `.ar-pop-more` (`color: var(--fg-2)`), `.ar-pop-row .m-art-ph svg` (`20×20`).
    - `.np-rad-node-icon svg` (`24×24`), `.np-rad-node-name` 줄바꿈 허용(`white-space: normal`, `max-width: 118px`).
    - `#now-playing.is-cover-only .np-stage` → `.np-body`, `data-pane="cover"`일 때 `.np-bp-indicator` 숨김.
    - `#now-playing.is-fs-cover`: BitChord landscape `artworkEndFade`(`HERO_FADE_FRACTION = 0.42`) 가로 멀티스톱 `mask-image`.
    - `.ov-fx.is-pull .ov-fx-ring`/`.ov-fx-card` → `.override-fx.is-pull .ov-ring`/`.ov-card`.
- **검증 명령**:
  - `cargo test` & `cargo build --release` in `windows/native/prism_scan`
  - `C:\Users\Bundell\prism-toolchain\node\node.exe --check` on `windows/app/*.js`, `linux/src/*.js`
  - `powershell -ExecutionPolicy Bypass -File windows/build.ps1 -Installer`
  - `%LOCALAPPDATA%\Programs\Prism` 설치본 복사 + SHA-256 / `FileVersion=9.5.2157.0` 확인

### Phase 2: Item 9 (SystemUI 재부팅) & Item 5 (삼성 Now Bar)
- **Item 9 — SystemUI 미디어 출력 재부팅 수정**:
  - `app/src/main/res/drawable/ic_stat_tidal.xml` 신규 생성(24dp 단색 벡터).
  - `LocalMusic.java`:
    1. `setSmallIcon(Icon.createWithBitmap(...))` 완전 제거 → 항상 리소스 ID(`ic_stat_prism`, `ic_w_spotify`, `ic_w_ytm`, `ic_stat_tidal`, `ic_stat_note`)로 `setSmallIcon(int)` 호출 (`SRC_BMPS`/`SRC_BMP_KEYS` 삭제).
    2. `safeMediaArt(url, src)`: `!src.isRecycled()` 확인 후 `<=256×256` `ARGB_8888` 사본을 캐시해 `MediaMetadata`와 `setLargeIcon`에 공통 사용.
    3. `track.name`/`artistLine`/`track.album` null 방어 `""`, `duration >= 0`.
    4. `publishSession()`/`claimControl()`에서 매번 `setPlaybackToLocal()` 호출 제거, `claimControl()`에서 `setActive(false); setActive(true)` 토글 제거.
    5. `PlaybackService.inForeground` 추적 → 일시정지 시 `startForeground→stopForeground` 반복 대신 `NotificationManager.notify(7, n)`.
    6. 로컬 재생 시 `RemoteNowBar.cancel(this)` 즉시 호출.
  - `PrismBrowser.java`: `com.android.systemui` 등 브라우저 목록에서 비트맵 `<=64×64` 제한 및 상위 24개 이후 생략(Binder `TransactionTooLargeException` 방지).
- **Item 5 — 삼성 One UI 8 / Android 16 Now Bar 수정**:
  - `RemoteNowBar.java`:
    - `Notification.Action.Builder`의 `null` 아이콘 제거 → `Icon.createWithResource(c, R.drawable.ic_stat_prism)`.
    - 리플렉션으로 `Notification.ProgressStyle` + `ProgressStyle.Segment(1000)` + `setStyledByProgress(true)` + `setProgress(0..1000)` + `setProgressTrackerIcon(...)` 적용(API 35 이하 폴백 `setProgress`).
    - `CATEGORY_PROGRESS`, `setOngoing(true)`, `setOnlyAlertOnce(true)`, `setShowWhen(true)`, `setWhen(now)`, `setColorized(false)`, `setVisibility(VISIBILITY_PUBLIC)`, `setRequestPromotedOngoing(true)`, 짧은 `setShortCriticalText` (`<=8자`).
    - `hasPromotableCharacteristics(Notification)` 헬퍼 추가.
  - `Settings.java` (`LabsPage`): `canPostPromoted` 상태 표시 및 미허용 시 `openPromotedSettings` 바로가기 행.

### Phase 3: Item 2, 3, 4, 8 (Android NowPlaying / GlassMenu / OverrideOverlay)
- **Item 2 — BitChord 방식 전체화면 커버 (`NowPlaying.java`)**:
  - `computeOneUiSlots`/`computeCardSlots`: 일반 모드와 동일한 clamped 컨트롤 스택(`titleBigY`, `stripY`, `seekY`, `timesY`, `ctrlY`, `bottomY`)을 유지하고, `fullscreenCover`일 때 `artBig`를 `left=0, top=0, right=W-railNow, bottom=max(statusInset+180dp, titleBigY-6dp)`로 제한해 하단 침범 0%.
  - `drawArt`: `saveLayer` + 12스톱 `smootherStep(t)=t^3(t(6t-15)+10)` `DST_IN` 페이드를 하단 `HERO_FADE_FRACTION = 0.42f` 구간에 적용. `fsMaskGrad` 캐시 키에 `art.top` + `art.height()` + `mode` 모두 포함.
  - `layoutArt`: `fullscreenCover` 시 일시정지 축소(`artScale`) 면제.
  - `fadeDeviceRow`: `fullscreenCover && mode < 0.5f`일 때 `chip` 및 `audioBadge` 항상 `INVISIBLE` 유지.
  - `layoutOneUi` + `fitTitleWidth` + `onMeasure`: `aodBtn`/`star`/`more` 옆 제목을 `Gravity.START`로 두고 우측 버튼 폭만큼 `titleW` 축소.
  - `placeVolume`: `y + h <= bottomRowTop - 4dp` 엄격 클램프.
- **Item 3 — 폴더블 우측 안전영역 `...` 메뉴 → `topPill` 전체 모프 (`NowPlaying.java`, `GlassMenu.java`)**:
  - `GlassMenu.java`: `fromHeader` 가드 유지(`MainActivity.header` 가로채기 금지), `blob = Math.min(anchor.width(), anchor.height()) * 1.18f`로 세로 알약 거대 원 폭발 수정, `onDismissSync` + `morphGlyphDrawer` 옵션 추가.
  - `NowPlaying.moreMenu(v)`: `railed && topPill VISIBLE`일 때 `anchorOf(topPill)`로 모프, 열릴 때 `topPill`/`star`/`outBtn`/`more` 숨기고 `morphGlyphDrawer`로 아이콘 3종을 모프 안에 그린 뒤 `onDismissSync`에서 동일 프레임 복원.
- **Item 4 — 두 손가락 드래그 오버라이드 + 기기 이름 전체 표시 (`NowPlaying.java`)**:
  - 공통 `handleTwoFingerTouch(MotionEvent e, boolean fromIntercept)`를 `onInterceptTouchEvent`와 `onTouchEvent` 모두에서 호출(기존엔 `onTouchEvent`에 `ACTION_POINTER_DOWN` 누락으로 커버 위 0% 작동!).
  - 상단 78% 영역 허용, 단일 터치 드래그/스킵/롱프레스 즉시 취소, `dy < -54dp || (dy < -26dp && vel > 300dp/s)` 트리거.
  - 방사형 노드: `clipChildren=false`, `nodeW=116dp`, 이름 `singleLine=false`, `maxLines=3`, `ellipsize=null`, 반투명 배경 알약, 타원 궤도 + 화면 여백 클램프. 선택 후 수축 애니메이션 뒤 중복 `overrideFx.showSend` 억제.
- **Item 8 — 오버라이드 풀/수신 애니메이션 리디자인 (`OverrideOverlay.java`, `NowPlaying.java`, `Player.java`)**:
  - `PortalBgView`: 연속 `sin(phase)` 숨쉬는 방사형 글로우(920ms `RESTART` 점프 제거!) + 회전 스펙큘러 아크.
  - 반투명 프로스트 글래스 알약(`28dp` 라운드) + `60dp` 커버 스프링.
  - `showPullStart` 10초 안전 자동 종료 타이머 추가.
  - `Player.showArrival`에서 `overrideFx.finishPull(true)` + `NowPlaying.openFromOverrideReceive` 연계, `isRepeatedOverride`에서도 `RemoteNowBar.cancel`/`finishPull` 호출.
  - `NowPlaying.openFromOverrideReceive`: 이미 열려 있어도 커버 도착 스프링 + 글로우 펄스 + 상단 배지(`bgNode` 샘플링으로 수정!) 표시.

### Phase 4: Item 6 (모바일 아티스트 메뉴 전면 개편 + 429 방지)
- `ArtistView.java`: `MATCH_PARENT` 폭, 라이트 모드 가독성(와이드 하단 다크 스크림, 라이트 모드 Play 버튼 다크/액센트 채움), `updateStar(View root, boolean active)`, `44×44dp` `⋮` 버튼, `+` 콜백 분리(`onAddLatest`), `인기 음악` 20곡 초과 시 "모두 표시", 관련 아티스트 둥근 사각 카드, 정보 칩/접기.
- `Pages.java` / `Spotify.java` / `YouTubeMusic.java` / `Tidal.java`:
  - `LocalListPage`/`TidalDetailPage`/와이드 `DetailPage`/`YtmDetailPage` 아티스트 `applyInsets()` 풀블리드.
  - **Spotify 429 치명 버그 수정**: `Pages.java:3783` `Spotify.cooldownUntil = 0;` 삭제!
  - Spotify `/artists/{id}/albums?include_groups=album,single&limit=10` **단일 호출** 후 로컬에서 앨범/싱글 분류(3병렬→1호출!).
  - `readArtistTracks`에 `artistMatchRank` 필터 적용, `ArtistView.addPopularTracks` 사용, `Latest Release` 카드 채우기, `item.image` 폴백, `Spotify.isFollowingArtist` RAM 캐시 연동 + `ArtistView.updateStar`, `addInfoSection` 추가, 빈 Bandsintown 카드 숨김.
  - YTM: `syncSubscribeUi()`에서 `ArtistView.updateStar` 호출, 비디오 셸프 루프 `acb` 공유 버그 수정, 구독자 칩 중복 제거, `YouTubeMusic.loadDetail`에서 `more == null`도 캐시.
  - TIDAL: 아티스트 헤더 `SEARCH`/`SORT` 제거, 로딩 스피너, `R.string.albums` 다국어, 싱글/앨범 분류, `addInfoSection`, `fetchDetail` 10분 RAM 캐시.

### Phase 5: Item 7 (설정→홈 버벅임) & Item 10 (실시간 블러 8건)
- **Item 7**: `MainActivity.switchTab()`에서 `.withLayer()` 제거, 취소 가능한 `pendingTabShow`로 전환 애니메이션 종료 후 `dirty` 리빌드 실행.
- **Item 10**:
  1. `Glass.java`: `br` 계산 후 `pad` 산출(G스타일 22dp 패딩 부족 해결 + A스타일 `outerRefractDp`/`mag` 포함), `w<=0||h<=0` 가드.
  2. `Glass.Backdrop`: `onDescendantInvalidated` 오버라이드로 프레임당 1회 `version++` + `invalidate()` 스케줄.
  3. `Glass.Surface.signature()`: `vibrance`, `lightX`, `lightY` 해시 추가.
  4. `Glass.absInto()`: 부모 `scaleX`/`scaleY` 반영.
  5. `Header.java`: `invalidateGlassCaches()`, `!Ui.eStyle`, `hasDisplayList()` 체크, 하단 `+44dp` 패딩 후 클립(경계 뭉개짐 해결), `offBuf` 재사용.
  6. `MainActivity.java`: `onResume()`/`refreshAppearance()`에서 `backdrop`/`dock`/`header` 캐시 무효화.
  7. `NowPlaying.java`: `ActionPill.recordPillBackdrop()`에 `translationX/Y`, 정수 `padI`, G스타일 22dp 패딩, `bgNode` 갱신 시 `actionPill`/`topPill` 무효화, `drawOverrideReceiveBadge`는 `bgNode` 샘플링.
  8. `GlassMenu.java`: `hasDisplayList()` 체크, `overNp` 시 `backdrop=null`, `clipPath` 라운드 클립.
  9. `Dock.java`: `contentNode`를 독 영역 크기로 축소.
  10. `AiStyle.java`: `blurIn()` 기존 애니메이터 취소 + `onAnimationEnd`/`onAnimationCancel`에서 `setRenderEffect(null)`.

### Phase 6: 빌드 & 검증 명령
```powershell
# Android APK 빌드
powershell -ExecutionPolicy Bypass -File "f:\AI\One UI Book 프로젝트\Prism_Music_Android\build.ps1"

# Robolectric UI 테스트 (tools/robolectric-cache 사용)
# 기존 b1c2_* 및 b1b6_unfoldedPlayerRail 테스트 실행 후 tests/ui/output/*.png 시각 검수!
```

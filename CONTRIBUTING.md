# Contributing to Prism

Thank you for your interest in contributing! Prism is an independent, MIT-licensed project — bug reports, feature requests, and pull requests are all welcome.

Please read [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) before participating.

## Ways to contribute

- **Report bugs** using the bug report issue template (include device model, Android/Windows version, Prism version, and steps to reproduce).
- **Request features** using the feature request template. Check existing issues first — e.g. service-integration requests are tracked there.
- **Improve lyrics provider coverage**, device icon catalogs, or translations (`values-ko`, `values-ja`).
- **Submit pull requests** — see below.

## Development setup (Android)

Prism intentionally has **zero Gradle dependencies**. The APK is built directly with `aapt2` → `javac` → `d8` → `zipalign` → `apksigner`.

Requirements:

- JDK 21 (Temurin recommended)
- Android SDK Build-Tools (35+) and a platform `android.jar` (35+)
- Windows (PowerShell 5.1+); the build scripts are PowerShell

Point the build at your toolchain **either** via the `PRISM_TOOLCHAIN` environment variable **or** a `toolchain.path` file (git-ignored) next to `build.ps1`. The expected layout is:

```
<toolchain>\
  jdk21\jdk-21.0.13+9\bin\javac.exe        (or any JDK 21 home, see note)
  build-tools-35.0.0\android-15\           (aapt2.exe, d8.bat, zipalign.exe, apksigner.bat)
  platforms-android-35\android-35\android.jar
```

> Note: if your SDK is laid out differently (e.g. Android Studio's `build-tools\35.0.0`), you can bridge with directory junctions or adapt the paths in `build.ps1` — contributions that make the build toolchain-agnostic are welcome.

Build:

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1
```

Output: `dist/PrismMusic_Android.apk` (a `keystore.jks` is generated locally on first build; it is git-ignored — release signing keys are never committed).

## Running tests

```powershell
powershell -ExecutionPolicy Bypass -File tests\ui\bootstrap-deps.ps1
powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1
```

`bootstrap-deps.ps1` is a one-time setup: it downloads the test classpath (JUnit 4 + Robolectric 4.14.1 and their transitive dependencies, plus an API-34 `android-all` jar used for test compilation) from Maven Central into `tests/ui/.cache` (git-ignored). `run.ps1` then compiles and runs `tests/ui/PrismUiTest.java` (Robolectric). It requires `build.ps1` to have run first (it reuses the staged classes and resource APK). Screenshots land in `tests/ui/output/` (git-ignored).

> Note: on first run Robolectric also fetches its `android-all-instrumented` framework jar and native runtime for the configured SDK from Maven Central — expect the first test run to be slower; subsequent runs use the local Maven cache under `tests/ui/.cache/m2`.

## Development setup (Windows PC)

Requires .NET Framework 4.8 (`csc.exe`, bundled with Windows) and PowerShell 5.1+:

```powershell
cd windows
powershell -ExecutionPolicy Bypass -File build.ps1
```

Output: `windows\dist\Prism.exe`.

## Code style

- Java: 4-space indent, UTF-8, `--release 11` language level. Keep the single-package layout (`com.oneuibook.prism`) unless there is a strong reason to split.
- UI is built programmatically (few XML layouts); follow the existing `Glass`/`Ui`/`Dock` helpers rather than adding new view frameworks.
- User-facing strings: prefer `res/values*/strings.xml` over hardcoded strings so the ko/en/ja locales stay complete.
- Windows PC: C# (`src/`) + WebView2 JS (`app/`). Keep Android and PC feature parity in mind when touching shared protocols (Override, lyrics, Recap).
- Security-sensitive code (Override transport, `SecureVault`, Updater, BLE) must keep HMAC verification, nonce single-use, and clock-window checks intact — propose changes as issues first.

## Pull requests

1. Branch from `main` and keep PRs focused (one feature/fix per PR).
2. Keep the build and all Robolectric tests green; add or update tests when behavior changes.
3. Match the existing commit message style: `9.5 A1xx: short summary` (or `Release 9.5 A1xx: ...` for release commits).
4. Update `README.md` / `README-ko.md` when user-facing behavior changes, and add an entry to `CHANGELOG.md` for releases.
5. Do not commit signing keys, APKs, screen recordings, or local toolchain paths — `.gitignore` covers these.

---

# Prism 기여 가이드

관심 가져주셔서 감사합니다! Prism은 독립적인 MIT 라이선스 프로젝트로, 버그 리포트·기능 건의·풀 리퀘스트 모두 환영합니다.

- **버그 리포트**: 이슈 템플릿 사용 (기기 모델, OS 버전, Prism 버전, 재현 단계 포함)
- **기능 건의**: 기능 건의 템플릿 사용. 기존 이슈(특히 서비스 연동 건의) 먼저 확인해 주세요.
- **기여 방향**: lyrics 프로바이더 확장, 기기 아이콘 카탈로그, 번역(`values-ko`, `values-ja`) 등

## 빌드 & 테스트

위 영문 섹션과 동일합니다:

```powershell
# Android APK 빌드 (JDK 21 + Android SDK Build-Tools 필요, PRISM_TOOLCHAIN 또는 toolchain.path 지정)
powershell -ExecutionPolicy Bypass -File build.ps1

# Robolectric UI/단위 테스트 (빌드 선행 필요)
powershell -ExecutionPolicy Bypass -File tests\ui\run.ps1

# Windows PC
cd windows
powershell -ExecutionPolicy Bypass -File build.ps1
```

## 풀 리퀘스트

1. `main`에서 브랜치를 만들고, PR 하나에 하나씩만 담습니다.
2. 빌드와 모든 Robolectric 테스트가 통과하는지 확인하고, 동작 변경 시 테스트를 추가/수정합니다.
3. 커밋 메시지는 기존 스타일을 따릅니다: `9.5 A1xx: 짧은 요약`.
4. 사용자 노출 변화가 있으면 `README.md`/`README-ko.md`를 수정하고, 릴리스 시 `CHANGELOG.md`에 항목을 추가합니다.
5. 서명 키, APK, 화면 녹화, 로컬 툴체인 경로는 커밋하지 않습니다 (`.gitignore`로 보호됨).
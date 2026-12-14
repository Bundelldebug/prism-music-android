#!/usr/bin/env bash
# Pure Java + aapt2/r8 build (no Gradle) — Linux/WSL/CI counterpart of build.ps1.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT="$SDK/build-tools/${BUILD_TOOLS:-35.0.0}"
AJAR="$SDK/platforms/android-${PLATFORM_API:-35}/android.jar"
APP="$ROOT/app/src/main"; B="$ROOT/build"; DIST="$ROOT/dist"
GMS_CACHE="${PRISM_GMS_DIR:-$ROOT/.gms}"
APK_NAME="PrismMusic_Android.apk"
KS="${PRISM_KEYSTORE:-$ROOT/keystore.jks}"
KS_PASS="${PRISM_KS_PASS:-android}"
KEY_ALIAS="${PRISM_KEY_ALIAS:-prism}"
KEY_PASS="${PRISM_KEY_PASS:-$KS_PASS}"
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
JAVAC_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAR_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}jar"
KEYTOOL_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"

for f in "$BT/aapt2" "$BT/lib/d8.jar" "$BT/zipalign" "$BT/apksigner" "$AJAR"; do
  [[ -e "$f" ]] || { echo "missing: $f" >&2; exit 1; }
done
for cmd in "$JAVAC_BIN" "$JAVA_BIN" "$JAR_BIN" zip unzip curl; do
  command -v "$cmd" >/dev/null || { echo "missing command: $cmd" >&2; exit 1; }
done

mkdir -p "$GMS_CACHE"
MAVEN_BASE="https://dl.google.com/dl/android/maven2"
ARTIFACTS=(
  "com/google/android/gms/play-services-wearable/20.0.1/play-services-wearable-20.0.1.aar"
  "com/google/android/gms/play-services-base/18.5.0/play-services-base-18.5.0.aar"
  "com/google/android/gms/play-services-basement/18.9.0/play-services-basement-18.9.0.aar"
  "com/google/android/gms/play-services-tasks/18.2.0/play-services-tasks-18.2.0.aar"
  "androidx/collection/collection/1.0.0/collection-1.0.0.jar"
)
for rel in "${ARTIFACTS[@]}"; do
  fname="$(basename "$rel")"
  if [[ ! -f "$GMS_CACHE/$fname" ]]; then
    echo "Fetching $fname..."
    curl -fsSL "$MAVEN_BASE/$rel" -o "$GMS_CACHE/$fname"
  fi
done

rm -rf "$B"; mkdir -p "$B"/{compiled_res,gen,classes,stub_classes,dex,gms} "$DIST"

GMS_JARS=("$GMS_CACHE/collection-1.0.0.jar")
SHRINK_RULES=()
[[ -f "$ROOT/shrink.pro" ]] && SHRINK_RULES+=(--pg-conf "$ROOT/shrink.pro")
GMS_RES_DIRS=()

for aar in play-services-wearable-20.0.1.aar play-services-base-18.5.0.aar play-services-basement-18.9.0.aar play-services-tasks-18.2.0.aar; do
  lib="$B/gms/${aar%.aar}"
  mkdir -p "$lib"
  unzip -q "$GMS_CACHE/$aar" -d "$lib"
  GMS_JARS+=("$lib/classes.jar")
  [[ -f "$lib/proguard.txt" ]] && SHRINK_RULES+=(--pg-conf "$lib/proguard.txt")
  [[ -d "$lib/res" ]] && GMS_RES_DIRS+=("$lib")
done

echo "[1/5] aapt2 compile + link"
"$BT/aapt2" compile --dir "$APP/res" -o "$B/compiled_res/res.zip"
GMS_RES_ZIPS=()
for lib in "${GMS_RES_DIRS[@]}"; do
  out="$B/compiled_res/$(basename "$lib").zip"
  "$BT/aapt2" compile --dir "$lib/res" -o "$out"
  GMS_RES_ZIPS+=("$out")
done
"$BT/aapt2" link -I "$AJAR" --manifest "$APP/AndroidManifest.xml" \
  --java "$B/gen" -c en,ko,ja \
  --extra-packages com.google.android.gms.base:com.google.android.gms.common \
  -o "$B/unsigned.apk" "${GMS_RES_ZIPS[@]}" "$B/compiled_res/res.zip"

echo "[2/5] javac"
find "$ROOT/app/stubs" -name '*.java' > "$B/stubs.txt"
"$JAVAC_BIN" --release 11 -encoding UTF-8 -Xlint:-options -nowarn \
  -cp "$AJAR" -d "$B/stub_classes" "@$B/stubs.txt"

find "$APP/java" "$B/gen" -name '*.java' > "$B/sources.txt"
CP="$AJAR:$B/stub_classes$(printf ':%s' "${GMS_JARS[@]}")"
"$JAVAC_BIN" --release 11 -encoding UTF-8 -Xlint:-options -nowarn \
  -cp "$CP" -d "$B/classes" "@$B/sources.txt"

echo "[3/5] r8"
"$JAR_BIN" cf "$B/classes.jar" -C "$B/classes" .
"$JAR_BIN" cf "$B/stubs.jar" -C "$B/stub_classes" .
"$JAVA_BIN" -cp "$BT/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 31 \
  --lib "$AJAR" --lib "$B/stubs.jar" "${SHRINK_RULES[@]}" \
  --output "$B/dex" "$B/classes.jar" "${GMS_JARS[@]}"

echo "[4/5] package + zipalign"
(cd "$B/dex" && zip -q -j "$B/unsigned.apk" classes*.dex)
"$BT/zipalign" -f -P 16 4 "$B/unsigned.apk" "$B/aligned.apk"

echo "[5/5] sign"
if [[ ! -f "$KS" ]]; then
  "$KEYTOOL_BIN" -genkeypair -keystore "$KS" -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KEY_PASS" \
    -dname "CN=Prism Music, OU=Mobile, O=Independent, L=Seoul, C=KR"
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  --out "$B/signed.apk" "$B/aligned.apk"
"$BT/apksigner" verify "$B/signed.apk"
cp -f "$B/signed.apk" "$DIST/$APK_NAME"
echo "BUILD SUCCESSFUL: $DIST/$APK_NAME ($(du -h "$DIST/$APK_NAME" | cut -f1))"

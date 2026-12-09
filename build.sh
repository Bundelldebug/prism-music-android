#!/usr/bin/env bash
# Pure Java + aapt2/d8 build (no Gradle) — Linux/WSL/CI counterpart of build.ps1.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT="$SDK/build-tools/${BUILD_TOOLS:-35.0.0}"
AJAR="$SDK/platforms/android-${PLATFORM_API:-35}/android.jar"
APP="$ROOT/app/src/main"; B="$ROOT/build"; DIST="$ROOT/dist"
APK_NAME="PrismMusic_Android.apk"
KS="${PRISM_KEYSTORE:-$ROOT/keystore.jks}"
KS_PASS="${PRISM_KS_PASS:-android}"
KEY_ALIAS="${PRISM_KEY_ALIAS:-prism}"
KEY_PASS="${PRISM_KEY_PASS:-$KS_PASS}"

for f in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$AJAR"; do
  [[ -e "$f" ]] || { echo "missing: $f" >&2; exit 1; }
done
command -v javac >/dev/null || { echo "javac not found (JDK 21)" >&2; exit 1; }
command -v zip >/dev/null || { echo "zip not found" >&2; exit 1; }

rm -rf "$B"; mkdir -p "$B"/{gen,classes,dex} "$DIST"

echo "[1/5] aapt2 compile + link"
"$BT/aapt2" compile --dir "$APP/res" -o "$B/res.zip"
"$BT/aapt2" link -I "$AJAR" --manifest "$APP/AndroidManifest.xml" \
  --java "$B/gen" -o "$B/unsigned.apk" "$B/res.zip"

echo "[2/5] javac"
find "$APP/java" "$B/gen" -name '*.java' > "$B/sources.txt"
javac --release 11 -encoding UTF-8 -Xlint:-options -nowarn \
  -cp "$AJAR" -d "$B/classes" "@$B/sources.txt"

echo "[3/5] d8"
jar cf "$B/classes.jar" -C "$B/classes" .
"$BT/d8" --release --min-api 31 --lib "$AJAR" --output "$B/dex" "$B/classes.jar"

echo "[4/5] package + zipalign"
(cd "$B/dex" && zip -q -j "$B/unsigned.apk" classes*.dex)
"$BT/zipalign" -f -P 16 4 "$B/unsigned.apk" "$B/aligned.apk"

echo "[5/5] sign"
if [[ ! -f "$KS" ]]; then
  keytool -genkeypair -keystore "$KS" -alias "$KEY_ALIAS" -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KEY_PASS" \
    -dname "CN=Prism Music, OU=Mobile, O=Independent, L=Seoul, C=KR"
fi
"$BT/apksigner" sign --ks "$KS" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  --out "$B/signed.apk" "$B/aligned.apk"
"$BT/apksigner" verify "$B/signed.apk"
cp -f "$B/signed.apk" "$DIST/$APK_NAME"
echo "BUILD SUCCESSFUL: $DIST/$APK_NAME ($(du -h "$DIST/$APK_NAME" | cut -f1))"

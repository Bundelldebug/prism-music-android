#!/usr/bin/env bash
# Builds Prism for Linux x86_64 into dist/. Needs node, npm, curl, unzip and dpkg-deb.
# The user interface is the Windows one (../windows/app), so both versions always look and work the same.
set -euo pipefail
cd "$(dirname "$0")"

electron=v45.5.0+wvcus
electron_sha256=e935b347a661ad4f12714fae91bdc63d3be650bc2742d20485114f13a600914f
electron_url="https://github.com/castlabs/electron-releases/releases/download/${electron/+/%2B}/electron-${electron}-linux-x64.zip"
windows=../windows
work="${WORK:-$PWD/build}"
out=$PWD/dist
app="$work/prism-music"

# version.txt holds the name, the Android build number and what is added to that for the Windows and Linux number
{ read -r version; read -r code; read -r pc_offset; } < <(tr -d '\r' < ../version.txt; echo)
test -n "$version" && test -n "$code" && test -n "$pc_offset"
number="${version%% *}.$((code + pc_offset))"

echo "[1/4] Electron $electron"
mkdir -p "$work" "$out"
zip="${ELECTRON_ZIP:-$work/electron-$electron.zip}"
[ -f "$zip" ] || curl -fL --retry 3 -o "$zip" "$electron_url"
echo "$electron_sha256  $zip" | sha256sum -c --quiet
rm -rf "$app"
unzip -q "$zip" -d "$app"
mv "$app/electron" "$app/prism-music"
rm -rf "$app/resources/default_app.asar"
chmod 755 "$app/chrome-sandbox"

echo "[2/4] Prism $version"
resources="$app/resources/app"
mkdir -p "$resources"
node tools/extract.mjs $windows src/generated
printf '{"version":"%s","number":"%s"}\n' "$version" "$number" > src/generated/version.json
cp -r src "$resources/"
cp -r $windows/app "$resources/app"
mkdir -p "$resources/app/assets"
cp $windows/assets/icon.* "$resources/app/assets/"
cp package.json package-lock.json "$resources/"
(cd "$resources" && npm ci --omit=dev --omit=optional --ignore-scripts --no-audit --no-fund --silent)
cp packaging/prism-music.desktop packaging/install.sh ../LICENSE ../NOTICE.md "$app/"
chmod -R u=rwX,go=rX "$app"
chmod 755 "$app/install.sh" "$app/prism-music" "$app/chrome-sandbox"

echo "[3/4] tar.gz"
tar -C "$work" --owner=0 --group=0 -czf "$out/Prism_Linux_x86_64.tar.gz" prism-music

echo "[4/4] deb"
deb="$work/deb"
rm -rf "$deb"
mkdir -p "$deb/DEBIAN" "$deb/opt" "$deb/usr/bin" "$deb/usr/share/applications" "$deb/usr/share/icons/hicolor/512x512/apps" "$deb/etc/apparmor.d"
cp -a "$app" "$deb/opt/"
rm "$deb/opt/prism-music/install.sh" "$deb/opt/prism-music/prism-music.desktop"
sed 's|@EXEC@|/usr/bin/prism-music|' packaging/prism-music.desktop > "$deb/usr/share/applications/prism-music.desktop"
cp $windows/assets/icon.png "$deb/usr/share/icons/hicolor/512x512/apps/prism-music.png"
ln -s /opt/prism-music/prism-music "$deb/usr/bin/prism-music"
cp packaging/apparmor "$deb/etc/apparmor.d/prism-music"
install -m 755 packaging/postinst "$deb/DEBIAN/postinst"
echo /etc/apparmor.d/prism-music > "$deb/DEBIAN/conffiles"
cat > "$deb/DEBIAN/control" <<CONTROL
Package: prism-music
Version: $number
Architecture: amd64
Maintainer: Bundelldebug <noreply@github.com>
Section: sound
Priority: optional
Homepage: https://github.com/Bundelldebug/prism-music-android
Installed-Size: $(du -sk "$deb/opt" | cut -f1)
Depends: libgtk-3-0t64 | libgtk-3-0, libnss3, libgbm1, libasound2t64 | libasound2, libnotify4, libxss1, xdg-utils
Recommends: pulseaudio-utils, bluez, libsecret-1-0
Description: Prism music player
 Plays Spotify, YouTube Music, TIDAL and the music on this computer, and hands songs over between your devices.
CONTROL
dpkg-deb --root-owner-group -Zxz --build "$deb" "$out/Prism_Linux_amd64.deb" > /dev/null
ls -l "$out"

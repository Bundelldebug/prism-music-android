#!/bin/sh
# Installs Prism for the current user only, or removes it with --remove. No administrator rights are needed.
set -eu
data="${XDG_DATA_HOME:-$HOME/.local/share}"
target="$data/prism-music"
desktop="$data/applications/prism-music.desktop"
icon="$data/icons/hicolor/512x512/apps/prism-music.png"
link="$HOME/.local/bin/prism-music"

if [ "${1:-}" = "--remove" ]; then
  rm -rf "$target" "$desktop" "$icon" "$link"
  echo "Prism was removed. Your settings are still in ${XDG_CONFIG_HOME:-$HOME/.config}/prism-music."
  exit 0
fi

here="$(cd "$(dirname "$0")" && pwd)"
if [ "$here" != "$target" ]; then
  mkdir -p "$data"
  rm -rf "$target.new"
  cp -a "$here" "$target.new"
  rm -rf "$target"
  mv "$target.new" "$target"
fi
touch "$target/.installed"
mkdir -p "$(dirname "$desktop")" "$(dirname "$icon")" "$(dirname "$link")"
cp "$target/resources/app/app/assets/icon.png" "$icon"
sed "s|@EXEC@|\"$target/prism-music\"|" "$target/prism-music.desktop" > "$desktop"
ln -sf "$target/prism-music" "$link"
echo "Prism is installed. Start it from your applications, or with: $link"

if [ "$(cat /proc/sys/kernel/apparmor_restrict_unprivileged_userns 2>/dev/null || echo 0)" = 1 ]; then
  echo "This system only lets packaged programs use a sandbox, so Prism may not start. Install the .deb package instead."
fi

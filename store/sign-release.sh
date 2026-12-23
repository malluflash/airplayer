#!/bin/bash
# Signs the release package for Google Play. Creates your upload key the first time.
# The tools ask for the password themselves; it is never saved.
set -euo pipefail
cd "$(dirname "$0")/.."
bin="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}/bin"
key="${UPLOAD_KEY:-$HOME/airplayer-upload.jks}"
in=app/build/outputs/bundle/release/app-release.aab
out=store/AirPlayer-1.0.0.aab
[ -f "$in" ] || { echo "Build it first; see README.md"; exit 1; }
if [ ! -f "$key" ]; then
  echo "Creating your upload key: $key"
  echo "Choose a password of 6 characters or more, and keep both the file and the password safe."
  "$bin/keytool" -genkeypair -keystore "$key" -storetype PKCS12 -alias upload \
    -keyalg RSA -keysize 4096 -validity 10950 -dname "CN=AirPlayer"
fi
tmp="$(mktemp "$out.XXXXXX")"
trap 'rm -f "$tmp"' EXIT
"$bin/jarsigner" -keystore "$key" -sigalg SHA256withRSA -digestalg SHA-256 -signedjar "$tmp" "$in" upload
"$bin/jarsigner" -verify "$tmp" | grep -q "jar verified" || { echo "Signing failed"; exit 1; }
mv "$tmp" "$out"
chmod 644 "$out"
echo "Ready to upload: $out"

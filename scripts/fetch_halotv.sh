#!/usr/bin/env bash
# Keep the official Standard APK byte-for-byte identical. Never run upstream build scripts.
set -euo pipefail
mkdir -p work/halotv
cd work/halotv
url=https://github.com/Null9797/halo-tv/releases/download/v5.4-halo
fetch() {
  curl -fsSL --retry 5 --retry-all-errors --proto '=https' --proto-redir '=https' "$url/HaloTV-5.4-$1" -o "$2"
  printf '%s  %s\n' "$3" "$2" | sha256sum -c -
}
fetch standard.apk HaloTV.apk e1baa73fef30c70a7551a0313d7edc3a6d59dc36efb864e8bfeaeb544aa2c4a8
fetch source.zip source.zip e7fbc5a590cd3a5e8a97bcfe36aaf5d2d491d89fe2fa0428fd55ade7008faffa
unzip -q -o source.zip LICENSE LICENSE-HaloTV.md LICENSE-MIT.txt LICENSE-SCOPE.md NOTICE.md FONT-LICENSE-OFL.txt
tools="$ANDROID_HOME/build-tools/34.0.0"
"$tools/apksigner" verify --min-sdk-version 28 --print-certs HaloTV.apk > signer.txt
grep -Fx 'Signer #1 certificate SHA-256 digest: ed28a19770dac5f926e7adf27224f05dd07d1a6dd54af89fc663bbcf102c41dd' signer.txt
"$tools/aapt" dump badging HaloTV.apk | grep -E '^(package:|launchable-activity:|native-code:|sdkVersion:)'

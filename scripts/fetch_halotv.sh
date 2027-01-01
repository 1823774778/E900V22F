#!/usr/bin/env bash
# Keep the official Standard APK byte-for-byte identical. Never run upstream build scripts.
set -euo pipefail
mkdir -p work/halotv
cd work/halotv
url=https://github.com/Null9797/halo-tv/releases/download/v${HALO_VERSION}-halo
fetch() {
  if [[ -f "$2" ]] && printf '%s  %s\n' "$3" "$2" | sha256sum -c -; then return; fi
  curl -fsSL --retry 5 --retry-all-errors --proto '=https' --proto-redir '=https' "$url/HaloTV-${HALO_VERSION}-$1" -o "$2"
  printf '%s  %s\n' "$3" "$2" | sha256sum -c -
}
fetch standard.apk HaloTV.apk "$HALO_SHA256"
fetch source.zip source.zip "$HALO_SOURCE"
(cd ../.. && python scripts/halo_release.py licenses)
tools="$ANDROID_HOME/build-tools/34.0.0"
"$tools/apksigner" verify --min-sdk-version 28 --print-certs HaloTV.apk > signer.txt
grep -Fx 'Signer #1 certificate SHA-256 digest: ed28a19770dac5f926e7adf27224f05dd07d1a6dd54af89fc663bbcf102c41dd' signer.txt
"$tools/aapt" dump badging HaloTV.apk | grep -E '^(package:|launchable-activity:|native-code:|sdkVersion:)'

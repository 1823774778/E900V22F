#!/usr/bin/env bash
set -euo pipefail

# Usage:
#   sudo bash scripts/patch_rootfs.sh SYSTEM_RAW VENDOR_RAW SUITE_APK GENTV_APK WORK_DIR

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SYSTEM_RAW="$(realpath "$1")"
VENDOR_RAW="$(realpath "$2")"
SUITE_APK="$(realpath "$3")"
GENTV_APK="$(realpath "$4")"
WORK="$5"
SYS_MNT="$WORK/system-root"
VENDOR_MNT="$WORK/vendor-root"

mkdir -p "$SYS_MNT" "$VENDOR_MNT"
mount -o loop,rw "$SYSTEM_RAW" "$SYS_MNT"
mount -o loop,rw "$VENDOR_RAW" "$VENDOR_MNT"

cleanup() {
    mountpoint -q "$VENDOR_MNT" && umount "$VENDOR_MNT" || true
    mountpoint -q "$SYS_MNT" && umount "$SYS_MNT" || true
}
trap cleanup EXIT

python3 "$ROOT/scripts/patch_rootfs.py" \
    --system-mount "$SYS_MNT" \
    --vendor-mount "$VENDOR_MNT" \
    --suite-apk "$SUITE_APK" \
    --gentv-apk "$GENTV_APK" \
    --permissions-xml "$ROOT/rootfs/privapp-permissions-e900-suite.xml" \
    --otacerts "$ROOT/signing/otacerts.zip"

sync
umount "$VENDOR_MNT"
umount "$SYS_MNT"
trap - EXIT

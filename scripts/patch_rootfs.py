#!/usr/bin/env python3
"""Install the suite into mounted system/vendor ext4 images."""

from __future__ import annotations

import argparse
import os
import shutil
import stat
import sys
from pathlib import Path


def xattr(path: Path) -> bytes:
    try:
        return os.getxattr(path, b"security.selinux", follow_symlinks=False)
    except OSError as exc:
        raise RuntimeError(f"cannot read SELinux label of {path}: {exc}") from exc


def label(path: Path, context: bytes) -> None:
    os.setxattr(path, b"security.selinux", context, follow_symlinks=False)


def owned(path: Path, mode: int) -> None:
    os.chown(path, 0, 0)
    os.chmod(path, mode)


def install_priv_app(
    mount: Path,
    reference_app: Path,
    directory: str,
    target_name: str,
    source_apk: Path,
) -> None:
    """Install one APK under /system/priv-app using stock SELinux labels."""
    ref_dir = reference_app.parent
    ref_apk = reference_app
    dir_context = xattr(ref_dir)
    file_context = xattr(ref_apk)

    target_dir = mount / "priv-app" / directory
    if target_dir.exists():
        shutil.rmtree(target_dir)
    target_dir.mkdir(parents=True)
    target_apk = target_dir / target_name
    shutil.copyfile(source_apk, target_apk)

    owned(target_apk, 0o644)
    label(target_apk, file_context)
    owned(target_dir, 0o755)
    label(target_dir, dir_context)
    print(f"installed {target_apk.relative_to(mount)} ({target_apk.stat().st_size} bytes)")


def remove_tree(path: Path) -> None:
    if not path.exists():
        raise FileNotFoundError(f"expected stock path is missing: {path}")
    shutil.rmtree(path)
    print(f"removed {path}")


def replace_contents(path: Path, source: Path) -> None:
    """Overwrite an existing file without replacing its inode or xattrs."""
    if not path.is_file():
        raise FileNotFoundError(f"expected stock file is missing: {path}")
    with path.open("wb") as destination, source.open("rb") as inp:
        shutil.copyfileobj(inp, destination)
    print(f"updated {path} ({path.stat().st_size} bytes)")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--system-mount", type=Path, required=True)
    parser.add_argument("--vendor-mount", type=Path, required=True)
    parser.add_argument("--suite-apk", type=Path, required=True)
    parser.add_argument("--gentv-apk", type=Path, required=True)
    parser.add_argument("--permissions-xml", type=Path, required=True)
    parser.add_argument("--otacerts", type=Path, required=True)
    args = parser.parse_args(argv)

    system = args.system_mount.resolve()
    vendor = args.vendor_mount.resolve()
    reference_app = system / "priv-app/SettingsProvider/SettingsProvider.apk"
    if not reference_app.is_file():
        raise FileNotFoundError(f"stock reference is missing: {reference_app}")

    remove_tree(system / "app/IcntvLauncher")
    remove_tree(system / "priv-app/SkySettings_new")
    remove_tree(vendor / "app/MboxLauncher")

    install_priv_app(
        system,
        reference_app,
        "E900V22FSuite",
        "E900V22FSuite.apk",
        args.suite_apk.resolve(),
    )
    install_priv_app(
        system,
        reference_app,
        "GenTV",
        "GenTV.apk",
        args.gentv_apk.resolve(),
    )

    permission_source = (system / "etc/permissions/privapp-permissions-platform.xml")
    if not permission_source.is_file():
        raise FileNotFoundError(f"stock reference is missing: {permission_source}")
    permission_target = system / "etc/permissions/privapp-permissions-e900-suite.xml"
    shutil.copyfile(args.permissions_xml.resolve(), permission_target)
    owned(permission_target, 0o644)
    label(permission_target, xattr(permission_source))
    print(f"installed {permission_target.relative_to(system)}")

    cert = system / "etc/security/otacerts.zip"
    replace_contents(cert, args.otacerts.resolve())
    owned(cert, 0o644)

    # A harmless marker that is visible from getprop after a successful boot.
    build_prop = system / "build.prop"
    if build_prop.is_file():
        text = build_prop.read_text(encoding="utf-8", errors="replace")
        line = "ro.e900v22f.suite=1.0.0"
        if line not in text.splitlines():
            with build_prop.open("a", encoding="utf-8") as handle:
                if text and not text.endswith("\n"):
                    handle.write("\n")
                handle.write(f"# E900V22F suite\n{line}\n")
            owned(build_prop, 0o644)
            print("added ro.e900v22f.suite to system/build.prop")

    print("rootfs patched successfully")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise

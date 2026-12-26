#!/usr/bin/env python3
"""Install the suite into mounted system/vendor ext4 images."""

from __future__ import annotations

import argparse
import os
import re
import shutil
import sys
import zipfile
from pathlib import Path

from boot_animation import write_animation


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


def install_app(
    mount: Path,
    reference_app: Path,
    directory: str,
    target_name: str,
    source_apk: Path,
) -> None:
    """Use the corresponding stock system file/directory labels."""
    ref_dir = reference_app.parent
    ref_apk = reference_app
    dir_context = xattr(ref_dir)
    file_context = xattr(ref_apk)

    target_dir = mount / directory
    if target_dir.exists():
        shutil.rmtree(target_dir)
    target_dir.mkdir(parents=True)
    target_apk = target_dir / target_name
    shutil.copyfile(source_apk, target_apk)

    owned(target_apk, 0o644)
    label(target_apk, file_context)
    owned(target_dir, 0o755)
    label(target_dir, dir_context)
    # Android 9 does not unpack compressed JNI libraries for bundled apps.
    if directory in ('app/GenTV', 'priv-app/E900V22FSuite'):
        with zipfile.ZipFile(target_apk) as apk:
            for entry in apk.infolist():
                if not re.fullmatch(r'lib/armeabi-v7a/[\w.+-]+\.so', entry.filename):
                    continue
                arm = target_dir / 'lib/arm'
                for folder in (arm.parent, arm):
                    if not folder.exists():
                        folder.mkdir()
                        owned(folder, 0o755)
                        label(folder, dir_context)
                lib = arm / Path(entry.filename).name
                lib.write_bytes(apk.read(entry))
                owned(lib, 0o644)
                label(lib, file_context)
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


def update_properties(path: Path, changes: dict[str, str]) -> None:
    # In-place: retain the original SELinux xattr, owner, and non-UTF8 comments.
    lines = path.read_bytes().splitlines(keepends=True)
    keys = {k.encode() for k in changes}
    keep = [line for line in lines if line.partition(b'=')[0].strip() not in keys]
    path.write_bytes(b''.join(keep).rstrip(b'\r\n') + b'\n# E900V22F Suite\n' +
                     b''.join(f'{k}={v}\n'.encode() for k, v in changes.items()))


def fix_input(vendor: Path) -> None:
    # Match the GXLX3 DTBs: 0x88 is Linux KEY_HOME, 0x95 remains KEY_BACK.
    for number, code in ((1, b'0xdd22'), (2, b'0xff00')):
        table = vendor / f'etc/remote.tab{number}'
        data = table.read_bytes()
        if b'custom_code = ' + code not in data.lower() or not re.search(rb'0x95\s+158\b', data):
            raise ValueError(f'unexpected keymap {table}')
        data, count = re.subn(rb'(?m)^(\s*0x88[ \t]+)158[ \t]+#BACK', rb'\g<1>102   #HOME', data)
        if count != 1:
            raise ValueError(f'unexpected HOME mapping {table}')
        table.write_bytes(data)
    # The board starts load_remote at boot. Keep each table independent, including
    # diagnostics: failure to talk to logd must not prevent loading another table.
    script = vendor / 'bin/remotecfg.sh'
    script.write_bytes(b'''#!/vendor/bin/sh
/vendor/bin/remotecfg -t /vendor/etc/remote.tab1 -c /vendor/etc/remote.cfg
one=$?
/vendor/bin/remotecfg -t /vendor/etc/remote.tab2 -c /vendor/etc/remote.cfg
two=$?
/vendor/bin/log -t E900IR "tab1=$one tab2=$two"
[ "$one" = 0 ] && [ "$two" = 0 ]
''')
    init = vendor / 'etc/init/hw/init.amlogic.rc'
    board_file = init.parent / 'init.amlogic.board.rc'
    board = board_file.read_bytes()
    legacy = b'service remotecfg /vendor/bin/remotecfg /vendor/etc/remote.conf'
    data = init.read_bytes()
    if (data.count(legacy) != 1 or (vendor / 'etc/remote.conf').exists() or
            board.count(b'chmod 666 /vendor/bin/remotecfg.sh') != 1 or
            not re.search(rb'(?m)^\s*start load_remote\s*$', board) or
            b'service load_remote /vendor/bin/sh /vendor/bin/remotecfg.sh' not in board):
        raise ValueError('unexpected IR services')
    # The board runs the script via sh. Do not request a world-writable boot hook.
    board_file.write_bytes(board.replace(b'chmod 666 /vendor/bin/remotecfg.sh', b'# load read-only IR tables'))
    owned(script, 0o755)
    init.write_bytes(data.replace(legacy, legacy + b'\n    disabled'))


def clean_startup(system: Path) -> None:
    # The pinned repack appends network adb restarts, pm installs/uninstalls and
    # infinite loops to unrelated boot hooks. Keep the original functional prefix.
    for name, separator in {
        'add_mobile_properties.sh': b'\nstop adbd',
        'install-recovery.sh': b'\n#!/system/bin/sh',
        'wifi_improve.sh': b'\n#!/system/bin/sh',
        'stb_manage_tool.sh': b'\nsleep 10',
    }.items():
        script = system / 'bin' / name
        body, split, tail = script.read_bytes().partition(separator)
        if not split or b'service.adb.tcp.port' not in tail or not body.strip().endswith((b'fi', b'$cmd', b'"')):
            raise ValueError(f'unexpected startup hook {name}')
        script.write_bytes(body.rstrip() + b'\n')
    # The active IR loader is /vendor/bin/remotecfg.sh, not this older hook.
    (system / 'bin/remotecfg.sh').write_bytes(b'#!/system/bin/sh\necho 0x01 > /sys/class/remote/amremote/protocol\n')
    # The extra APKs are sideloaded by a root hook when bootanim stops.
    remove_tree(system / 'pre_install')


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--system-mount", type=Path, required=True)
    parser.add_argument("--vendor-mount", type=Path, required=True)
    parser.add_argument("--suite-apk", type=Path, required=True)
    parser.add_argument("--gentv-apk", type=Path, required=True)
    parser.add_argument("--permissions-xml", type=Path, required=True)
    parser.add_argument("--otacerts", type=Path, required=True)
    parser.add_argument('--build', type=int, required=True)
    args = parser.parse_args(argv)

    system = args.system_mount.resolve()
    vendor = args.vendor_mount.resolve()
    reference_app = system / "priv-app/SettingsProvider/SettingsProvider.apk"
    if not reference_app.is_file():
        raise FileNotFoundError(f"stock reference is missing: {reference_app}")

    remove_tree(system / "app/IcntvLauncher")
    # Retain SkySettings' Bluetooth pairing handlers and direct-boot aware Mbox.
    clean_startup(system)
    fix_input(vendor)

    install_app(
        system,
        reference_app,
        "priv-app/E900V22FSuite",
        "E900V22FSuite.apk",
        args.suite_apk.resolve(),
    )
    install_app(
        system,
        reference_app,
        "app/GenTV",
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
    preferred = system / 'etc/preferred-apps'
    preferred.mkdir(exist_ok=True)
    owned(preferred, 0o755)
    label(preferred, xattr(permission_source.parent))
    home = preferred / 'e900-home.xml'
    shutil.copyfile(args.permissions_xml.with_name(home.name), home)
    owned(home, 0o644)
    label(home, xattr(permission_source))

    cert = system / "etc/security/otacerts.zip"
    replace_contents(cert, args.otacerts.resolve())
    owned(cert, 0o644)

    update_properties(system / 'build.prop', {
        'sys.deflauncher.pkg': 'com.e900v22f.suite',
        'sys.deflauncher.cls': 'com.e900v22f.suite.HomeActivity',
        'debug.sf.nobootanimation': '0',
        'ro.e900v22f.suite': '1.1.0',
        'ro.e900v22f.build': str(args.build),
        'ro.e900v22f.channel': 'gxlx3-20240426',
    })
    update_properties(vendor / 'build.prop', {'service.adb.tcp.port': '-1'})
    write_animation(system / 'media/bootanimation.zip')

    print("rootfs patched successfully")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise

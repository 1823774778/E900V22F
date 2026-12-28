#!/usr/bin/env python3
"""Sign the stable release index and generate GitHub notes from the same changelog."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

from fh8188 import contract, media, recovery
from fh8188.panel import require
import ota_policy

ROOT = Path(__file__).resolve().parents[1]
REPO = '1823774778/E900V22F'
OTA = 'E900V22F-Suite-OTA.zip'
USB = 'E900V22F-Suite-USB.img'
KEY = ROOT / 'app/src/main/assets/ota/release-public.der'


def changelog():
    text = (ROOT/'CHANGELOG.md').read_text(encoding='utf8')
    title, _, body = text.split('\n## ', 2)[1].strip().partition('\n')
    version = title.split()[0]
    require(re.fullmatch(r'\d+\.\d+\.\d+', version) and 0 < len(body.strip()) <= 1200, 'invalid current changelog')
    require(f"versionName '{version}'" in (ROOT/'app/build.gradle').read_text(encoding='utf8'), 'wrong changelog version')
    return version, body.strip()


def index(dist, number, commit, version, notes):
    require(14 <= number <= 2100000000 and re.fullmatch('[a-f0-9]{40}', commit), 'invalid build or commit')
    report = json.loads((dist/'boot-contract.json').read_text(encoding='utf8'))
    expected = dict(build=number, channel=recovery.CHANNEL, base_sha256=media.BASE_SHA256,
                    recovery_sha256=recovery.RELEASE_SHA256, sha256=media.sha256(dist/USB),
                    suite_sha256=media.sha256(dist/'E900V22FSuite.apk'), gentv_sha256=media.sha256(dist/'GenTV.apk'))
    require(all(report.get(k) == v for k, v in expected.items()), 'mismatched USB, apps or report')
    checks = report.get('ota_checks', {})
    require(checks.get('readable_ota_identity') == contract.MARKER and checks.get('identity_matches_build_prop') is True,
            'missing readable firmware identity check')
    ota = dist / OTA
    size = ota.stat().st_size
    require(0 < size <= ota_policy.LIMIT, 'incorrect OTA size')
    with zipfile.ZipFile(ota) as z:
        ota_policy.check_entries(z)
        require(f'suite-build={number}'.encode() in z.read(ota_policy.METADATA).splitlines(), 'wrong OTA release')
    target = dict(channel=recovery.CHANNEL, device='p291_iptv', sdk=28, fingerprint=recovery.FINGERPRINT,
                  bootSha256=recovery.BOOT_SHA256, recoverySha256=recovery.RELEASE_SHA256,
                  mode='full-keep-data', file=OTA, size=size, sha256=media.sha256(ota), notes=notes)
    return dict(schema=1, repo=REPO, tag=f'suite-build-{number}', build=number, commit=commit,
                suiteVersion=version, channels={recovery.CHANNEL: target})


def publish(dist, number, commit, key, notes_path, gentv):
    version, notes = changelog()
    manifest = index(dist, number, commit, version, notes)
    feed, sig = dist/'latest.json', dist/'latest.json.sig'
    feed.write_bytes((json.dumps(manifest, ensure_ascii=False, indent=2)+'\n').encode('utf8'))
    require(feed.stat().st_size <= 32768, 'update index too large')
    subprocess.run(['openssl', 'dgst', '-sha256', '-keyform', 'DER', '-sign', key, '-out', sig, feed], check=True)
    require(sig.stat().st_size == 384, 'expected a 3072-bit RSA feed signature')
    with tempfile.TemporaryDirectory() as tmp:
        public = Path(tmp)/'public.pem'
        subprocess.run(['openssl', 'pkey', '-pubin', '-inform', 'DER', '-in', KEY, '-out', public], check=True)
        subprocess.run(['openssl', 'dgst', '-sha256', '-verify', public, '-signature', sig, feed], check=True)
    (dist/'CHANGELOG.md').write_bytes((ROOT/'CHANGELOG.md').read_bytes())
    with zipfile.ZipFile(dist/'GenTV-Licenses.zip', 'w') as docs:
        for name in ['LICENSE', 'licenses/Outfit-OFL.txt', 'licenses/Apache-2.0.txt', 'licenses/TV-NOTICE.txt',
                     'licenses/aerial-tv-MIT.txt', 'licenses/ChinaGeoJson-MIT.txt']:
            docs.writestr(zipfile.ZipInfo(name), (gentv/name).read_bytes())
    files = sorted([OTA, USB, 'GenTV.apk', 'E900V22FSuite.apk', 'boot-contract.json', 'latest.json',
                    'latest.json.sig', 'CHANGELOG.md', 'GenTV-Licenses.zip'])
    sums = dist/'SHA256SUMS.txt'
    require({p.name for p in dist.iterdir() if p != sums} == set(files), 'unexpected release files')
    sums.write_bytes(''.join(f'{media.sha256(dist/name)}  {name}\n' for name in files).encode('ascii'))
    intro = f'''# E900V22F 8188 · 套件 {version} · 构建 {number}

**仅供匹配的 S905L3S / S905L3SB、GXLX3 AZ201 2G 板测试。尚未完成实体盒子冷启动、指示灯、蓝牙语音和断电恢复验证。**

{notes}

### 安装与适用范围

- 初次迁移使用 `{USB}`。请核对板型并先备份，线刷可能清空数据。旧版和原始 8188 的 Recovery 不接受本项目的 OTA。
- **构建 16、17 找不到更新入口时**，先用本页的 `E900V22FSuite.apk` 覆盖更新“E900 设置”，已授权 ADB 的设备可运行 `adb install -r E900V22FSuite.apk`。保留原应用和数据。更新 APK 后仍会显示原固件构建号。
- 已安装带 `{recovery.CHANNEL}` 通道的较低构建时，在「设置 → 系统与权限 → 系统更新」检查更新。可跨版本使用 `{OTA}`，安装时请勿断电。单槽设备没有自动回滚能力。
- 旧版第 4、9 构建曾有黑屏或遥控异常反馈，第 9 版 OTA 会清空数据。请勿混刷。
- 用 `sha256sum -c SHA256SUMS.txt` 核对发布文件。系统还会验证更新清单和整包签名。两个 APK 使用本项目独立签名，单装 APK 无法迁移 Recovery。

源码提交 `{commit}` · 通道 `{recovery.CHANNEL}` · [完整日志](https://github.com/{REPO}/blob/{commit}/CHANGELOG.md)
'''
    notes_path.write_text(intro, encoding='utf8')
    print('Verified signed update feed', manifest['tag'], manifest['channels'][recovery.CHANNEL]['sha256'])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--dist', type=Path, default=Path('dist'))
    parser.add_argument('--build', type=int, required=True)
    parser.add_argument('--commit', required=True)
    parser.add_argument('--key', type=Path, required=True)
    parser.add_argument('--notes', type=Path, required=True)
    parser.add_argument('--gentv', type=Path, default=Path('gentv'))
    args = parser.parse_args()
    publish(args.dist, args.build, args.commit, args.key, args.notes, args.gentv)

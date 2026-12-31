#!/usr/bin/env python3
"""Publish the checked USB image and APKs. Sign the separate, versioned OTA preview."""
import argparse
import json
from pathlib import Path
import re
import zipfile
import subprocess
import tempfile

import ota_policy

from fh8188 import contract, media, recovery, remote
from fh8188.panel import require

ROOT = Path(__file__).resolve().parents[1]
REPO = '1823774778/E900V22F'
OTA = 'E900V22F-Suite-OTA.zip'
KEY = ROOT / 'app/src/main/assets/ota/release-public.der'
USB = 'E900V22F-Suite-USB.img'
ASSETS = {USB, 'HaloTV.apk', 'E900V22FSuite.apk', 'boot-contract.json', 'CHANGELOG.md', 'HaloTV-Licenses.zip'}
LICENSES = ('LICENSE', 'LICENSE-HaloTV.md', 'LICENSE-SCOPE.md', 'LICENSE-MIT.txt', 'NOTICE.md', 'FONT-LICENSE-OFL.txt')


def changelog():
    text = (ROOT/'CHANGELOG.md').read_text(encoding='utf8')
    title, _, body = text.split('\n## ', 2)[1].strip().partition('\n')
    version = title.split()[0]
    require(re.fullmatch(r'\d+\.\d+\.\d+', version) and 0 < len(body.strip()) <= 1200, 'invalid current changelog')
    require(f"versionName '{version}'" in (ROOT/'app/build.gradle').read_text(encoding='utf8'), 'wrong changelog version')
    return version, body.strip()


def verify(dist, number, commit):
    require(25 <= number <= 2100000000 and re.fullmatch('[a-f0-9]{40}', commit), 'invalid build or commit')
    report = json.loads((dist/'boot-contract.json').read_text(encoding='utf8'))
    south = number in recovery.SOUTH_BUILDS
    expected = dict(build=number, channel=recovery.SOUTH_CHANNEL if south else recovery.CHANNEL, base_sha256=media.BASE_SHA256,
                    recovery_sha256=recovery.SOUTH_PARTITION if south else recovery.RELEASE_SHA256, sha256=media.sha256(dist/USB),
                    suite_sha256=media.sha256(dist/'E900V22FSuite.apk'), halotv_sha256=media.sha256(dist/'HaloTV.apk'))
    require(expected['halotv_sha256'] == remote.HALO_SHA256, 'unexpected launcher hash')
    require(all(report.get(k) == v for k, v in expected.items()), 'mismatched USB, apps or report')
    require(report.get('online_ota') is (number in recovery.OTA_BUILDS), 'missing OTA eligibility flag')
    checks = report.get('image_checks', {})
    if number >= 30:
        require(checks.get('user_apps') == [contract.HTV, contract.XIAOBAI]
                and report.get('xiaobai_sha256') == contract.XIAOBAI_SHA256
                and re.fullmatch('[a-f0-9]{64}', report.get('htv_sha256', '')), 'missing TV user applications')
    require(checks.get('default_home') == remote.HALOTV + '/' + remote.HALO_ACTIVITY, 'unexpected default home')
    voice = checks.get('remote_voice', {})
    require(voice.get('mic_idc') == remote.CMCC_IDC and voice.get('bluetooth_privileged') == remote.SUITE
            and voice.get('arm_receiver') is True, 'missing remote microphone image checks')
    require(checks.get('readable_ota_identity') == contract.MARKER and checks.get('identity_matches_build_prop') is True,
            'missing readable firmware identity check')


def index(directory, number, commit, version, notes):
    require(number in recovery.OTA_BUILDS, 'OTA publication paused')
    ota = directory / OTA
    size = ota.stat().st_size
    require(0 < size <= ota_policy.LIMIT, 'incorrect OTA size')
    with zipfile.ZipFile(ota) as z:
        ota_policy.check_entries(z)
        metadata = z.read(ota_policy.METADATA).splitlines()
        require(f'suite-build={number}'.encode() in metadata and f'suite-channel={recovery.CHANNEL}'.encode() in metadata
                and f'suite-recovery-sha256={recovery.RELEASE_SHA256}'.encode() in metadata, 'wrong OTA release')
    target = dict(channel=recovery.CHANNEL, device='p291_iptv', sdk=28, fingerprint=recovery.FINGERPRINT,
                  bootSha256=recovery.BOOT_SHA256, recoverySha256=recovery.RELEASE_SHA256,
                  mode='full-keep-data', file=OTA, size=size, sha256=media.sha256(ota), notes=notes)
    return dict(schema=1, repo=REPO, tag=f'ota-build-{number}', build=number, commit=commit,
                suiteVersion=version, channels={recovery.CHANNEL: target})


def sign_feed(directory, number, commit, key):
    version, notes = changelog()
    manifest = index(directory, number, commit, version, notes)
    feed, sig = directory/'latest.json', directory/'latest.json.sig'
    feed.write_bytes((json.dumps(manifest, ensure_ascii=False, indent=2)+'\n').encode('utf8'))
    require(feed.stat().st_size <= 32768, 'update index too large')
    subprocess.run(['openssl', 'dgst', '-sha256', '-keyform', 'DER', '-sign', key, '-out', sig, feed], check=True)
    require(sig.stat().st_size == 384, 'expected a 3072-bit RSA feed signature')
    with tempfile.TemporaryDirectory() as tmp:
        public = Path(tmp)/'public.pem'
        subprocess.run(['openssl', 'pkey', '-pubin', '-inform', 'DER', '-in', KEY, '-out', public], check=True)
        subprocess.run(['openssl', 'dgst', '-sha256', '-verify', public, '-signature', sig, feed], check=True)
    require({p.name for p in directory.iterdir()} == {OTA, feed.name, sig.name}, 'unexpected OTA files')
    (directory/'SHA256SUMS.txt').write_text(''.join(
        f'{media.sha256(directory/name)}  {name}\n' for name in sorted([OTA, feed.name, sig.name])), encoding='ascii')


def publish(dist, number, commit, notes_path, halotv):
    version, notes = changelog()
    verify(dist, number, commit)
    (dist/'CHANGELOG.md').write_bytes((ROOT/'CHANGELOG.md').read_bytes())
    with zipfile.ZipFile(dist/'HaloTV-Licenses.zip', 'w') as docs, zipfile.ZipFile(dist/'HaloTV.apk') as apk:
        for name in LICENSES:
            docs.writestr(zipfile.ZipInfo(name), (halotv/name).read_bytes())
        for name in sorted(apk.namelist()):
            if name.startswith('assets/licenses/') and not name.endswith('/') and '..' not in Path(name).parts:
                docs.writestr(zipfile.ZipInfo(name), apk.read(name))
    sums = dist/'SHA256SUMS.txt'
    require({p.name for p in dist.iterdir() if p != sums} == ASSETS, 'unexpected release files')
    sums.write_bytes(''.join(f'{media.sha256(dist/name)}  {name}\n' for name in sorted(ASSETS)).encode('ascii'))
    if number in recovery.SOUTH_BUILDS:
        mode = '华南 Recovery 版仅限 USB 线刷，旧版 OTA 与此版不兼容。系统镜像已回读，未验证实机启动和卡刷。'
    elif number not in recovery.OTA_BUILDS:
        mode = '已暂停 OTA。已有升级后反复进入 Recovery 的反馈，测试遥控器请直接覆盖安装 E900V22FSuite.apk。'
    else:
        mode = '实验性在线 OTA · 在「设置 → 关于设备 → 系统更新」检查更新。仅限匹配的 fh8188-v1 固件。'
    intro = f'''# E900V22F 8188 · 套件 {version} · 构建 {number}

**{mode}**

{notes}

### 如何安装

- 默认桌面为 [HaloTV 5.4 标准版](https://github.com/Null9797/halo-tv/releases/tag/v5.4-halo)，保留官方原包与签名，仅供个人家庭非商业使用。本固件由 E900V22F 项目维护。
- 已使用本项目固件的盒子可先安装 `HaloTV.apk`，再覆盖安装 `E900V22FSuite.apk`，在「设置 → 桌面与屏保 → 默认桌面」选择 HaloTV。遇到签名冲突请停止，不要卸载系统应用。
- 旧固件单装 APK 无法增加系统蓝牙授权。若「设置 → 语音助手 → 音频输入」显示「蓝牙直连未授权」，遥控器直连收音需要新固件和匹配的语音协议。
- `{USB}` 仅供匹配的 S905L3S / S905L3SB、GXLX3 AZ201 2G 板测试。线刷可能清空数据，请核对板号、备份并准备对应恢复方案。没有完成实体盒子冷启动、蓝牙语音和断电恢复验证。
- 用 `SHA256SUMS.txt` 核对所下载附件。查看[故障说明和恢复注意事项](https://github.com/{REPO}/blob/{commit}/README.md)。

源码提交 `{commit}` · [完整日志](https://github.com/{REPO}/blob/{commit}/CHANGELOG.md)
'''
    notes_path.write_text(intro, encoding='utf8')
    print('Verified USB image and signed APKs for suite-build-' + str(number))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--dist', type=Path, default=Path('dist'))
    parser.add_argument('--build', type=int, required=True)
    parser.add_argument('--commit', required=True)
    parser.add_argument('--notes', type=Path, required=True)
    parser.add_argument('--halotv', type=Path, default=Path('work/halotv'))
    parser.add_argument('--key', type=Path)
    parser.add_argument('--ota', type=Path)
    args = parser.parse_args()
    publish(args.dist, args.build, args.commit, args.notes, args.halotv)
    if args.build in recovery.OTA_BUILDS:
        sign_feed(args.ota, args.build, args.commit, args.key)

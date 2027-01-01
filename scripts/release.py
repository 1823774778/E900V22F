#!/usr/bin/env python3
"""Prepare the seven public USB artifacts after the final partition read-back."""
import argparse
import json
from pathlib import Path
import re
import zipfile

from build_8188 import USB, VERSION, changelog
from fh8188 import contract, media, recovery, remote
from fh8188.panel import require

ROOT = Path(__file__).resolve().parents[1]
REPO = '1823774778/E900V22F'
ASSETS = {USB, 'HaloTV.apk', 'Xiaobai.apk', 'boot-contract.json', 'CHANGELOG.md', 'HaloTV-Licenses.zip'}
LICENSES = ('LICENSE', 'LICENSE-HaloTV.md', 'LICENSE-SCOPE.md', 'LICENSE-MIT.txt', 'NOTICE.md', 'FONT-LICENSE-OFL.txt')


def verify(dist, number, commit):
    require(recovery.SOUTH_FROM <= number <= 2100000000 and re.fullmatch('[a-f0-9]{40}', commit), 'invalid build or commit')
    report = json.loads((dist/'boot-contract.json').read_text(encoding='utf8'))
    expected = dict(build=number, version=VERSION, channel=recovery.SOUTH_CHANNEL, base_sha256=media.BASE_SHA256,
                    recovery_sha256=recovery.SOUTH_PARTITION, sha256=media.sha256(dist/USB),
                    halotv_sha256=media.sha256(dist/'HaloTV.apk'), xiaobai_sha256=media.sha256(dist/'Xiaobai.apk'))
    require(expected['halotv_sha256'] == remote.HALO_SHA256, 'unexpected launcher hash')
    require(expected['xiaobai_sha256'] == contract.XIAOBAI_SHA256, 'unexpected file manager hash')
    require(all(report.get(k) == v for k, v in expected.items()), 'mismatched USB, apps or report')
    require(report.get('partitions', {}).get('recovery') == recovery.SOUTH_PARTITION,
            'wrong packaged South Recovery')
    # Old clients check online_ota and expect their original manifest format.
    require(report.get('online_ota') is False and report.get('tide_ota') is False,
            'unexpected client update protocol')
    require(re.fullmatch('[a-f0-9]{64}', report.get('tide_sha256', '')), 'missing Tide APK hash')
    require('suite_sha256' not in report and 'htv_sha256' not in report, 'retired APK in image report')
    checks = report.get('image_checks', {})
    require(checks.get('user_apps') == [contract.XIAOBAI], 'unexpected preloaded applications')
    require(checks.get('settings') == remote.SETTINGS + '/' + remote.SETTINGS_ACTIVITY, 'wrong Tide settings')
    require(checks.get('default_home') == remote.HALOTV + '/' + remote.HALO_ACTIVITY, 'unexpected default home')
    require(checks.get('readable_ota_identity') == contract.MARKER and checks.get('identity_matches_build_prop') is True,
            'invalid firmware identity')


def publish(dist, number, commit, notes_path, halotv):
    version, notes = changelog()
    desktop = json.loads((dist/'boot-contract.json').read_text(encoding='utf8'))['halotv_version']
    require(re.fullmatch(r'\d+(?:\.\d+){1,3}', desktop), 'invalid HaloTV version')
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
    summary = f'''# E900V22F 8188 · {version} · 构建 {number}

## 更新内容

{notes}

## 系统更新与数据

- 本版直接采用华南 Recovery，仅支持 USB 线刷。与旧版 OTA 不兼容，不提供在线升级包或更新清单。旧版 OTA 无法更换 Recovery。
- 已有升级卡住的反馈，切换 Recovery 尚未经过实机验证，不能保证修复卡机或保留数据。
'''
    intro = summary + f'''
## 安装说明

- 使用 `{USB}` 线刷。仅适用于匹配的 S905L3S / S905L3SB、GXLX3 AZ201 2G 板。线刷可能清空数据，请核对板号、备份并准备恢复方案。实体盒子启动与按键待验证。
- `HaloTV.apk` 为 [HaloTV {desktop} 标准版](https://github.com/Null9797/halo-tv/releases/tag/v{desktop}-halo)，仅供个人家庭非商业使用。`Xiaobai.apk` 为小白文件管理器 TV 版。单装这两个 APK 只会更新对应应用。
- 使用 `SHA256SUMS.txt` 核对附件。[固件说明](https://github.com/{REPO}/blob/{commit}/README.md) · [完整日志](https://github.com/{REPO}/blob/{commit}/CHANGELOG.md)

源码提交 `{commit}`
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
    args = parser.parse_args()
    publish(args.dist, args.build, args.commit, args.notes, args.halotv)

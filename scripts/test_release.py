"""Exercise the published file set independently of the gigabyte-scale image build."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile
from unittest.mock import patch

from fh8188 import contract, media, recovery, remote
import release
import halo_release
import xml.etree.ElementTree as ET
import tide_ota


class UsbReleaseTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.dist = self.root / 'dist'
        self.dist.mkdir()
        for name in (release.USB, 'Xiaobai.apk'):
            (self.dist/name).write_bytes(name.encode('ascii'))
        with zipfile.ZipFile(self.dist/'HaloTV.apk', 'w') as apk:
            apk.writestr('assets/licenses/example.txt', b'notice')
        for name in release.LICENSES:
            (self.root/name).write_text(name)
        pinned = patch.object(remote, 'HALO_SHA256', media.sha256(self.dist/'HaloTV.apk'))
        pinned.start()
        self.addCleanup(pinned.stop)
        file_manager = patch.object(contract, 'XIAOBAI_SHA256', media.sha256(self.dist/'Xiaobai.apk'))
        file_manager.start()
        self.addCleanup(file_manager.stop)
        self.commit = '1' * 40
        if not os.environ.get('SOUTH_HASH'):
            env = patch.dict('os.environ', SOUTH_HASH=recovery.sha(recovery.south_ota_image()))
            env.start()
            self.addCleanup(env.stop)
        self.report = dict(build=41, version=release.VERSION, channel=recovery.SOUTH_OTA, base_sha256=media.BASE_SHA256,
                           recovery_sha256=recovery.south_ota_hash(), partitions=dict(recovery=recovery.south_ota_hash()),
                           online_ota=False, tide_ota=release.TIDE_OTA, tide_sha256='a' * 64,
                           image_checks=dict(readable_ota_identity=contract.MARKER, identity_matches_build_prop=True,
                                             default_home='app.halotv.launcher/app.orchard.tv.MainActivity',
                                             settings='cn.tide.tv/cn.tide.tv.HarborActivity',
                                             user_apps=['com.xiaobaifile.tv']),
                           sha256=media.sha256(self.dist/release.USB),
                           xiaobai_sha256=contract.XIAOBAI_SHA256, halotv_version="5.4", halotv_sha256=remote.HALO_SHA256)
        self.notes = self.root/'notes.md'

    def publish(self):
        (self.dist/'boot-contract.json').write_text(json.dumps(self.report), encoding='utf8')
        release.publish(self.dist, 41, self.commit, self.notes, self.root)

    def test_only_usb_apks_and_documentation(self):
        self.publish()
        expected = {'HaloTV.apk', 'Xiaobai.apk', 'E900V22F-Suite-USB.img', 'boot-contract.json',
                    'CHANGELOG.md', 'HaloTV-Licenses.zip'}
        with zipfile.ZipFile(self.dist/'HaloTV-Licenses.zip') as docs:
            self.assertEqual(set(docs.namelist()), set(release.LICENSES) | {'assets/licenses/example.txt'})
        self.assertEqual({p.name for p in self.dist.iterdir()}, expected | {'SHA256SUMS.txt'})
        self.assertEqual((self.dist/'SHA256SUMS.txt').read_text().splitlines(),
                         [media.sha256(self.dist/name) + '  ' + name for name in sorted(expected)])
        notes = self.notes.read_text(encoding='utf8')
        self.assertIn('Xiaobai.apk', notes)
        self.assertIn(self.commit, notes)

    def test_south_signed_channel(self):
        with patch.object(release, 'TIDE_OTA', True), patch.dict(self.report, tide_ota=True):
            self.publish()
        page = self.notes.read_text(encoding='utf8')
        self.assertIn(release.changelog()[1], page)
        self.assertIn('华南签名适配版', page)
        self.assertIn('tide-ota-41', page)
        ota = (self.root/'ota-notes.md').read_text(encoding='utf8')
        self.assertIn(release.changelog()[1], ota)
        self.assertIn('suite-build-41', ota)
        self.assertIn(self.commit, ota)
        self.assertIn('tide.json', ota)
        self.assertIn(tide_ota.PACKAGE, ota)
        self.assertIn('先备份', ota)
        with self.assertRaisesRegex(ValueError, 'USB-only'):
            tide_ota.signed_body(40, self.root / tide_ota.PACKAGE)
        target = self.root / 'recovery.img'
        _, digest = recovery.south(target)
        self.assertEqual(digest, recovery.SOUTH_PARTITION)
        self.assertNotEqual(recovery.south_ota_hash(), recovery.SOUTH_PARTITION)
        self.assertNotEqual(recovery.south_ota_hash(), recovery.RELEASE_SHA256)
        original = (release.ROOT/'lab/south/recovery.img').read_bytes()
        self.assertEqual(target.read_bytes(), original.ljust(recovery.SIZE, bytes(1)))
        self.assertIn(recovery.south_ota_hash().encode(), contract.ota_marker(41))
        for number in (28, 29, 40):
            self.assertIn(recovery.SOUTH_PARTITION.encode(), contract.ota_marker(number))
        for number in (27, 30, 38, 39):
            self.assertIn(recovery.RELEASE_SHA256.encode(), contract.ota_marker(number))

    def test_usb_only_release_has_no_update_link(self):
        with patch.object(release, 'TIDE_OTA', False), patch.dict(self.report, tide_ota=False):
            self.publish()
        self.assertFalse((self.root/'ota-notes.md').exists())
        page = self.notes.read_text(encoding='utf8')
        self.assertNotIn('/releases/tag/tide-ota-', page)
        self.assertIn('不生成或发布 OTA 包、在线更新清单', page)

    def test_settings_and_preload_inventory(self):
        checks = self.report['image_checks']
        for fields in ({'settings': 'com.e900v22f.suite'}, {'default_home': 'other'},
                       {'user_apps': []}, {'user_apps': ['com.htwmedia.htv', 'com.xiaobaifile.tv']}):
            with self.subTest(fields=fields), patch.dict(checks, fields), self.assertRaises(ValueError):
                self.publish()

    def test_block_old_feed_or_installation_package_in_staging(self):
        for filename in ('latest.json', 'latest.json.sig', 'tide.json', 'E900V22F-Suite-OTA.zip', 'HTV.apk', 'E900V22FSuite.apk'):
            with self.subTest(name=filename):
                (self.dist/filename).write_bytes(b'old')
                with self.assertRaisesRegex(ValueError, 'unexpected release files'):
                    self.publish()
                (self.dist/filename).unlink()

    def test_block_mismatched_or_ambiguous_image(self):
        for fields in ({'tide_ota': not release.TIDE_OTA}, {'tide_ota': 1}, {'partitions': {}}, {'channel': recovery.CHANNEL},
                       {'tide_sha256': ''}, {'online_ota': True}, {'online_ota': 0},
                       {'build': 19}, {'suite_sha256': '0'*64},
                       {'htv_sha256': '1'*64}, {'xiaobai_sha256': '0'*64}, {'halotv_sha256': '0'*64},
                       {'recovery_sha256': recovery.RELEASE_SHA256}, {'sha256': '1'*64}, {'image_checks': {}}):
            with self.subTest(fields=fields), patch.dict(self.report, fields), self.assertRaises(ValueError):
                self.publish()
        del self.report['online_ota']
        with self.assertRaises(ValueError):
            self.publish()

    def test_latest_assets_and_licenses(self):
        release_info = dict(tag_name='v6.0-halo', draft=False, prerelease=False, assets=[
            dict(name='HaloTV-6.0-' + suffix, digest='sha256:' + value * 64)
            for suffix, value in [('standard.apk', 'a'), ('source.zip', 'b'), ('guard.apk', 'c')]])
        self.assertEqual(halo_release.resolve(release_info),
                         dict(HALO_SHA256='a' * 64, HALO_SOURCE='b' * 64, HALO_VERSION='6.0'))
        release_info['assets'][0]['digest'] = None
        with self.assertRaises(ValueError):
            halo_release.resolve(release_info)
        for prefix in ('', 'HaloTV-6.0-498-329/'):
            with zipfile.ZipFile(self.root/'source.zip', 'w') as source:
                for name in release.LICENSES:
                    source.writestr(prefix + name, 'license')
                source.writestr(prefix + 'app/src/main/java/app/orchard/tv/apps/LayoutStore.kt',
                                'getSharedPreferences("layout" putString("order" putString("folders" "folder:"')
            halo_release.extract_licenses(self.root)
            self.assertEqual((self.root/'LICENSE').read_text(), 'license')

    def test_first_home_layout(self):
        script = (release.ROOT/'rootfs/e900-preinstall.sh').read_text(encoding='utf8')
        function = script.split('seed_layout() {', 1)[1].split('\n}\n', 1)[0]
        fixture = """
home_dir=.
stat() { echo 10001; }
chown() { :; }
restorecon() { :; }
seed_layout() {
""" + function + '\n}\nseed_layout\n'
        layout = self.root/'shared_prefs/layout.xml'
        for existing in (False, True):
            if existing:
                layout.write_text('<map>\n<string name="order">cn.tide.tv,example,com.xiaobaifile.tv</string>\n'
                                  '<string name="folders">[]</string>\n</map>')
            subprocess.run(['sh', '-s'], input=fixture, text=True, cwd=self.root, check=True)
            fields = {entry.get('name'): entry.text for entry in ET.parse(layout).getroot()}
            self.assertEqual(fields['order'], 'folder:tide-system' + (',example' if existing else ''))
            self.assertEqual(json.loads(fields['folders'])[0]['apps'],
                             [remote.SETTINGS, contract.XIAOBAI])
            before = layout.read_bytes()
            subprocess.run(['sh', '-s'], input=fixture, text=True, cwd=self.root, check=True)
            self.assertEqual(layout.read_bytes(), before)

    def test_live_access_checks_target_and_operation(self):
        script = (release.ROOT/'rootfs/e900-preinstall.sh').read_text(encoding='utf8')
        body = script.split('apply_access() {', 1)[1].split('\n}\n', 1)[0]
        fixture = """
am() { echo 0; }
cmd() {
    case "$*" in
        'package list packages -U --user 0 app.example') echo 'package:app.example uid:10044' ;;
    esac
}
token=abc-123
tide_access() { echo "$*" >> calls; }
apply_access() {
""" + body + """
}
uid=10044 pkg=app.example op=WRITE_SETTINGS choice=allow
apply_access || exit 1
uid=10045
if apply_access; then exit 1; fi
uid=10044 op=WRITE_SECURE_SETTINGS
if apply_access; then exit 1; fi
op=WRITE_SETTINGS pkg='app.example;other'
if apply_access; then exit 1; fi
pkg=app.example op=NOTIFICATIONS choice=ignore
apply_access || exit 1
op=SYSTEM_ALERT_WINDOW choice=allow
apply_access || exit 1
op=PERMISSION/android.permission.CAMERA
apply_access || exit 1
choice='allow grant'
if apply_access; then exit 1; fi
choice=allow op=UNKNOWN
if apply_access; then exit 1; fi
"""
        subprocess.run(['sh', '-s'], input=fixture, text=True, cwd=self.root, check=True)
        self.assertEqual((self.root/'calls').read_text().splitlines(),
                         ['10044 app.example WRITE_SETTINGS allow abc-123',
                          '10044 app.example NOTIFICATIONS ignore abc-123',
                          '10044 app.example SYSTEM_ALERT_WINDOW allow abc-123',
                          '10044 app.example PERMISSION/android.permission.CAMERA allow abc-123'])

    def test_one_boot_adb_rechecks_auth_and_network(self):
        script = (release.ROOT/'rootfs/e900-preinstall.sh').read_text(encoding='utf8')
        body = script.split('apply_debug_once() {', 1)[1].split('\n}\n', 1)[0]
        fixture = """
settings() {
    case "$*" in
        'get global tide_adb_once') cat request ;;
        'delete global tide_adb_once') echo null > request ;;
        'get global adb_enabled') echo "$enabled" ;;
    esac
}
getprop() {
    case "$1" in
        ro.adb.secure) echo "$secure" ;;
        init.svc.adbd) echo running ;;
        service.adb.tcp.port) if [ -f port ]; then cat port; fi ;;
    esac
}
setprop() {
    echo "$*" >> operations
    echo "$2" > port
}
ip() { echo "2: eth0    inet 192.168.1.4/24 brd 192.168.1.255 scope global eth0"; }
sleep() { :; }
apply_debug_once() {
""" + body + '\n}\napply_debug_once\napply_debug_once\n'
        for secure, enabled, request, allowed in [
                (0, 1, '192.168.1.4', False), (1, 0, '192.168.1.4', False),
                (1, 1, '192.168.1.5', False), (1, 1, '192.168.1.4;exit', False),
                (1, 1, '192.168.1.4', True)]:
            with tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                (root/'request').write_text(request)
                subprocess.run(['sh', '-s'], input=f'secure={secure}\nenabled={enabled}\n' + fixture,
                               cwd=root, text=True, check=True)
                self.assertEqual((root/'request').read_text().strip(), 'null')
                ops = root/'operations'
                self.assertEqual(ops.read_text().splitlines() if ops.exists() else [],
                                 ['service.adb.tcp.port 5555'] if allowed else [])

    def test_only_file_manager_installs_once(self):
        # The shell fixture stands in for Android's package manager. Leave a
        # legacy APK beside the real payload to catch wildcard installation.
        script = (release.ROOT/'rootfs/e900-preinstall.sh').read_text(encoding='utf8')
        script = script.replace('payload=/vendor/etc/e900-preload', 'payload=.').replace('state=/data/local', 'state=.')
        mock = '''
        pm() {
            case "$*" in
                'path --user 0 android') echo package:android ;;
                'path --user 0 com.xiaobaifile.tv')
                    if [ -f installed ]; then echo package:installed; fi ;;
                'install -R --user 0 -S 4') cat >> attempts; touch installed ;;
                *) echo "$*" >> unexpected ;;
            esac
        }
        '''
        for name in ('Xiaobai.apk', 'HTV.apk'):
            (self.root/name).write_bytes(b'file')
        subprocess.run(['sh', '-s'], input=mock + script, text=True, cwd=self.root, check=True)
        self.assertTrue((self.root/'e900-installed-com.xiaobaifile.tv').exists())
        (self.root/'installed').unlink()
        subprocess.run(['sh', '-s'], input=mock + script, text=True, cwd=self.root, check=True)
        self.assertFalse((self.root/'unexpected').exists())
        self.assertEqual((self.root/'attempts').read_bytes(), b'file')

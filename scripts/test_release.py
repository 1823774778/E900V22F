"""Exercise the published file set independently of the gigabyte-scale image build."""
import json
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile
from unittest.mock import Mock, patch

from build_8188 import check_settings
from fh8188 import contract, media, recovery, remote
import release


class UsbReleaseTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.dist = self.root / 'dist'
        self.dist.mkdir()
        for name in (release.USB, 'E900V22FSuite.apk'):
            (self.dist/name).write_bytes(name.encode('ascii'))
        with zipfile.ZipFile(self.dist/'HaloTV.apk', 'w') as apk:
            apk.writestr('assets/licenses/example.txt', b'notice')
        for name in release.LICENSES:
            (self.root/name).write_text(name)
        pinned = patch.object(remote, 'HALO_SHA256', media.sha256(self.dist/'HaloTV.apk'))
        pinned.start()
        self.addCleanup(pinned.stop)
        self.commit = '1' * 40
        self.report = dict(build=25, channel=recovery.CHANNEL, base_sha256=media.BASE_SHA256,
                           recovery_sha256=recovery.RELEASE_SHA256, online_ota=True,
                           image_checks=dict(readable_ota_identity=contract.MARKER, identity_matches_build_prop=True,
                                             default_home='app.halotv.launcher/app.orchard.tv.MainActivity',
                                             remote_voice=dict(mic_idc=remote.CMCC_IDC, bluetooth_privileged=remote.SUITE,
                                                               arm_receiver=True)),
                           sha256=media.sha256(self.dist/release.USB),
                           suite_sha256=media.sha256(self.dist/'E900V22FSuite.apk'),
                           halotv_sha256=remote.HALO_SHA256)
        self.notes = self.root/'notes.md'

    def publish(self):
        (self.dist/'boot-contract.json').write_text(json.dumps(self.report), encoding='utf8')
        release.publish(self.dist, 25, self.commit, self.notes, self.root)

    def test_only_usb_apks_and_documentation(self):
        self.publish()
        expected = {'HaloTV.apk', 'E900V22FSuite.apk', 'E900V22F-Suite-USB.img', 'boot-contract.json',
                    'CHANGELOG.md', 'HaloTV-Licenses.zip'}
        with zipfile.ZipFile(self.dist/'HaloTV-Licenses.zip') as docs:
            self.assertEqual(set(docs.namelist()), set(release.LICENSES) | {'assets/licenses/example.txt'})
        self.assertEqual({p.name for p in self.dist.iterdir()}, expected | {'SHA256SUMS.txt'})
        self.assertEqual((self.dist/'SHA256SUMS.txt').read_text().splitlines(),
                         [media.sha256(self.dist/name) + '  ' + name for name in sorted(expected)])
        notes = self.notes.read_text(encoding='utf8')
        self.assertIn('实验性在线 OTA', notes)
        self.assertIn(self.commit, notes)

    def test_south_usb_only(self):
        self.report.update(build=28,channel=recovery.SOUTH_CHANNEL,recovery_sha256=recovery.SOUTH_PARTITION,online_ota=False)
        (self.dist/'boot-contract.json').write_text(json.dumps(self.report))
        release.publish(self.dist,28,self.commit,self.notes,self.root)
        self.assertIn('华南 Recovery', self.notes.read_text(encoding='utf8'))
        self.assertNotIn('ota-build-28', self.notes.read_text(encoding='utf8'))
        for fields in ({'online_ota':True},{'recovery_sha256':recovery.RELEASE_SHA256},{'channel':recovery.CHANNEL}):
            with patch.dict(self.report,fields), self.assertRaises(ValueError):
                (self.dist/'boot-contract.json').write_text(json.dumps(self.report))
                release.verify(self.dist,28,self.commit)

    def test_paused_ota(self):
        self.report.update(build=32, online_ota=False, htv_sha256='a' * 64, xiaobai_sha256=contract.XIAOBAI_SHA256)
        self.report['image_checks']['user_apps'] = [contract.HTV, contract.XIAOBAI]
        report = self.dist / 'boot-contract.json'
        report.write_text(json.dumps(self.report))
        release.publish(self.dist, 32, self.commit, self.notes, self.root)
        self.assertIn('已暂停 OTA', self.notes.read_text(encoding='utf8'))
        self.report['online_ota'] = True
        report.write_text(json.dumps(self.report))
        with self.assertRaises(ValueError):
            release.verify(self.dist, 32, self.commit)

    def test_resume_ota_with_both_user_apps(self):
        self.report.update(build=30, htv_sha256='a' * 64, xiaobai_sha256=contract.XIAOBAI_SHA256)
        self.report['image_checks']['user_apps'] = ['com.htwmedia.htv', 'com.xiaobaifile.tv']
        report = self.dist / 'boot-contract.json'
        report.write_text(json.dumps(self.report))
        release.publish(self.dist, 30, self.commit, self.notes, self.root)
        self.assertIn('实验性在线 OTA', self.notes.read_text(encoding='utf8'))
        self.assertEqual({p.name for p in self.dist.iterdir()}, release.ASSETS | {'SHA256SUMS.txt'})
        self.assertIn(recovery.CHANNEL.encode(), contract.ota_marker(30))
        self.assertIn(recovery.SOUTH_CHANNEL.encode(), contract.ota_marker(29))
        for fields in ({'online_ota': False}, {'channel': recovery.SOUTH_CHANNEL},
                       {'recovery_sha256': recovery.SOUTH_PARTITION}, {'xiaobai_sha256': '0' * 64}):
            with patch.dict(self.report, fields), self.assertRaises(ValueError):
                report.write_text(json.dumps(self.report))
                release.verify(self.dist, 30, self.commit)

    def test_block_old_feed_or_installation_package_in_staging(self):
        for filename in ('latest.json', 'latest.json.sig', 'E900V22F-Suite-OTA.zip'):
            with self.subTest(name=filename):
                (self.dist/filename).write_bytes(b'old')
                with self.assertRaisesRegex(ValueError, 'unexpected release files'):
                    self.publish()
                (self.dist/filename).unlink()

    def test_block_mismatched_or_ambiguous_image(self):
        for fields in ({'online_ota': False}, {'online_ota': 0}, {'build': 19}, {'suite_sha256': '0'*64},
                       {'sha256': '1'*64}, {'image_checks': {}}):
            with self.subTest(fields=fields), patch.dict(self.report, fields), self.assertRaises(ValueError):
                self.publish()
        del self.report['online_ota']
        with self.assertRaises(ValueError):
            self.publish()

    def test_remote_voice_image(self):
        system, vendor = Mock(), Mock()
        files = {'/etc/permissions/' + f.name: f.read_bytes() for f in (release.ROOT/'rootfs').glob('privapp-permissions-*.xml')}
        decoder = '/priv-app/E900V22FSuite/lib/arm/libe900voice.so'
        files[decoder] = b'\x7fELF\x01' + bytes(13) + b'(\0Java_com_e900v22f_suite_RemoteDecoder_decode'
        system.file.side_effect = files.__getitem__
        vendor.file.return_value = remote.CMCC_MIC
        self.assertEqual(contract.verify_voice(system, vendor), self.report['image_checks']['remote_voice'])
        with patch.dict(files, {decoder: b''}), self.assertRaisesRegex(ValueError, 'ARM remote receiver'):
            contract.verify_voice(system, vendor)
        policy = '/etc/permissions/privapp-permissions-e900-suite.xml'
        with patch.dict(files, {policy: files[policy].replace(b'BLUETOOTH_PRIVILEGED', b'BLUETOOTH')}), self.assertRaises(ValueError):
            contract.verify_voice(system, vendor)
        vendor.file.return_value = b'audio.mic = 0'
        with self.assertRaisesRegex(ValueError, 'CMCC microphone'):
            contract.verify_voice(system, vendor)
        with patch.dict(self.report['image_checks']['remote_voice'], {'arm_receiver': False}), self.assertRaises(ValueError):
            self.publish()

    def test_apk_and_privapp_policy(self):
        path = release.ROOT/'rootfs/privapp-permissions-e900-suite.xml'
        self.assertEqual({p.get('name') for p in ET.parse(path).iter('permission')},
                         {'android.permission.WRITE_SECURE_SETTINGS', 'android.permission.PACKAGE_USAGE_STATS',
                          'android.permission.BLUETOOTH_PRIVILEGED', 'android.permission.CHANGE_COMPONENT_ENABLED_STATE'} | contract.OTA_GRANTS)
        for policy in (release.ROOT/'rootfs').glob('privapp-permissions-*.xml'):
            self.assertNotIn(remote.HALOTV, policy.read_text())
        grants = b'android.permission.BLUETOOTH_PRIVILEGED android.permission.RECORD_AUDIO android.permission.INTERNET' + b' '.join(p.encode() for p in contract.OTA_GRANTS)
        key = 'assets/ota/release-public.der'
        pub = (release.ROOT/'app/src/main'/key).read_bytes()
        app = self.root/'suite.apk'
        with zipfile.ZipFile(app, 'w') as archive:
            archive.writestr(key, pub)
            archive.writestr('classes.dex', b'Landroid/os/RecoverySystem;verifyPackage\0')
        with patch('build_8188.subprocess.check_output', return_value=grants):
            check_settings('aapt', app)
        for permission in contract.OTA_GRANTS:
            with patch('build_8188.subprocess.check_output', return_value=grants.replace(permission.encode(), b'')), self.assertRaises(ValueError):
                check_settings('aapt', app)
        for manifest, name, data in [(b'android.settings.SYSTEM_UPDATE_SETTINGS', 'classes.dex', b''),
                                     (b'UpdateActivity', 'classes.dex', b''),
                                     (b'', 'classes2.dex', b'scheduleUpdateOnBoot\0'),
                                     (b'', 'classes.dex', b'setupBcb\0'),
                                     (b'', 'assets/ota/release-public.der', b''),
                                     (b'', 'lib/x86/libvosk.so', b'')]:
            with self.subTest(entry=name), zipfile.ZipFile(app, 'w') as archive:
                if name != key:
                    archive.writestr(key, pub)
                archive.writestr(name, data)
            with patch('build_8188.subprocess.check_output', return_value=grants + manifest), self.assertRaises(ValueError):
                check_settings('aapt', app)


if __name__ == '__main__':
    unittest.main()

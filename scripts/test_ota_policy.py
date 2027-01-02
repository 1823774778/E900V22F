"""Offline 8188 regressions. No access to a device, release service or signing key."""
import io
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import Mock, patch
import zipfile

from build_8188 import VERSION, properties
from fh8188 import contract, media, panel, recovery, remote
import ota_policy as policy
from release import changelog
from verify_ota_signature import verify


class FirmwareTest(unittest.TestCase):
    def test_board_kernel_requirements(self):
        matrix = b'''<compatibility-matrix><kernel version="4.9.84">
            <conditions><config><key>CONFIG_ARM</key><value>y</value></config></conditions>
            <config><key>CONFIG_SAMPLE</key><value>y</value></config>
            <config><key>CONFIG_DISABLED</key><value>n</value></config>
            </kernel></compatibility-matrix>'''
        self.assertEqual(contract.kernel_requirements(b'CONFIG_ARM=y\nCONFIG_SAMPLE=y\n', matrix), 2)
        self.assertEqual(contract.kernel_requirements(b'CONFIG_ARM64=y\n', matrix), 0)
        with self.assertRaisesRegex(ValueError, 'CONFIG_SAMPLE'):
            contract.kernel_requirements(b'CONFIG_ARM=y\n', matrix)
        self.assertEqual(contract.mount_table(b'# comment\n/dev/block/data /data ext4 defaults # note\n'),
                         {('/dev/block/data', '/data', 'ext4')})

    def test_only_one_copy_of_each_build_property(self):
        original = b'ro.product.device=p291_iptv\nro.e900v22f.build=1\nro.e900v22f.build=2\n'
        data = properties(original, {'ro.e900v22f.build': '15', 'ro.e900v22f.channel': recovery.CHANNEL})
        self.assertEqual(data.count(b'ro.e900v22f.build='), 1)
        self.assertIn(b'ro.e900v22f.build=15\n', data)
        self.assertTrue(data.startswith(b'ro.product.device=p291_iptv\n'))

    def test_readable_system_identity(self):
        marker = contract.ota_marker(18)
        files = {contract.MARKER: marker, '/build.prop': b'ro.product.device=p291_iptv\n' + marker,
                 '/etc/security/otacerts.zip': recovery.trust_store()}
        fs = Mock()
        fs.file.side_effect = files.__getitem__
        fs.find.side_effect = lambda path: path if path in files else None
        label = b'u:object_r:system_file:s0\0'
        fs.metadata.return_value = (0o100644, 0, 0, label)
        contract.verify_identity(fs, 18)
        for mode, uid, context in [(0o100600, 0, label), (0o100644, 1000, label), (0o100644, 0, b'')]:
            fs.metadata.return_value = (mode, uid, 0, context)
            with self.assertRaisesRegex(ValueError, 'not readable'):
                contract.verify_identity(fs, 18)
        fs.metadata.return_value = (0o100644, 0, 0, label)
        for path, value in [(contract.MARKER, contract.ota_marker(19)), ('/build.prop', marker + marker),
                            ('/build.prop', contract.ota_marker(16)), ('/etc/security/otacerts.zip', b'')]:
            with patch.dict(files, {path: value}), self.assertRaises(ValueError):
                contract.verify_identity(fs, 18)
        del files[contract.MARKER]
        with self.assertRaisesRegex(ValueError, 'not readable'):
            contract.verify_identity(fs, 18)

    def test_trust_store(self):
        self.assertEqual(recovery.sha(recovery.trust_store()),
                         '74aad6ee75643f270808687b79f7a8982dd12f8549e668bf2a1c8d1bbc62fde4')
        with zipfile.ZipFile(io.BytesIO(recovery.trust_store())) as trust:
            self.assertEqual(trust.namelist(), ['ota.x509.pem'])
            self.assertEqual(recovery.sha(trust.read('ota.x509.pem')), recovery.CERT_SHA256)
        key = recovery.ROOT / 'signing/ota.keys'
        self.assertEqual(recovery.sha(key.read_bytes().replace(b'\r\n', b'\n')), recovery.KEY_SHA256)
        self.assertNotEqual(recovery.certificate(), (recovery.ROOT / 'signing/testkey.x509.pem').read_bytes())

    def test_sparse_roundtrip(self):
        with tempfile.TemporaryDirectory() as tmp:
            raw, packed = (Path(tmp)/name for name in ('sample', 'sparse'))
            raw.write_bytes(bytes(4096) + b'a'*8192 + bytes(4096) + b'\x80'*4096)
            media.encode(raw, packed)
            buf = io.BytesIO()
            with packed.open('rb') as stream:
                self.assertEqual(media.unpack_sparse(stream, packed.stat().st_size, buf.write), raw.stat().st_size)
            self.assertEqual(buf.getvalue(), raw.read_bytes())
            broken = bytearray(packed.read_bytes())
            struct.pack_into('<I', broken, 32, 999)
            with self.assertRaises(ValueError):
                media.unpack_sparse(io.BytesIO(broken), len(broken), buf.write)
            with self.assertRaises(ValueError):
                media.extract(raw, Path(tmp))

    def test_dtb_rejects_other_boards(self):
        with self.assertRaises(ValueError):
            panel.patch(b'not the exact 8188 multi-dtb')
        self.assertEqual(set(panel.LEDS), {'sys_green', 'sys_red', 'net_green', 'net_red', 'remote_led'})
        self.assertEqual(len({v[:2] for v in panel.LEDS.values()}), 5)

    def test_remote_specific_keys(self):
        data = b'key 113 VOLUME_MUTE\nkey 115 VOLUME_UP\nkey 139 MENU\nkey 116 POWER\nkey 217 SEARCH\nkey 63 F5\n'
        for pair in remote.REMOTES:
            keys = remote.mappings(remote.layout(pair, data))
            self.assertEqual(keys[217], 'SEARCH')
            self.assertEqual(keys[63], 'F5')
            self.assertEqual(keys[176], 'SETTINGS')
            for code in (377, 378, ('usage', 0x0c0089), ('usage', 0x0c0097)):
                self.assertEqual(keys[code], 'STEM_2')
            existing = remote.layout(pair, data + b'key 377 TV_INPUT\n')
            self.assertEqual(remote.mappings(existing)[377], 'TV_INPUT')
            for k in [113, 115, 116, 139]:
                self.assertEqual(keys[k], remote.mappings(data)[k])
        with self.assertRaises(ValueError):
            remote.layout('1d5a_c081', data + b'key 217 SEARCH\n')

    def test_home_key_and_hid_consumer_home(self):
        for pair in remote.REMOTES:
            keys = remote.mappings(remote.layout(pair, b'key 102 MOVE_HOME\nkey 172 HOME\n'))
            self.assertEqual([keys[102], keys[172], keys[('usage', 0x0c0223)]], ['HOME'] * 3)

    def test_remote_name_fallback_keeps_microphone_and_protected_keys(self):
        source = b'key 63 F5\nkey 377 TV\nkey 378 TV\nkey 116 POWER\nkey 50 M\nkey 500 MOBILE_M\n'
        for name in ('SK-RM9300', 'SK_RM9300', 'SKRM9300', 'CMCC_Voice_Remote'):
            self.assertIn(name, remote.NAMED_REMOTES)
            keys = remote.mappings(remote.layout(name, source))
            self.assertEqual([keys[k] for k in (377, 378, ('usage', 0x0c0089), ('usage', 0x0c0097))],
                             ['STEM_2'] * 4)
            self.assertEqual([keys[k] for k in (63, 116, 50, 500)], ['F5', 'POWER', 'M', 'MOBILE_M'])

    def test_explicit_tv_usages_win_only_over_spare_keys(self):
        for device in remote.REMOTES + remote.NAMED_REMOTES:
            data = (b'key 377 F7\nkey usage 0x0c0089 GUIDE\nkey 378 DVR\n'
                    b'key usage 0x0c0097 TV_POWER\nkey 65 F7\nkey 500 INFO\n')
            keys = remote.mappings(remote.layout(device, data))
            self.assertEqual([keys[k] for k in (377, ('usage', 0x0c0089), 378)], ['STEM_2'] * 3)
            self.assertEqual([keys[k] for k in (('usage', 0x0c0097), 65, 500)], ['TV_POWER', 'F7', 'INFO'])
            for protected in ('VOLUME_UP', 'HOME', 'TV_POWER', 'POWER', 'DPAD_LEFT', 'SEARCH'):
                keys = remote.mappings(remote.layout(device, f'key 377 {protected}\n'.encode()))
                self.assertEqual(keys[377], protected)
                self.assertNotIn(('usage', 0x0c0089), keys)

    def test_mic_is_available_to_the_tide_key_filter(self):
        for pair, code, name in [('1d5a_c082', 217, 'ASSIST'), ('7545_0180', 217, 'ASSIST'),
                                 ('7045_1820', 194, 'VOICE_ASSIST')]:
            original = f'key {code} {name}\nkey 63 F5\nkey 500 MOBILE_M\n'.encode()
            keys = remote.mappings(remote.layout(pair, original))
            self.assertEqual(keys[code], 'SEARCH')
            self.assertEqual(keys[63], 'F5')
            self.assertEqual(keys[500], 'MOBILE_M')

    def test_home_and_settings_routes(self):
        entry = (b'<homeType><startType>startActivityForPackage</startType>'
                 b'<packageName>com.dangbei.tvlauncher</packageName></homeType>')
        home = remote.start_home(b'<homeTypes>' + entry * 3 + b'</homeTypes>')
        settings = (b'<keyFunction><keyValue>176</keyValue><event>startActivity</event>'
                    b'<packageName>com.android.settings</packageName>'
                    b'<className>com.android.settings.fh.MainActivity</className></keyFunction>')
        launcher = (b'<keyFunction><keyValue>3</keyValue><event>startActivity</event>'
                    b'<packageName>com.dangbei.tvlauncher</packageName>'
                    b'<className>com.dangbei.launcher.ui.main.MainActivity</className></keyFunction>')
        keys = remote.key_policy(b'<keyFunctions><keyType name="singlekey">' + settings + launcher * 2
                                 + b'</keyType></keyFunctions>')
        remote.verify_routes(home, keys)
        self.assertIn(b'<packageName>cn.tide.tv</packageName>', keys)
        self.assertIn(b'<className>cn.tide.tv.HarborActivity</className>', keys)
        self.assertNotIn(b'com.e900v22f.suite', home + keys)
        with self.assertRaises(ValueError):
            remote.verify_routes(home, keys.replace(b'cn.tide.tv.HarborActivity', b'missing'))
        with self.assertRaises(ValueError):
            remote.verify_routes(home.replace(remote.HALOTV.encode(), b'other'), keys)

    def test_ota_header_and_limits(self):
        hashes = {name: 'a'*64 for name in ('system', 'vendor', 'updater', 'vintf')}
        spec = policy.metadata(15, hashes)
        for line in [b'ota-type=BLOCK', b'pre-device=p291_iptv', b'suite-build=15', b'suite-mode=full-keep-data',
                     b'suite-recovery-sha256='+recovery.RELEASE_SHA256.encode(), b'suite-channel=fh8188-v1']:
            self.assertIn(line, spec.splitlines())
        for invalid in [None, True, 1, '15', 28, 29, 40, 2100000001]:
            with self.assertRaises(ValueError):
                policy.metadata(invalid, hashes)
        with patch.dict('os.environ', SOUTH_HASH='a' * 64):
            self.assertIn(b'suite-channel=fh8188-south-v1', policy.metadata(41, hashes))
        self.assertEqual(set(policy.SIZES), {'system', 'vendor'})
        self.assertLessEqual(sum(policy.SIZES.values()), policy.LIMIT)
        self.assertEqual(changelog()[0], VERSION)

    def test_reject_incorrect_archive(self):
        def validate(extra=None, stored=False, missing=None, short=False):
            stream = io.BytesIO()
            with zipfile.ZipFile(stream, 'w') as zw:
                for name in policy.CONTROL:
                    if name != missing:
                        zw.writestr(name, b'control')
                for name in ['system.img', 'vendor.img']:
                    zw.writestr(name, b'123' if short else b'1234', zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED)
                if extra:
                    zw.writestr(extra, b'unexpected')
            with zipfile.ZipFile(stream) as z, patch.dict(policy.SIZES, system=4, vendor=4):
                policy.check_entries(z)
        validate()
        for args in [dict(extra='boot.img'), dict(extra='data.img'), dict(missing=policy.CERT),
                     dict(missing=policy.BINARY), dict(stored=True), dict(short=True), dict(extra='../vendor.img')]:
            with self.assertRaises(ValueError):
                validate(**args)

    def test_reject_unsigned_zip_and_wrong_binary(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/'unsigned.zip'
            with zipfile.ZipFile(path, 'w') as zw:
                zw.writestr(policy.BINARY, b'bad')
            with self.assertRaises(ValueError):
                verify(path, recovery.CERT, 'openssl')
            with self.assertRaises(ValueError):
                policy.check_engine(b'\x7fELF' + bytes(2048))


if __name__ == '__main__':
    unittest.main()

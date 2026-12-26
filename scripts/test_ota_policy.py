#!/usr/bin/env python3
"""Small, offline regression tests for the E900V22F OTA policy.

The tests deliberately inspect the Edify contract and exercise the archive
allowlist with tiny mocked payloads.  They never create partition-sized files,
run recovery tools, or access a device.
"""

from __future__ import annotations

import hashlib
import re
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock


SCRIPTS = Path(__file__).resolve().parent
ROOT = SCRIPTS.parent
sys.path.insert(0, str(SCRIPTS))

import ota_policy  # noqa: E402
import stock_update  # noqa: E402
import verify_outputs  # noqa: E402


CALLABLES = {
    "abort",
    "apply_patch_check",
    "block_image_update",
    "file_getprop",
    "getprop",
    "greater_than_int",
    "is_mounted",
    "less_than_int",
    "mount",
    "package_extract_file",
    "range_sha1",
    "set_progress",
    "show_progress",
    "ui_print",
    "unmount",
}


class TemplateContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.template = ota_policy.TEMPLATE.read_text(encoding="ascii")

    def test_exact_edify_callable_allowlist(self):
        calls = re.findall(r"\b([A-Za-z_]\w*)\s*\(", self.template)
        self.assertEqual(set(calls), CALLABLES)
        self.assertNotIn("format", calls)
        self.assertNotIn("delete", calls)
        self.assertNotIn("run_program", calls)
        self.assertNotIn("wipe_cache", calls)
        self.assertNotIn("write_bootloader_image", calls)

    def test_preflight_order_and_only_two_write_destinations(self):
        first_write = self.template.index("block_image_update(")
        prerequisites = (
            'getprop("ro.product.device")',
            'apply_patch_check("EMMC:/dev/block/boot:',
            'apply_patch_check("EMMC:/dev/block/recovery:',
            'range_sha1("/dev/block/system",',
            'range_sha1("/dev/block/vendor",',
            '!is_mounted("/vendor")',
            '!is_mounted("/system")',
            'mount("ext4", "EMMC", "/dev/block/system", "/system")',
            'file_getprop("/system/build.prop", "ro.build.fingerprint")',
            'file_getprop("/system/build.prop", "ro.e900v22f.suite")',
            'unmount("/system")',
        )
        positions = [self.template.index(fragment) for fragment in prerequisites]
        self.assertEqual(positions, sorted(positions))
        self.assertTrue(all(position < first_write for position in positions))

        writes = re.findall(
            r'block_image_update\("(/dev/block/[^"\\]+)"', self.template
        )
        self.assertEqual(writes, ["/dev/block/vendor", "/dev/block/system"])
        vendor_write = self.template.index('block_image_update("/dev/block/vendor"')
        system_write = self.template.index('block_image_update("/dev/block/system"')
        self.assertLess(vendor_write, system_write)
        self.assertLess(
            self.template.index('range_sha1("/dev/block/vendor", "2,0,81920")', vendor_write),
            system_write,
        )
        self.assertLess(
            self.template.index('range_sha1("/dev/block/system", "2,0,327680")', system_write),
            len(self.template),
        )

    def test_write_readback_and_keep_data_message_are_retained(self):
        vendor_write = self.template.index('block_image_update("/dev/block/vendor"')
        vendor_readback = self.template.index(
            'range_sha1("/dev/block/vendor", "2,0,81920") == "@VENDOR@"'
        )
        system_write = self.template.index('block_image_update("/dev/block/system"')
        system_readback = self.template.index(
            'range_sha1("/dev/block/system", "2,0,327680") == "@SYSTEM@"'
        )
        self.assertLess(vendor_write, vendor_readback)
        self.assertLess(vendor_readback, system_write)
        self.assertLess(system_write, system_readback)
        self.assertIn("User data was not formatted.", self.template)


class PolicyBoundaryTests(unittest.TestCase):
    def test_control_files_rejects_out_of_range_suite_builds(self):
        for build in (9, 2_100_000_001, 10.5, '11', None):
            with self.subTest(build=build):
                with self.assertRaisesRegex(ValueError, "invalid Suite build number"):
                    ota_policy.control_files(build, Path("missing-system"), Path("missing-vendor"))

    def test_template_change_requires_independent_review(self):
        with tempfile.TemporaryDirectory(prefix="ota-policy-") as td:
            path = Path(td) / "candidate.in"
            original = ota_policy.TEMPLATE.read_text(encoding="ascii")
            for candidate in (
                original.replace('less_than_int(', 'greater_than_int('),
                original + 'package_extract_file("vendor.patch.dat", "/dev/block/data");\n',
                original + 'format("ext4", "EMMC", "/dev/block/data", "0", "/data");\n',
            ):
                path.write_text(candidate, encoding="ascii")
                with mock.patch.object(ota_policy, "TEMPLATE", path):
                    with self.assertRaisesRegex(ValueError, "unreviewed keep-data updater template"):
                        ota_policy.control_files(10, Path("missing-system"), Path("missing-vendor"))

    def test_invalid_transfer_ranges_and_incremental_operations_fail(self):
        for command in ("new 0", "new 2,4,4", "new 2,-1,1", "move 2,0,1", "bsdiff 2,0,1"):
            with self.subTest(command=command), self.assertRaises(ValueError):
                stock_update.parse_transfer("4\n1\n0\n0\n" + command + "\n")
        for count in (0, -1, 1.5):
            with self.assertRaises(ValueError):
                stock_update.new_transfer_list(count)

    def test_blockimg_v4_is_required_and_illegal_versions_fail(self):
        with self.assertRaisesRegex(ValueError, "unsupported blockimg transfer version: 5"):
            stock_update.parse_transfer("5\n0\n0\n0\n")

        with tempfile.TemporaryDirectory(prefix="ota-policy-") as td:
            root = Path(td)
            compressed = root / "empty.br"
            output = root / "partition.raw"
            compressed.write_bytes(b"")
            with self.assertRaisesRegex(ValueError, "expected transfer version 4, got 3"):
                stock_update.restore_partition("3\n0\n0\n0\n", compressed, output)

    def test_new_transfer_list_is_exact_blockimg_v4_shape(self):
        text = stock_update.new_transfer_list(17)
        self.assertEqual(text, "4\n17\n0\n0\nnew 2,0,17\n")
        version, total, stash, commands = stock_update.parse_transfer(text)
        self.assertEqual((version, total, stash), (4, 17, (0, 0)))
        self.assertEqual(commands, [("new", [(0, 17)])])


class ArchiveAllowlistTests(unittest.TestCase):
    """Use real pack/verify logic with one-block images and an identity codec."""

    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="ota-policy-")
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.archive = self.root / "candidate.zip"
        self.system, self.vendor = self.root / "system.raw", self.root / "vendor.raw"
        self.system.write_bytes(b"s" * stock_update.BLOCK_SIZE)
        self.vendor.write_bytes(b"v" * stock_update.BLOCK_SIZE)
        dependencies = {name: name.encode("ascii") for name in ota_policy.FIXED}
        digests = {name: hashlib.sha256(data).hexdigest() for name, data in dependencies.items()}
        for patch in (mock.patch.dict(ota_policy.FIXED, digests),
                      mock.patch.dict(ota_policy.BLOCKS, system=1, vendor=1)):
            patch.start()
            self.addCleanup(patch.stop)
        stock = self.root / "stock.zip"
        with zipfile.ZipFile(stock, "w") as z:
            for name, data in dependencies.items():
                z.writestr(name, data)
            z.writestr(ota_policy.SCRIPT, b"forbidden stock script")
            z.writestr("boot.img", b"not for OTA")
        with mock.patch.object(stock_update, "compress_brotli", stock_update.shutil.copyfile):
            stock_update.pack_ota(123, stock, self.system, self.vendor, self.archive, self.root)
        with zipfile.ZipFile(self.archive) as z:
            self.entries = {name: z.read(name) for name in z.namelist()}

    def _write_archive(self, *, changes=None, compressed=None, duplicate=None):
        with zipfile.ZipFile(self.archive, "w", allowZip64=False) as z:
            for name, data in (self.entries | (changes or {})).items():
                method = zipfile.ZIP_DEFLATED if name == compressed else zipfile.ZIP_STORED
                z.writestr(name, data, compress_type=method)
            if duplicate:
                with self.assertWarns(UserWarning):
                    z.writestr(duplicate, b"duplicate")

    def _verify(self, build=123, unsigned=True):
        def decoded(path):
            return path.stat().st_size, verify_outputs.sha256_file(path)

        with mock.patch.object(verify_outputs, "decompressed_hash_with_cli", decoded):
            verify_outputs.verify_ota(self.archive, self.system, self.vendor, unsigned, build)

    def test_exact_entry_allowlist_accepts_minimal_package(self):
        self.assertEqual(len(self.entries), 11)
        self.assertNotIn("boot.img", self.entries)
        self.assertNotIn(b"forbidden stock script", self.entries[ota_policy.SCRIPT])
        self.assertIn(b"suite-mode=full-keep-data\nsuite-build=123\n", self.entries[ota_policy.METADATA])
        self._verify()
        self._verify(build=None)

    def test_old_format_entry_is_rejected(self):
        self._write_archive(changes={"system.transfer.list": b"3\n1\n0\n0\nnew 2,0,1\n"})
        with self.assertRaisesRegex(ValueError, "keep-data policy mismatch"):
            self._verify()

    def test_duplicate_entry_is_rejected(self):
        self._write_archive(duplicate=ota_policy.METADATA)
        with self.assertRaisesRegex(ValueError, "duplicate or unexpected OTA entries"):
            self._verify()

    def test_unexpected_entry_is_rejected(self):
        for name in ("system.old.dat", "skparam.transfer.list", "boot.img", "../system.patch.dat"):
            self._write_archive(changes={name: b"unexpected"})
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "unexpected OTA entries"):
                self._verify()

    def test_unsigned_and_wrong_build_fail(self):
        with self.assertRaisesRegex(ValueError, "unexpected OTA entries"):
            self._verify(unsigned=False)
        with self.assertRaisesRegex(ValueError, "keep-data policy mismatch"):
            self._verify(build=124)

    def test_control_file_and_incremental_payload_changes_fail(self):
        for name, data in (
            (ota_policy.SCRIPT, self.entries[ota_policy.SCRIPT] + b"wipe_cache();\n"),
            (ota_policy.METADATA, self.entries[ota_policy.METADATA] + b"suite-build=124\n"),
            ("system.patch.dat", b"patch"),
            ("vendor.transfer.list", b"4\n1\n0\n0\nmove 2,0,1\n"),
        ):
            self._write_archive(changes={name: data})
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "keep-data policy mismatch"):
                self._verify()

    def test_invalid_payload_and_dependency_fail(self):
        self._write_archive(compressed="vendor.new.dat.br")
        with self.assertRaisesRegex(ValueError, "compressed zip entry"):
            self._verify()
        for name, data, error in (
            (ota_policy.BINARY, b"changed", "unexpected OTA dependency"),
            (ota_policy.METADATA, b"a" * 65537, "oversized OTA entry"),
            ("system.new.dat.br", b"", "invalid system brotli payload size"),
            ("vendor.new.dat.br", self.system.read_bytes(), "contents differ"),
            ("system.new.dat.br", b"short", "contents differ"),
        ):
            self._write_archive(changes={name: data})
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, error):
                self._verify()

    def test_short_partition_fails_before_packaging(self):
        self.vendor.write_bytes(b"short")
        with self.assertRaisesRegex(ValueError, "wrong vendor size"):
            ota_policy.control_files(123, self.system, self.vendor)


if __name__ == "__main__":
    unittest.main(verbosity=2)

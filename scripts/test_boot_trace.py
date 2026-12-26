"""Offline tests only: no adb, firmware writes, mounted filesystems or user logs."""

import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from boot_trace import summarize
from patch_rootfs import fix_input


class TraceTests(unittest.TestCase):
    def test_missing_is_not_failure(self):
        self.assertEqual(summarize(['no serial output'])['events'], {})
        result = summarize(['E900Boot: Requested HOME com.gentv.tv/.MainActivity'])
        self.assertEqual(list(result['events']), ['home_request'])

    def test_boot_stages_are_distinct_and_redacted(self):
        result = summarize(['BL2 Built : board-id-SENSITIVE', 'U-Boot 2015.01', 'Linux version 4.9',
                            'init: failed to mount /vendor', "init: starting service 'surfaceflinger'...",
                            'I SystemServer: StartServices', 'E900Boot: android.intent.action.LOCKED_BOOT_COMPLETED',
                            'E900IR: tab1=127 tab2=0', 'E900Boot: #7  7132 ms  home_first_draw',
                            'E900Boot: #7  7211 ms  home_first_key KEYCODE_ENTER',
                            'E900Boot: #8  7821 ms  home_first_draw Android-ID-SENSITIVE'])
        self.assertNotIn('SENSITIVE', json.dumps(result))
        self.assertEqual(set(result['events']), {'bl2_ddr', 'u_boot', 'kernel', 'mount_error', 'surfaceflinger',
                         'system_server', 'locked_boot', 'ir_tab1_nonzero', 'ir_tab2_zero', 'home_first_draw', 'home_first_key'})
        self.assertEqual(result['events']['home_first_draw'], {'first': 9, 'last': 11, 'count': 2})

    def test_loader_always_runs_both_and_reports_real_status(self):
        with tempfile.TemporaryDirectory() as td:
            vendor = Path(td)
            hw = vendor / 'etc/init/hw'
            hw.mkdir(parents=True)
            (vendor / 'bin').mkdir()
            for n, code in enumerate(('0xdd22', '0xff00'), 1):
                (vendor / f'etc/remote.tab{n}').write_bytes(
                    f'custom_code = {code}\n0x88 158 #BACK\n0x95 158 #BACK\n'.encode())
            (hw / 'init.amlogic.board.rc').write_bytes(
                b'on boot\n    chmod 666 /vendor/bin/remotecfg.sh\n    start load_remote\n'
                b'service load_remote /vendor/bin/sh /vendor/bin/remotecfg.sh\n')
            init = hw / 'init.amlogic.rc'
            init.write_bytes(b'service remotecfg /vendor/bin/remotecfg /vendor/etc/remote.conf\n    class main\n')
            with patch('patch_rootfs.owned'):
                fix_input(vendor)
            self.assertIn(b'remote.conf\n    disabled', init.read_bytes())
            script = (vendor / 'bin/remotecfg.sh').read_text()
            script = script.replace('/vendor/bin/remotecfg ', 'stub ').replace('/vendor/bin/log ', 'logstub ')
            for one, two in ((0, 0), (5, 0), (0, 7), (2, 3)):
                mock = ('stub() { case "$2" in */remote.tab1) return %d;; */remote.tab2) return %d;; '
                        '*) return 125;; esac; }\nlogstub() { echo "$3"; return 1; }\n' % (one, two))
                run = subprocess.run(['bash', '-s'], input=mock + script, capture_output=True, text=True)
                self.assertEqual(run.stdout.strip(), f'tab1={one} tab2={two}', run.stderr)
                self.assertEqual(run.returncode == 0, one == two == 0)

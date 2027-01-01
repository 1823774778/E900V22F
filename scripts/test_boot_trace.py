"""Offline tests only: no adb, firmware writes, mounted filesystems or user logs."""

import json
import subprocess
import unittest
import shutil

from boot_trace import summarize
from fh8188.remote import ir_loader


class TraceTests(unittest.TestCase):
    def test_missing_is_not_failure(self):
        self.assertEqual(summarize(['no serial output'])['events'], {})
        result = summarize(['E900Boot: Requested HOME app.halotv.launcher/app.orchard.tv.MainActivity'])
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

    def test_distinguish_update_readback_from_a_later_reset_prompt(self):
        result = summarize(['--update_package=@/cache/recovery/block.map',
                            'ui_print Writing and checking system',
                            'Update verified. User data was not formatted.',
                            'FATAL EXCEPTION IN SYSTEM PROCESS: SENSITIVE',
                            '--prompt_and_wipe_data --reason=RescueParty'])
        self.assertEqual(set(result['events']), {'ota_block_map', 'ota_write_system', 'ota_readback_complete',
                                                 'system_server_crash', 'reset_prompt', 'rescue_party'})
        self.assertNotIn('SENSITIVE', json.dumps(result))
        self.assertEqual(result['events']['reset_prompt']['first'], 5)
        self.assertEqual(set(summarize(['--wipe_data --reason=fs_mgr_mount_all'])['events']),
                         {'wipe_requested', 'fs_mgr_recovery'})
        self.assertEqual(set(summarize(['--prompt_and_wipe_data --reason=init_user0_failed'])['events']),
                         {'reset_prompt', 'data_policy_error'})

    @unittest.skipUnless(shutil.which('bash'), 'requires a host shell')
    def test_loader_runs_all_three_tables_even_if_one_fails(self):
        original = '#!/vendor/bin/sh\n' + ''.join(
            f'remotecfg -t /vendor/etc/remote.tab{n} -c /vendor/etc/remote.cfg\n' for n in (1, 2, 3))
        script = ir_loader(original.encode()).decode().replace('/vendor/bin/remotecfg ', 'stub ').replace('/vendor/bin/log ', 'logstub ')
        for one, two, three in ((0, 0, 0), (5, 0, 0), (0, 7, 0), (2, 3, 1), (0, 0, 1)):
            mock = ('stub() { case "$2" in */remote.tab1) return %d;; */remote.tab2) return %d;; '
                    '*/remote.tab3) return %d;; *) return 125;; esac; }\nlogstub() { echo "$3"; return 1; }\n' % (one, two, three))
            run = subprocess.run(['bash', '-s'], input=(mock + script).encode(), capture_output=True)
            line = run.stdout.decode().strip()
            self.assertEqual(line, f'tab1={one} tab2={two} tab3={three}', run.stderr)
            self.assertEqual(run.returncode == 0, one == two == three == 0)
            self.assertEqual(len(summarize(['E900IR: ' + line])['events']), 3)

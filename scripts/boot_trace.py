#!/usr/bin/env python3
"""Summarize ONE saved boot log locally. Never connect to a device or emit input text."""

import argparse
import json
import re
from pathlib import Path


# Emit only fixed event names and line numbers, not paths, command lines, app names,
# identifiers or log fragments. A match is a clue, not proof that a stage passed.
MARKERS = {
    'bl2_ddr': r'\bBL2 (?:Built|Version)|\bDDR[234]? (?:init|training|check|test)',
    'u_boot': r'\bU-Boot \d{4}\.',
    'dtb': r'\b(?:Multi dtb tool|Find match dtb|Loading Device Tree|Machine model:)',
    'kernel': r'\bLinux version \d+\.|Booting Linux on physical CPU',
    'mount_error': r'(?:failed to mount|cannot mount|mount_all failed|EXT4-fs error|VFS: Cannot open root)',
    'ota_block_map': r'--update_package=@/cache/recovery/block\.map\b',
    'ota_write_vendor': r'\bWriting and checking vendor\b',
    'ota_write_system': r'\bWriting and checking system\b',
    'ota_readback_complete': r'\bUpdate verified\. User data was not formatted\.',
    'ota_stopped': r'\bUpdate stopped:',
    'reset_prompt': r'--prompt_and_wipe_data\b',
    'wipe_requested': r'--wipe_data\b',
    'rescue_party': r'--reason=RescueParty\b|\bRescueParty\b.*\bFACTORY_RESET\b',
    'data_policy_error': r'--reason=(?:init_user0_failed|set_policy_failed|enablefilecrypto_failed)\b',
    'fs_mgr_recovery': r'--reason=fs_mgr_mount_all\b',
    'data_mount_error': r'(?:failed to mount|cannot mount).*(?:/dev/block/data|/data)\b',
    'system_server_crash': r'FATAL EXCEPTION IN SYSTEM PROCESS|system_server.*(?:died|fatal signal)',
    'kernel_panic': r'Kernel panic - not syncing',
    'surfaceflinger': r"starting service ['\"]surfaceflinger['\"]|SurfaceFlinger\s*:\s*SurfaceFlinger is starting",
    'bootanim_start': r"starting service ['\"]bootanim['\"]|init\.svc\.bootanim=running",
    'system_server': r'SystemServer\s*:\s*(?:Entered the Android system server|StartBootstrapServices|StartServices)|Start proc .*system_server',
    'locked_boot': r'E900Boot\b.*\bLOCKED_BOOT_COMPLETED\b',
    'boot_completed': r'E900Boot\b.*\bBOOT_COMPLETED\b|\bsys\.boot_completed=1\b',
    'home_request': r'E900Boot\b.*(?:Requested HOME|home_request\s+ok)\b',
    'home_request_failed': r'E900Boot\b.*(?:Unavailable HOME|home_request\s+failed)\b',
    'home_created': r'E900Boot\b.*\bhome_created\b',
    'home_first_draw': r'E900Boot\b.*\bhome_first_draw\b',
    'home_first_key': r'E900Boot\b.*\bhome_first_key\b',
    'remote_key': r'E900Boot\b.*\bremote_key\b',
    'suite_crash': r'AndroidRuntime\b.*Process: com\.e900v22f\.suite(?:,|$)',
}
PATTERNS = [(name, re.compile(pattern, re.I)) for name, pattern in MARKERS.items()]
IR = re.compile(r'\bE900IR\b.*\btab1=(\d{1,3}) tab2=(\d{1,3})(?: tab3=(\d{1,3}))?\b')


def summarize(lines):
    events = {}

    def record(key, number):
        item = events.setdefault(key, {'first': number, 'last': number, 'count': 0})
        item['last'] = number
        item['count'] += 1

    for number, line in enumerate(lines, 1):
        for name, pattern in PATTERNS:
            if pattern.search(line):
                record(name, number)
        match = IR.search(line)
        if match:
            for table, code in enumerate(match.groups(), 1):
                if code is None:
                    continue
                record(f'ir_tab{table}_' + ('zero' if int(code) == 0 else 'nonzero'), number)
    return {'format': 'e900v22f.boot-log/v1', 'events': events,
            'scope': 'Matched log lines only. Missing markers are inconclusive. Draw is not HDMI output; IR exits are not key events.'}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('log', type=Path, help='UTF-8 serial or logcat capture')
    with parser.parse_args().log.open(encoding='utf-8-sig', errors='replace') as source:
        print(json.dumps(summarize(source), indent=2))

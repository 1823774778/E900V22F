#!/usr/bin/env python3
"""Check the unmounted build images; only preen the pinned inode padding defect."""

import os
from pathlib import Path
import re
import subprocess


def padding_only(image, output):
    # Match the entire C-locale report, not just a substring of one finding.
    lines = [line for line in output.splitlines() if line]
    return (
        len(lines) == 9
        and re.fullmatch(r'e2fsck [0-9.]+ \([0-9A-Za-z-]+\)', lines[0]) is not None
        and lines[1:8] == [
            'Pass 1: Checking inodes, blocks, and sizes',
            'Pass 2: Checking directory structure',
            'Pass 3: Checking directory connectivity',
            'Pass 4: Checking reference counts',
            'Pass 5: Checking group summary information',
            'Padding at end of inode bitmap is not set. Fix? no',
            f'{image}: ********** WARNING: Filesystem still has errors **********',
        ]
        and re.fullmatch(re.escape(str(image)) +
                         r': \d+/\d+ files \(\d+\.\d+% non-contiguous\), \d+/\d+ blocks', lines[8]) is not None
    )


def check_image(image, report):
    if image.is_symlink() or not image.is_file():
        raise ValueError(f'Expected a regular build image: {image}')

    def run(flags):
        result = subprocess.run(
            ['e2fsck', flags, str(image)], env={**os.environ, 'LC_ALL': 'C'},
            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
        )
        log = f'e2fsck {flags} {image} (exit {result.returncode})\n{result.stdout}'
        print(log, end='')
        report.write(log)
        return result

    first = run('-fn')
    if first.returncode == 0:
        return True
    if first.returncode != 4 or not padding_only(image, first.stdout):
        return False
    # Preen only this known case on the generated raw file. Exit 1 means
    # corrections were made. Never package an image without a clean recheck.
    return run('-fp').returncode in (0, 1) and run('-fn').returncode == 0


if __name__ == '__main__':
    failed = False
    for part in ('system', 'vendor'):
        image = Path(f'work/stock/{part}.raw')
        with Path(f'work/e2fsck-{part}.txt').open('w') as report:
            if not check_image(image, report):
                print(f'::error title=e2fsck-{part}::Unexpected ext4 findings; see work/e2fsck-{part}.txt')
                failed = True
    raise SystemExit(int(failed))

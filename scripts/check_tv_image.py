"""Unsigned rehearsal on a disposable runner. Never upload the resulting image."""
import os
from pathlib import Path
import sys
from types import SimpleNamespace

from build_8188 import DEFAULT_BUILD, assemble, check_tv_apps

htv = Path('work/HTV-unsigned.apk')
tools = Path(os.environ['ANDROID_HOME']) / 'build-tools/34.0.0'
check_tv_apps(tools, htv, signed=False)
if '--apps-only' not in sys.argv:
    work = Path('work/rehearsal')
    output = work / 'dist'
    output.mkdir(parents=True)
    args = SimpleNamespace(base=Path('work/base.img'), build=DEFAULT_BUILD, htv=htv,
                           suite=Path('app/build/outputs/apk/release/app-release-unsigned.apk'),
                           halotv=Path('work/halotv/HaloTV.apk'))
    assemble(args, work, output)

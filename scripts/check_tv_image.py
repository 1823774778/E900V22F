"""Unsigned rehearsal on a disposable runner. Never upload the resulting image."""
from pathlib import Path
from types import SimpleNamespace
from shutil import copyfile
from build_8188 import assemble

work = Path('work/rehearsal')
work.mkdir()
output = work / 'dist'
output.mkdir()
for module, name in [('live','SkyLive'),('files','WhiteFiles')]:
    copyfile(f'{module}/build/outputs/apk/debug/{module}-debug.apk',work.parent/(name+'.apk'))
args = SimpleNamespace(base=Path('work/base.img'), build=28,
                       suite=Path('app/build/outputs/apk/release/app-release-unsigned.apk'),
                       halotv=Path('work/halotv/HaloTV.apk'))
assemble(args, work, output)

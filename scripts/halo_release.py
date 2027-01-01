"""Resolve official Standard assets without running any code from the release."""
import json
import os
from pathlib import Path
import re
import zipfile
import sys

from release import LICENSES


def resolve(release):
    match = re.fullmatch(r'v(\d+(?:\.\d+){1,3})-halo', release['tag_name'])
    if not match or release['prerelease'] or release['draft']:
        raise ValueError('unexpected stable HaloTV tag')
    version = match[1]
    values = {'HALO_VERSION': version}
    for suffix, key in [('standard.apk', 'HALO_SHA256'), ('source.zip', 'HALO_SOURCE')]:
        name = f'HaloTV-{version}-{suffix}'
        asset, = [item for item in release['assets'] if item['name'] == name]
        digest = asset['digest']
        if not digest or not re.fullmatch('sha256:[0-9a-f]{64}', digest):
            raise ValueError('missing GitHub asset digest for ' + name)
        values[key] = digest[7:]
    return values


def extract_licenses(directory):
    with zipfile.ZipFile(directory/'source.zip') as source:
        roots = [path[:-len('LICENSE-HaloTV.md')] for path in source.namelist()
                 if path == 'LICENSE-HaloTV.md' or re.fullmatch(r'HaloTV-[^/]+/LICENSE-HaloTV.md', path)]
        root, = roots
        for name in LICENSES:
            entry = source.getinfo(root + name)
            if not 0 < entry.file_size <= 2 * 1024 * 1024:
                raise ValueError('invalid license: ' + name)
            (directory/name).write_bytes(source.read(entry))
        layout = source.read(root + 'app/src/main/java/app/orchard/tv/apps/LayoutStore.kt')
        for token in (b'getSharedPreferences("layout"', b'putString("folders"', b'putString("order"', b'"folder:"'):
            if token not in layout:
                raise ValueError('HaloTV layout schema changed')


if __name__ == '__main__':
    if sys.argv[1:] == ['licenses']:
        extract_licenses(Path('work/halotv'))
        sys.exit(0)
    values = resolve(json.loads(Path('work/halo-release.json').read_text()))
    with open(os.environ['GITHUB_ENV'], 'a') as env:
        for name, value in values.items():
            print(f'{name}={value}', file=env)
    with open(os.environ['GITHUB_OUTPUT'], 'a') as output:
        print('key=' + '-'.join(values.values()), file=output)

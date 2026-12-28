"""Build the same Java sources for the box and the API 28 x86 TV emulator, offline."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
AARS = {
    'jna-5.13.0.aar': '3a03daf5a7212201c3a9b44f734dfc9babb3addcb5cbfa639f9f535e887925c0',
    'vosk-android-0.3.47.aar': 'e3b82bb877753569f5e5f007807e4bc6165c34ba04e772d1df93552af0d27ffa',
}


def run(*cmd):
    subprocess.run(list(map(str, cmd)), check=True)


def main():
    os.chdir(ROOT)
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--android-jar', type=Path, default=Path('work/tools/android/android-34/android.jar'))
    p.add_argument('--tools', type=Path, default=Path('work/tools/android/android-14'))
    p.add_argument('--deps', type=Path, default=Path('work/build14/sdk'))
    p.add_argument('--out', type=Path, default=Path('work/build14'))
    p.add_argument('--abi', choices=['both', 'armeabi-v7a', 'x86'], default='both')
    p.add_argument('--build', type=int)
    p.add_argument('--key', type=Path, help='Suite private PKCS#8 DER file, required for box builds')
    args = p.parse_args()
    if args.abi != 'x86' and not args.key:
        p.error('--key is required for ARM releases')
    if args.build is not None and not 14 <= args.build <= 2100000000:
        p.error('invalid build number')
    args.out.mkdir(parents=True, exist_ok=True)
    src = Path('app/src/main')
    sdk = args.android_jar
    tools = args.tools
    ext = '.exe' if os.name == 'nt' else ''
    gradle = Path('app/build.gradle').read_text(encoding='utf8')
    def value(key):
        return re.search(r'\b' + key + r"\s+'?([\w.]+)", gradle).group(1)
    version = value('versionName')
    code = re.search(r"versionCode\s*=.*\?:\s*'(\d+)'", gradle).group(1)
    if args.build is not None:
        code = str(args.build)
    abis = ['armeabi-v7a', 'x86'] if args.abi == 'both' else [args.abi]
    with tempfile.TemporaryDirectory(dir=args.out) as folder:
        tmp = Path(folder)
        jars, libs = [], {abi: {} for abi in abis}
        for name, digest in AARS.items():
            dep = args.deps / name
            if hashlib.sha256(dep.read_bytes()).hexdigest() != digest:
                raise ValueError(f'AAR checksum mismatch: {dep}')
            with zipfile.ZipFile(dep) as aar:
                jar = tmp / (dep.stem + '.jar')
                jar.write_bytes(aar.read('classes.jar'))
                jars.append(jar)
                for abi in abis:
                    for item in aar.namelist():
                        if item.startswith(f'jni/{abi}/') and item.endswith('.so'):
                            libs[abi]['lib/' + item[4:]] = aar.read(item)
        manifest = tmp / 'AndroidManifest.xml'
        text = (src / manifest.name).read_text(encoding='utf8')
        manifest.write_text(text.replace('<manifest ', '<manifest package="' + value('applicationId') + '" ', 1), encoding='utf8')
        gen, classes, dex = (tmp / d for d in ['gen', 'classes', 'dex'])
        for d in [gen, classes, dex]:
            d.mkdir()
        run(tools / ('aapt2' + ext), 'compile', '--dir', src / 'res', '-o', tmp / 'res.zip')
        run(tools / ('aapt2' + ext), 'link', '-I', sdk, '--manifest', manifest, '--java', gen,
            '--min-sdk-version', value('minSdk'), '--target-sdk-version', value('targetSdk'),
            '--version-code', code, '--version-name', version, '-A', src / 'assets',
            '-o', tmp / 'base.apk', tmp / 'res.zip')
        java = sorted((src / 'java').rglob('*.java')) + sorted(gen.rglob('*.java'))
        run('javac', '--release', '8', '-encoding', 'UTF-8', '-classpath', os.pathsep.join(map(str, [sdk] + jars)),
            '-d', classes, *java)
        run('jar', 'cf', tmp / 'app.jar', '-C', classes, '.')
        run('java', '-cp', tools / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--lib', sdk,
            '--min-api', value('minSdk'), '--output', dex, tmp / 'app.jar', *jars)
        signer = tools / 'lib/apksigner.jar'
        for abi in abis:
            if not {f'lib/{abi}/libjnidispatch.so', f'lib/{abi}/libvosk.so'}.issubset(libs[abi]):
                raise ValueError(f'Missing native dependencies for {abi}')
            unsigned = tmp / 'unsigned.apk'
            # Rebuild the central directory and local headers together, then align the final entries.
            with zipfile.ZipFile(unsigned, 'w', compression=zipfile.ZIP_DEFLATED) as apk:
                with zipfile.ZipFile(tmp / 'base.apk') as base:
                    for entry in base.infolist():
                        apk.writestr(entry.filename, base.read(entry), compress_type=entry.compress_type)
                for path in sorted(dex.glob('*.dex')):
                    apk.writestr(path.name, path.read_bytes())
                for path, content in sorted(libs[abi].items()):
                    apk.writestr(path, content)
            run(tools / ('zipalign' + ext), '-f', '4', unsigned, tmp / 'aligned.apk')
            suffix = 'signed' if abi == 'armeabi-v7a' else 'emulator-x86'
            target = args.out / f'E900V22FSuite-{version}-{suffix}.apk'
            key, cert = (args.key, 'signing/suite.x509.pem') if abi == 'armeabi-v7a' else (
                'signing/testkey.pk8', 'signing/testkey.x509.pem')
            run('java', '-jar', signer, 'sign', '--key', key, '--cert', cert,
                '--v4-signing-enabled', 'false', '--out', target, tmp / 'aligned.apk')
            run('java', '-jar', signer, 'verify', '--print-certs', '--min-sdk-version', value('minSdk'), target)
            run(tools / ('zipalign' + ext), '-c', '4', target)
            print(hashlib.sha256(target.read_bytes()).hexdigest(), target)


if __name__ == '__main__':
    main()

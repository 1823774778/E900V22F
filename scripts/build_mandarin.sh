#!/usr/bin/env bash
# Run in the unprivileged build step before any signing keys are available.
set -euo pipefail
root="$PWD"
manifest=native/mandarin/Cargo.toml
export CARGO_TARGET_DIR="$root/work/mandarin-target"
export E900_SPEAKER="$root/work/remote-assets/speech/suqing.gguf"
notices=work/remote-assets/licenses/mandarin
mkdir -p "$notices" "$(dirname "$E900_SPEAKER")"
hf=https://huggingface.co/kevinzhow/mili-tts/resolve/596e90ab899b7580457d4fe7470b99a877ceb7f0
curl -fsSL --proto '=https' --proto-redir '=https' --retry 4 "$hf/mili-tts-zh/mili-tts-zh-suqing-q4_1.gguf" -o "$E900_SPEAKER"
echo "c6bb940ca0c409737e5ca47c06d633f72885dd107376e86d76daf6fef5ee25c3  $E900_SPEAKER" | sha256sum -c -
export CARGO_NET_GIT_FETCH_WITH_CLI=true
cargo test --locked --release --manifest-path "$manifest"
ndk=$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
build_speaker() {
  local abi=$1 target=$2 compiler=$3
  local out="work/remote-libs/$abi/libe900speech.so"
  mkdir -p "work/remote-libs/$abi"
  rustup target add "$target"
  echo "Building $target"
  cargo build --release --locked --manifest-path "$manifest" --target "$target"
  "$tools/${compiler}28-clang" -std=c11 -Os -Wall -Wextra -Werror -fPIC -shared native/mandarin/jni.c \
    "$CARGO_TARGET_DIR/$target/release/libe900_mandarin.a" -o "$out" -ldl -lm -llog -landroid \
    -Wl,--exclude-libs,ALL,--no-undefined,-z,relro,-z,now,-soname,libe900speech.so
  "$tools/llvm-strip" --strip-unneeded "$out"
  "$tools/llvm-readelf" --dyn-syms --wide "$out" | grep -F 'Java_com_e900v22f_suite_Mandarin_render'
  stat -c '%n %s' "$out"
}
build_speaker armeabi-v7a armv7-linux-androideabi armv7a-linux-androideabi
if [[ "$1" == preview ]]; then build_speaker x86 i686-linux-android i686-linux-android; fi
cargo metadata --locked --format-version 1 --manifest-path "$manifest" > work/mandarin.json
python3 - <<'PY'
import json, shutil
from pathlib import Path
dest = Path('work/remote-assets/licenses/mandarin')
for package in json.loads(Path('work/mandarin.json').read_text())['packages']:
    path = Path(package['manifest_path']).parent
    if package['name'] == 'zh_frontend':
        path = path.parent
    if package['name'] in ('chibi-core','chibi-tts'):
        path = path.parents[2]
    for file in path.iterdir():
        if file.is_file() and file.name.startswith(('NOTICE', 'LICENSE', 'COPYING')):
            shutil.copyfile(file, dest/(package['name']+'-'+file.name))
assert (dest/'zh_frontend-NOTICE').is_file() and (dest/'chibi-tts-LICENSE').is_file()
PY
for doc in LICENSE NOTICE; do
  curl -fsSL --proto '=https' --proto-redir '=https' --retry 4 "$hf/$doc" -o "$notices/suqing-$doc"
done
curl -fsSL --retry 4 https://raw.githubusercontent.com/mozillazg/pinyin-data/5294a278fbb187bd8fe966b7e83151e0416f22b3/LICENSE -o "$notices/pinyin-data-LICENSE"
curl -fsSL --retry 4 https://raw.githubusercontent.com/mozillazg/phrase-pinyin-data/99b9fa87503f6598c94dd7c083c170b71675410b/LICENSE -o "$notices/phrase-pinyin-data-LICENSE"

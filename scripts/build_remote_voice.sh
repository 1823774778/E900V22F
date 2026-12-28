#!/usr/bin/env bash
# Compile only the fixed, reviewed G.722.1 receiver sources. No signing inputs.
set -euo pipefail
root=$(pwd)
source_dir=native/remote-voice
manifest="$source_dir/Cargo.toml"
export CARGO_TARGET_DIR="$root/work/remote-target"
ndk=$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
test -x "$tools/llvm-readelf"
rustc --version
cargo test --locked --manifest-path "$manifest" --workspace
build_receiver() {
  local abi=$1 target=$2 compiler=$3
  local output="work/remote-libs/$abi/libe900voice.so"
  mkdir -p "work/remote-libs/$abi"
  rustup target add "$target"
  cargo build --release --locked --manifest-path "$manifest" --target "$target" -p e900-remote-voice
  "$tools/${compiler}28-clang" -std=c11 -Os -Wall -Wextra -Werror -fPIC -shared "$source_dir/jni.c" \
    "$CARGO_TARGET_DIR/$target/release/libe900_remote_voice.a" -o "$output" -ldl -lm -llog -landroid \
    -Wl,--exclude-libs,ALL,--no-undefined,-z,relro,-z,now,-soname,libe900voice.so
  "$tools/llvm-strip" --strip-unneeded "$output"
  "$tools/llvm-readelf" --dyn-syms --wide "$output" | grep -F 'Java_com_e900v22f_suite_RemoteDecoder_decode'
  "$tools/llvm-readelf" -d "$output" | grep NEEDED
}
build_receiver armeabi-v7a armv7-linux-androideabi armv7a-linux-androideabi
if [[ "$1" == preview ]]; then build_receiver x86 i686-linux-android i686-linux-android; fi
mkdir -p work/remote-assets/licenses/remote-voice
cp -R "$source_dir"/. work/remote-assets/licenses/remote-voice/
cp scripts/build_remote_voice.sh work/remote-assets/licenses/remote-voice/

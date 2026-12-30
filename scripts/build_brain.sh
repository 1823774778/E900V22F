#!/usr/bin/env bash
set -euo pipefail
src="$PWD/work/llama"
rev=3bcd40b3c593d14261fb2abfabad3c0fb5b9e318
mkdir -p "$src" work/remote-assets/licenses
git init -q "$src"
git -C "$src" fetch -q --depth=1 https://github.com/ggml-org/llama.cpp.git "$rev"
git -C "$src" checkout -q --detach "$rev"
cp "$src/LICENSE" work/remote-assets/licenses/llama.cpp.txt
ndk=$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
build() {
  local abi="$1" out="work/brain-$1"
  cmake -S native/brain -B "$out" -G Ninja -DLLAMA_SRC="$src" \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=MinSizeRel -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF \
    -DGGML_OPENMP=OFF -DGGML_AVX=OFF -DGGML_AVX2=OFF -DGGML_FMA=OFF -DGGML_F16C=OFF \
    -DLLAMA_BUILD_COMMON=OFF -DGGML_CCACHE=OFF
  cmake --build "$out" --target e900brain -j 4
  mkdir -p "work/remote-libs/$abi"
  cp "$out/libe900brain.so" "work/remote-libs/$abi/"
  echo "::notice title=Engine::$abi $(stat -c %s "$out/libe900brain.so") bytes"
}
build armeabi-v7a
if [[ "$1" == preview ]]; then
  build x86
  bash scripts/fetch_brain.sh
fi

#!/usr/bin/env bash
set -euo pipefail
mkdir -p work/brain
cd work/brain
base=https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67
file=qwen2.5-0.5b-instruct-q4_0.gguf
for asset in LICENSE README.md "$file"; do
  curl --proto '=https' --proto-redir '=https' -fsSL --retry 4 "$base/$asset" -o "$asset"
done
echo "7671c0c304e6ce5a7fc577bcb12aba01e2c155cc2efd29b2213c95b18edaf6ed  $file" | sha256sum -c -
grep -F 'Apache License' LICENSE

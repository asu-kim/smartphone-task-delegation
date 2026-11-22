#!/bin/bash
# Pinned public inference binaries and weights. All transient files stay in this research checkout.
set -euo pipefail
cd "$(dirname "$0")/.."
dir=.local/office/models
mkdir -p "$dir"
fetch() {
    local url=$1 name=$2 digest=$3
    if [[ -f "$dir/$name" ]] && echo "$digest  $dir/$name" | shasum -a 256 -c -; then return; fi
    curl --fail --location --retry 2 --silent --show-error "$url" -o "$dir/$name.part"
    echo "$digest  $dir/$name.part" | shasum -a 256 -c -
    mv "$dir/$name.part" "$dir/$name"
}
release=https://github.com/ggml-org/llama.cpp/releases/download/b12617
for platform in android macos; do
    digest=757bb19034788f56d1a79c066ba21f20b315c2844a47b89039b298fcf8591b92
    if [[ $platform == macos ]]; then digest=3919e1c20a5ba27e8c534775d9766cbe43e49423ea6cdf41b52a30524784e4ff; fi
    archive=llama-b12617-bin-$platform-arm64.tar.gz
    fetch "$release/$archive" "$archive" "$digest"
    mkdir -p "$dir/$platform"
    tar -xzf "$dir/$archive" -C "$dir/$platform" --strip-components=1
done
fetch 'https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF/resolve/7be6f65f1db715fe5dc5a4634c0d459b4eed42ec/SmolLM2-360M-Instruct-Q4_K_M.gguf' smollm2.gguf 2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2
fetch 'https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf' qwen.gguf 74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db

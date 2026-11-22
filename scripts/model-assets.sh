#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
base=https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/1110a243fdf4706b3f48f1d95db1a4f5529b4d41
mkdir -p .local/model
for file in onnx/model_qint8_arm64.onnx vocab.txt; do
    name=${file##*/}
    if [[ ! -s ".local/model/$name" ]]; then
        curl --fail --location --retry 2 "$base/$file" -o ".local/model/$name.part"
        mv ".local/model/$name.part" ".local/model/$name"
    fi
done
(cd .local/model && shasum -a 256 -c - <<'SUMS'
4278337fd0ff3c68bfb6291042cad8ab363e1d9fbc43dcb499fe91c871902474  model_qint8_arm64.onnx
07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3  vocab.txt
SUMS
)

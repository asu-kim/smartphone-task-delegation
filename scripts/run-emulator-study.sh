#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
out="${1:-.local/runs/$(date -u +%Y%m%dT%H%M%SZ)}"
mkdir -p "$(dirname "$out")"
mkdir "$out"  # Keep every completed or interrupted capture.
python3 scripts/host.py
cp .local/upstream-example.json "$out/host-example.json"
cp .local/calendar.graph "$out/configuration.json"
./scripts/model-assets.sh
./scripts/build.sh assembleDebug assembleBenchmark :assistant:assembleBenchmarkAndroidTest testDebugUnitTest
python3 scripts/device.py benchmark
python3 scripts/capture.py "$out"
python3 scripts/verify-run.py "$out"
python3 scripts/compare.py "$out/observations.jsonl" "$out"
python3 -c 'from pathlib import Path; import sys; sys.path.insert(0,"scripts"); from manifest import manifest; manifest(Path(sys.argv[1]))' "$out"
python3 scripts/device.py debug
python3 scripts/demo-check.py
cp .local/demo-check.json "$out/demo.json"
echo "Run and table saved in $out"

#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ ${1:-} != --auth-ready ]]; then
    paired=0
    if [[ ${1:-} == --paired ]]; then paired=1; shift; fi
    out="${1:-.local/office/runs/$(date -u +%Y%m%dT%H%M%SZ)}"
    if [[ -e "$out" ]]; then echo "Choose a new output directory." >&2; exit 1; fi
    # Gradle bundles the common client from the pinned baseline source checkout.
    env -u OFFICE_STUDY python3 scripts/prepare-client.py
    exec env OFFICE_STUDY=1 python3 scripts/host.py --run bash scripts/run-office-study.sh --auth-ready "$out" "$paired"
fi
out=$2
paired=$3
bash scripts/office-models.sh
env -u OFFICE_STUDY ./scripts/build.sh assembleDebug testDebugUnitTest assembleBenchmark :assistant:assembleBenchmarkAndroidTest
env OFFICE_STUDY=1 python3 scripts/device.py benchmark
restore_protected() { env OFFICE_STUDY=1 python3 scripts/device.py debug; }
trap restore_protected EXIT
if [[ $paired == 1 ]]; then
    env OFFICE_STUDY=1 python3 scripts/office_capture.py "$out" --paired
    restore_protected
    trap - EXIT
    env OFFICE_STUDY=1 python3 scripts/paired_protected.py "$out/protected"
    python3 scripts/paired_results.py "$out" "$out/results"
else
    env OFFICE_STUDY=1 python3 scripts/office_capture.py "$out"
    python3 scripts/office_results.py "$out" "$out/results"
fi
echo "Office capture and derived tables saved in $out"

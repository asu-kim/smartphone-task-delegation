#!/bin/bash
# Run the office study and the paired policy study on a USB phone (Galaxy S23),
# verify that both regenerate from their raw traces, then archive them under evidence/.
set -euo pipefail
cd "$(dirname "$0")/.."
die() { echo "error: $*" >&2; exit 1; }

: "${RESEARCH_USB_SERIAL:?export RESEARCH_USB_SERIAL from 'adb devices -l' first}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
adb="$ANDROID_HOME/platform-tools/adb"
[[ $("$adb" -s "$RESEARCH_USB_SERIAL" get-state 2>/dev/null) == device ]] || die "phone $RESEARCH_USB_SERIAL is not an authorized USB device"
api=$("$adb" -s "$RESEARCH_USB_SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')
model=$("$adb" -s "$RESEARCH_USB_SERIAL" shell getprop ro.product.model | tr -d '\r')
echo "Device: $model, API $api"

# Manifests record source digests, so measure only committed code.
[[ -z $(git status --porcelain) ]] || die "commit or stash your changes first (git status is not clean)"

stamp=$(date -u +%Y%m%dT%H%M%SZ)
office_name="office-s23-api$api"; paired_name="paired-s23-api$api"
for name in "$office_name" "$paired_name"; do
    [[ ! -e "evidence/$name" ]] || die "evidence/$name already exists; move it aside first"
done
office=".local/office/runs/$office_name-$stamp"
paired=".local/office/runs/$paired_name-$stamp"

echo "== 1/2 office study (Table 2, Figure 3, timing) -> $office"
./scripts/run-office-study.sh "$office"
echo "== 2/2 paired policy study (Table 1, restart, protected) -> $paired"
./scripts/run-office-study.sh --paired "$paired"

echo "== verifying derived tables against raw traces"
check=$(mktemp -d)
python3 scripts/office_results.py "$office" "$check/office" >/dev/null
diff -ru "$office/results" "$check/office" || die "office tables do not regenerate"
python3 scripts/paired_results.py "$paired" "$check/paired" >/dev/null
diff -ru "$paired/results" "$check/paired" || die "paired tables do not regenerate"
[[ ! -s "$paired/protected/errors.jsonl" ]] || die "protected cases logged errors: $paired/protected/errors.jsonl"

cp -R "$office" "evidence/$office_name"
cp -R "$paired" "evidence/$paired_name"
echo
echo "Saved evidence/$office_name and evidence/$paired_name"
cat "evidence/$paired_name/results/comparison.csv"
cat "evidence/$office_name/results/outcomes.csv"

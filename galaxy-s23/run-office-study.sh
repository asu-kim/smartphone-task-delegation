#!/bin/bash
set -euo pipefail
: "${RESEARCH_USB_SERIAL:?Set RESEARCH_USB_SERIAL to the S23 serial from adb devices -l}"
cd "$(dirname "$0")/.."
exec ./scripts/run-office-study.sh "$@"

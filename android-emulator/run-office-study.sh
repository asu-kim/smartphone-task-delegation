#!/bin/bash
set -euo pipefail
unset RESEARCH_USB_SERIAL
cd "$(dirname "$0")/.."
exec ./scripts/run-office-study.sh "$@"

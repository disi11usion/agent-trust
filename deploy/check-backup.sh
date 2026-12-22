#!/usr/bin/env bash
# Only the guarded local Podman stack may be stopped for this round trip.
set -euo pipefail
cd "$(dirname "$0")"
exec python3 -B check_backup.py

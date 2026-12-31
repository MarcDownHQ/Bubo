#!/usr/bin/env bash
set -euo pipefail
out=$(dirname "$(realpath "$0")")
exec "$out/kcov" --include-path="$out/desktop" "$out/blood" "$out/desktop/bridge" "$@"

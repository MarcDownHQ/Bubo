#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
nightglass/build.sh
(cd nightglass && .venv/bin/python -m unittest discover -s test -v)
nightglass/test/host.sh "${1:?Nightglass repository root required}"
test/network.sh 10.77.0.1 nightglass/.venv/bin/python nightglass/test/roundtrip.py

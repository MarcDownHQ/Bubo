#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
nightglass/build.sh
(cd nightglass && .venv/bin/python -m unittest discover -s test -v)
nightglass/test/host.sh "${1:?Nightglass repository root required}"
unshare -Urn sh -ec 'ip link set lo up; ip link add test0 type dummy; ip addr add 10.77.0.1/24 dev test0; ip link set test0 multicast on up; ip route add 224.0.0.0/4 dev test0; exec nightglass/.venv/bin/python nightglass/test/roundtrip.py'

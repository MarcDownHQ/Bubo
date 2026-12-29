#!/usr/bin/env bash
set -euo pipefail

out=$PWD/build/coverage
rm -rf "$out"
mkdir -p "$out/scripts/shell"
kcov --include-path="$PWD/build.sh" "$out/scripts/shell" ./build.sh

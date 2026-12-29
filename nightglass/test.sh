#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
nightglass/build.sh
cargo test --locked --manifest-path nightglass/companion/Cargo.toml --target-dir nightglass/companion/target
nightglass/test/host.sh "${1:?Nightglass repository root required}"
test/network.sh 10.77.0.1 "$(command -v node)" nightglass/test/roundtrip.cjs

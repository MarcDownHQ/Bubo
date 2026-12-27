#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
test -x ../dist/bubo-bridge || { echo "Run the main build first." >&2; exit 1; }
uv sync --frozen --python 3.13
cargo build --manifest-path plugin/Cargo.toml --release --locked --target wasm32-wasip2 --target-dir plugin/target
install -m 644 plugin/target/wasm32-wasip2/release/bubo.wasm ../dist/
install -m 755 bubo-nightglass ../dist/

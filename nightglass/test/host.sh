#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
windows=$(realpath "${1:?Nightglass repository root required}/windows")
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
cp "$windows/Cargo.lock" "$scratch"
cp nightglass/test/host.rs "$scratch/main.rs"
cat > "$scratch/Cargo.toml" <<TOML
[package]
name = "test-nightglass-host"
version = "0.1.0"
edition = "2024"
[[bin]]
name = "test-nightglass-host"
path = "main.rs"
[dependencies]
nightglass-core = { path = "$windows/core" }
nightglass-plugin-host = { path = "$windows/plugin-host" }
tokio = { version = "1", features = ["macros", "rt-multi-thread"] }
TOML
target="${CARGO_TARGET_DIR:-$windows/target}"
cargo build --manifest-path "$scratch/Cargo.toml" --target-dir "$target"
install -D -m 755 "$target/debug/test-nightglass-host" nightglass/target/test-nightglass-host

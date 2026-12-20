#!/bin/sh
set -eu
here=$(pwd)
dir=${1:?Pass an empty build directory}
mkdir -p "$dir"
test -z "$(ls -A "$dir")" || { echo "Use an empty directory" >&2; exit 1; }
cd "$dir"
fetch_source() {
  git init -q "$1"
  git -C "$1" fetch -q --depth 1 "https://gitlab.futo.org/fcast/$2.git" "$3"
  git -C "$1" checkout -q --detach FETCH_HEAD
}
fetch_source gst-plugins-rs gst-plugins-rs a35f7d35ecd37a0627983c9235e8417457805618
fetch_source rtc webrtcbin2 827eed7e10188e59e19ce894ab9fe2199cea0a66
cp "$here/fcast_probe.rs" rtc/fcast-webrtc/tests/
cd rtc
sed -i "s/8e0028eac7cd49dbb9355015f999bf582cb6cf38/17ef3a67f949f71b686968496365269bdeff449f/" Cargo.toml
cp "$here/receiver.lock" Cargo.lock
CARGO_PROFILE_DEV_DEBUG=0 cargo test --locked -j4 -p fcast-webrtc --test fcast_probe --no-run
find "$PWD/target/debug/deps" -name 'fcast_probe-*' -executable -type f

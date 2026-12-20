#!/bin/sh
set -eu
here=$(pwd)
dir=${1:?Pass an empty build directory}
mkdir -p "$dir"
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
CARGO_PROFILE_DEV_DEBUG=0 cargo test -j4 -p fcast-webrtc --test fcast_probe --no-run
find "$PWD/target/debug/deps" -name 'fcast_probe-*' -executable -type f

#!/bin/sh
set -eu
cd "$(dirname "$0")"
stage=$(mktemp -d "$PWD/.build-XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
(cd desktop && blood check && blood lint && blood test && blood build --release -o "$stage/bubo-bridge")
node test/bridge.cjs "$stage/bubo-bridge"
(cd extension && pnpm install --frozen-lockfile && pnpm check && pnpm build)
pack=$stage/extension
cp -R extension/.output/chrome-mv3 "$pack"
find "$pack" -exec touch -d '2020-01-01 00:00:00 UTC' {} +
(cd "$pack" && find . -type f | LC_ALL=C sort | TZ=UTC zip -qX ../bubo-extension.zip -@)
(cd android && ./gradlew --no-daemon -q :core:testDebugUnitTest :player:testDebugUnitTest :phone:testDebugUnitTest :tv:testDebugUnitTest :tv:assembleRelease :phone:assembleRelease)
cp android/tv/build/outputs/apk/release/tv-release.apk "$stage/bubo-tv.apk"
cp android/phone/build/outputs/apk/release/phone-release.apk "$stage/bubo-phone.apk"
cargo build --manifest-path nightglass/plugin/Cargo.toml --release --locked --target wasm32-wasip2 --target-dir nightglass/plugin/target
cp nightglass/plugin/target/wasm32-wasip2/release/bubo.wasm "$stage/bubo.wasm"
(cd "$stage" && sha256sum bubo* > SHA256SUMS)
mkdir -p dist
mv "$stage"/bubo* "$stage/SHA256SUMS" dist/
(cd dist && sha256sum -c SHA256SUMS)

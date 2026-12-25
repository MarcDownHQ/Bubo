#!/bin/sh
# Builds everything into dist/. Needs JDK 21, the Android SDK (platform 36), Go 1.27.5 and zip.
set -eu
cd "$(dirname "$0")"
rm -rf dist
mkdir -p dist
(cd android && ./gradlew --no-daemon -q :core:testDebugUnitTest :tv:testDebugUnitTest :tv:assembleRelease :phone:assembleRelease)
cp android/tv/build/outputs/apk/release/tv-release.apk dist/element-cast-tv.apk
cp android/phone/build/outputs/apk/release/phone-release.apk dist/element-cast-phone.apk
(cd desktop && go vet ./... && go test ./... &&
  CGO_ENABLED=0 go build -trimpath -buildvcs=false -ldflags '-s -w -X main.version=1.0.0' -o ../dist/element-cast-bridge .)
pack=$(mktemp -d)
trap 'rm -rf "$pack"' EXIT
cp extension/*.* "$pack"
find "$pack" -exec touch -d '2020-01-01 00:00:00 UTC' {} +
zip=$PWD/dist/element-cast-extension.zip
(cd "$pack" && find . -type f | LC_ALL=C sort | TZ=UTC zip -qX "$zip" -@)
(cd dist && sha256sum element-cast-* > SHA256SUMS && cat SHA256SUMS)

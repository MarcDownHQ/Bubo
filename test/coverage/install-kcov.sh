#!/usr/bin/env bash
set -euo pipefail

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cd "$work"
curl --fail --silent --show-error --location --retry 3 \
    https://codeload.github.com/SimonKagstrom/kcov/tar.gz/refs/tags/v43 -o source.tar.gz
echo '4cbba86af11f72de0c7514e09d59c7927ed25df7cebdad087f6d3623213b95bf  source.tar.gz' | sha256sum -c -
tar -xzf source.tar.gz
cmake -S kcov-43 -B build -DCMAKE_BUILD_TYPE=Release
cmake --build build --parallel 2 --target kcov
install -Dm755 build/src/kcov "$HOME/.local/bin/kcov"

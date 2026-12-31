#!/usr/bin/env bash
set -euo pipefail

revision=c296d5edb0fdda3bc1dc436db39282b9f4a5af37
if [[ -z ${NIGHTGLASS_ROOT:-} ]]; then
    NIGHTGLASS_ROOT=$(mktemp -d)
    trap 'rm -rf "$NIGHTGLASS_ROOT"' EXIT
    git init -q "$NIGHTGLASS_ROOT"
    git -C "$NIGHTGLASS_ROOT" fetch --quiet --depth=1 https://github.com/MarcDownHQ/nightglass.git "$revision"
    git -C "$NIGHTGLASS_ROOT" checkout -q --detach "$revision"
fi
[[ $(git -C "$NIGHTGLASS_ROOT" rev-parse HEAD) == "$revision" ]] || {
    echo "Expected Nightglass $revision" >&2
    exit 1
}
export CARGO_PROFILE_DEV_DEBUG=0
"$1" "$NIGHTGLASS_ROOT"

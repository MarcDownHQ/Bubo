#!/usr/bin/env bash
set -euo pipefail
unset RUSTUP_TOOLCHAIN
out=$PWD/build/coverage
host=$(rustc -vV | awk '/^host:/ {print $2}')
llvm=$(rustc --print sysroot)/lib/rustlib/$host/bin

instrument() {
    LLVM_PROFILE_FILE="$out/build-scripts/%m.profraw" RUSTFLAGS='-C instrument-coverage' \
        cargo "$@" --locked --manifest-path "nightglass/$component/Cargo.toml" \
        --target-dir "build/$component-coverage" --message-format=json > "$dir/cargo.jsonl"
    node -e '
        const records = require("node:fs").readFileSync(0, "utf8").trim().split("\n").map(JSON.parse);
        const binaries = records.filter(r => r.executable);
        if (binaries.length !== 1) throw Error("Expected one Rust binary");
        console.log(binaries[0].executable);
    ' < "$dir/cargo.jsonl"
}

for component in plugin companion; do
    dir=$out/$component
    mkdir -p "$dir"
    profile=$dir/%m-%p.profraw
    objects=()
    if [[ $component == companion ]]; then
        binary=$(instrument build --bin bubo-nightglass)
        install -m 755 "$binary" "$dir/bubo-nightglass"
        ln -s "$PWD/dist/bubo-bridge" "$dir/bubo-bridge"
        test/network.sh 10.77.0.1 env LLVM_PROFILE_FILE="$profile" \
            "$(command -v node)" nightglass/test/roundtrip.cjs "$dir/bubo-nightglass"
        objects=(-object "$binary")
        tests=$(instrument test --no-run --bin bubo-nightglass)
    else
        tests=$(instrument test --no-run --lib)
    fi
    LLVM_PROFILE_FILE="$profile" "$tests"
    "$llvm/llvm-profdata" merge -sparse "$dir"/*.profraw -o "$dir/data.profdata"
    "$llvm/llvm-cov" export "$tests" "${objects[@]}" -summary-only \
        -instr-profile="$dir/data.profdata" "nightglass/$component/src" > "$out/$component.json"
done

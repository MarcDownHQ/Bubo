#!/usr/bin/env bash
set -euo pipefail
unset RUSTUP_TOOLCHAIN
out=$PWD/build/coverage
mkdir -p "$out/desktop"

rm -f android/build/coverage/android.xml
android/gradlew -p android --no-daemon -q --no-configuration-cache -PbuboCoverage buboCoverage coverageTools
cp android/build/coverage/android.xml "$out"
bash test/coverage/scripts.sh

pnpm --dir extension install --frozen-lockfile
pnpm --dir extension exec vitest run --config test/vitest.config.ts --coverage

for source in desktop/native/*.c; do
    gcc -O0 -fPIC --coverage -c "$source" -o "$out/desktop/$(basename "$source" .c).o"
done
cp desktop/*.blood "$out/desktop"
(
    cd "$out/desktop"
    ar rcs libbubocov.a ./*.o
    cp "$(gcc -print-file-name=libgcov.a)" libbubogcov.a
    sed -i '/c_sources:/d;s/libs: \[/libs: ["bubocov", "bubogcov", /' package.blood
    LIBRARY_PATH=$PWD blood build --dev --symbols -o bridge
)
ln -s "$(command -v kcov)" "$out/kcov"
install -m 755 test/coverage/bridge.sh "$out/covered"
GCOV_EXIT_AT_ERROR=1 node test/bridge.cjs "$out/covered"
node test/discovery.cjs "$out/covered"
for notes in "$out"/desktop/*.gcno; do
    profile=${notes%.gcno}.gcda
    if [[ ! -s $profile ]]; then
        echo "Missing or empty native coverage profile: $profile" >&2
        exit 1
    fi
done
gcc -Wall -Wextra -Werror --coverage test/coverage/native.c "$out"/desktop/*.o \
    -Wl,--wrap=bind,--wrap=flock,--wrap=pthread_create -pthread -lssl -lcrypto -ljson-c -lresolv -o "$out/failures"
mkdir "$out/sandbox"
(cd "$out/sandbox" && ../failures)
gcov --json-format --stdout "$out"/desktop/*.gcno > "$out/native.jsonl"

bash test/coverage/rust.sh

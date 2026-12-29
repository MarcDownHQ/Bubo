#!/usr/bin/env bash
set -euo pipefail

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/bin" "$tmp/jre/sh"
printf '%s\n' '#!/bin/sh' 'printf "%s\\n" "$@"' > "$tmp/jre/sh/java"
printf '%s\n' '#!/bin/sh' 'echo CYGWIN' > "$tmp/bin/uname"
cat > "$tmp/bin/cygpath" <<'EOF'
#!/bin/bash
echo "${!#}"
EOF
chmod +x "$tmp/jre/sh/java" "$tmp/bin/"*
wrapper=$(realpath android/gradlew)
kcov_dir=$PWD/build/coverage/scripts/shell/android
run() {
    kcov --include-path="$wrapper" "$kcov_dir" "$wrapper" "$@"
}
if JAVA_HOME="$tmp/missing" run --version > "$tmp/log" 2>&1; then
    exit 1
fi
grep -q 'JAVA_HOME is set to an invalid directory' "$tmp/log"
JAVA_HOME="$tmp" PATH="$tmp/bin:$PATH" run --offline "$tmp" 'two words' > "$tmp/log"
printf '%s\n' --offline "$tmp" 'two words' > "$tmp/expected"
grep -A2 '^--offline$' "$tmp/log" | diff -u "$tmp/expected" -

ln -s "$tmp/jre/sh/java" "$tmp/bin/java"
ln -s "$wrapper" "$tmp/real"
ln -s real "$tmp/gradlew"
env -u JAVA_HOME PATH="$tmp/bin:$PATH" kcov --include-path="$wrapper" "$kcov_dir" "$tmp/gradlew" --version > "$tmp/log"
grep -Fx "$PWD/android/gradle/wrapper/gradle-wrapper.jar" "$tmp/log"

kcov_bin=$(command -v kcov)
for tool in bash env ls; do
    ln -s "$(command -v "$tool")" "$tmp/bin/$tool"
done
printf '%s\n' '#!/bin/sh' 'echo Darwin' > "$tmp/bin/uname"
if env -u JAVA_HOME PATH="$tmp/bin" "$kcov_bin" --include-path="$wrapper" "$kcov_dir" "$wrapper" > "$tmp/log" 2>&1; then
    exit 1
fi
grep -q 'xargs is not available' "$tmp/log"
rm "$tmp/bin/java"
printf '%s\n' '#!/bin/sh' 'echo NONSTOP' > "$tmp/bin/uname"
if env -u JAVA_HOME PATH="$tmp/bin" "$kcov_bin" --include-path="$wrapper" "$kcov_dir" "$wrapper" > "$tmp/log" 2>&1; then
    exit 1
fi
grep -q "no 'java' command could be found" "$tmp/log"

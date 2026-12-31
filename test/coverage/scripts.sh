#!/usr/bin/env bash
set -euo pipefail

scripts=$PWD/build/coverage/scripts
agent="-javaagent:$scripts/agent.jar=destfile=$scripts/gradle.exec,classdumpdir=$scripts/classes,includes=build_*:settings_*,inclnolocationclasses=true"
trace() {
    kcov --include-path="$PWD/$1" "$scripts/shell/$(dirname "$1")" "$@"
}
trace android/gradlew --no-daemon -p android --no-configuration-cache -q \
    "-Dorg.gradle.jvmargs=-Xmx1300m $agent" :phone:assembleRelease :tv:assembleRelease --dry-run
java -cp "$(< "$scripts/classpath")" test/coverage/Scripts.java "$scripts" > "$scripts/gradle.txt"

bash test/coverage/wrapper.sh
trace nightglass/build.sh
trace nightglass/bubo-nightglass --help > "$scripts/usage"
grep -q 'usage:' "$scripts/usage"

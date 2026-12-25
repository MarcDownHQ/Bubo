#!/bin/sh
# subject.sh PACKAGE LABEL OUT.apk: builds the tone-playing app used to check app sharing
set -eu
root=$(cd "$(dirname "$0")/../lab/native/subject/src/main" && pwd)
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
tools=$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)
platform=$(ls -d "$sdk"/platforms/android-* | sort -V | tail -1)/android.jar
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
sed "s/<manifest /<manifest package=\"$1\" android:versionCode=\"1\" /; s/Element Lab Subject/$2/" "$root/AndroidManifest.xml" > "$work/AndroidManifest.xml"
javac -nowarn --release 17 -cp "$platform" -d "$work/classes" "$root/java/lab/Subject.java"
"$tools/d8" --min-api 29 --lib "$platform" --output "$work" "$work/classes/lab/"*.class
"$tools/aapt2" link -o "$work/app.apk" -I "$platform" --manifest "$work/AndroidManifest.xml" --min-sdk-version 29 --target-sdk-version 35
(cd "$work" && zip -q app.apk classes.dex)
"$tools/zipalign" -f 4 "$work/app.apk" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out "$3" "$work/aligned.apk"

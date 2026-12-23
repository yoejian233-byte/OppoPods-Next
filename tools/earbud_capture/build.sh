#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-/opt/androidsdk}
api="$sdk/platforms/android-37.2/android.jar"
bt="$sdk/build-tools/37.0.0"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/dex"
javac -source 11 -target 11 -classpath "$api" -d "$work/classes" Capture.java
"$bt/d8" --min-api 35 --lib "$api" --output "$work/dex" "$work"/classes/moe/chenxy/oppopods/capture/*.class
"$bt/aapt2" link -I "$api" --manifest AndroidManifest.xml -o "$work/raw.apk"
jar uf "$work/raw.apk" -C "$work/dex" classes.dex
"$bt/zipalign" 4 "$work/raw.apk" "$work/aligned.apk"
"$bt/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out "$work/test.apk" "$work/aligned.apk"
"$bt/apksigner" verify "$work/test.apk"
cp "$work/test.apk" "${1:?output apk path}"

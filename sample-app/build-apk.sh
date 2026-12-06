#!/usr/bin/env bash
set -euo pipefail

sample_dir="$(cd "$(dirname "$0")" && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
tools="$sdk/build-tools/35.0.0"
platform="$sdk/platforms/android-35/android.jar"
keystore="${RUST_ANDROID_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

mkdir -p "$work/classes" "$work/dex"
javac --release 8 -classpath "$platform" -d "$work/classes" "$sample_dir/MainActivity.java"
"$tools/d8" --min-api 23 --lib "$platform" --output "$work/dex" \
    "$work/classes/com/github/shehans/rustandroid/sample/MainActivity.class"
"$tools/aapt2" link -I "$platform" --manifest "$sample_dir/AndroidManifest.xml" -o "$work/unsigned.apk"
zip -q -j "$work/unsigned.apk" "$work/dex/classes.dex"
"$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"

if [[ ! -f "$keystore" ]]; then
    mkdir -p "$(dirname "$keystore")"
    keytool -genkeypair -keystore "$keystore" -storepass android -keypass android \
        -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" \
        -keyalg RSA -keysize 2048 -validity 10000
fi
"$tools/apksigner" sign --ks "$keystore" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey --out "$work/sample.apk" "$work/aligned.apk"
"$tools/apksigner" verify "$work/sample.apk"
cp "$work/sample.apk" "$sample_dir/../src/main/resources/android/sample.apk"

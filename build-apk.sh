#!/usr/bin/env bash
# Standalone Linux build with Android SDK 35, JDK 17 or 21, and zip.
set -euo pipefail
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}
tools="$sdk/build-tools/35.0.0"
android="$sdk/platforms/android-35/android.jar"
out="$(pwd)/build/$(date +%s)-$$"
mkdir -p "$out"/{gen,classes,dex}
src=app/src/main
"$tools/aapt2" compile --dir "$src/res" -o "$out/res.zip"
sed 's/<manifest /<manifest package="dev.contakex" /' "$src/AndroidManifest.xml" > "$out/AndroidManifest.xml"
"$tools/aapt2" link -I "$android" --manifest "$out/AndroidManifest.xml" --min-sdk-version 30 \
    --target-sdk-version 35 --version-code 10 --version-name 0.10.0 \
    --java "$out/gen" -o "$out/app.apk" "$out/res.zip"
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$android" \
    -classpath "$tools/core-lambda-stubs.jar" -d "$out/classes" \
    $(find "$src/java" "$out/gen" -name '*.java')
jar cf "$out/classes.jar" -C "$out/classes" .
"$tools/d8" --release --min-api 30 --lib "$android" --output "$out/dex" "$out/classes.jar"
(cd "$out/dex" && zip -q -0 "$out/app.apk" classes*.dex)
"$tools/zipalign" -f 4 "$out/app.apk" "$out/aligned.apk"
key=${KEYSTORE:-$HOME/.android/debug.keystore}
if [[ ! -f "$key" && -z ${KEYSTORE:-} ]]; then
    mkdir -p "$(dirname "$key")"
    keytool -genkeypair -keystore "$key" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug'
fi
if [[ -z ${KEYSTORE:-} ]]; then export STOREPASS=android; fi
"$tools/apksigner" sign --ks "$key" --ks-pass env:STOREPASS --out build/ConTakeX.apk "$out/aligned.apk"
"$tools/apksigner" verify --verbose --print-certs build/ConTakeX.apk

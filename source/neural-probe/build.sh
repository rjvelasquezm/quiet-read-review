#!/usr/bin/env bash
# Run from quiet-read-recovered with the exact verified publisher inputs in voice-artifacts/ and toolchain/.
# Builds an isolated test APK, never the production reader. A new disposable signing key is intentionally used.
set -euo pipefail
bt="$(realpath toolchain/android-37.0)"
androidjar="$(realpath toolchain/platform/android-37.0/android.jar)"
build="$(realpath neural-probe/build)"
mkdir -p "$build/dex" "$build/stage/lib/arm64-v8a" "$build/classes"
java -m jdk.compiler/com.sun.tools.javac.Main -source 17 -target 17 -cp "$androidjar:voice-artifacts/sherpa-classes.jar:voice-artifacts/kotlin-stdlib.jar" -d "$build/classes" neural-probe/src/com/quietpixel/neurallab/*.java
rm -f "$build/appclasses.jar" "$build/dex/"classes*.dex "$build/stage/"classes*.dex
(cd "$build/classes" && zip -q -r "$build/appclasses.jar" .)
"$bt/d8" --min-api 33 --lib "$androidjar" --output "$build/dex" "$build/appclasses.jar" voice-artifacts/sherpa-classes.jar voice-artifacts/kotlin-stdlib.jar
apk="$(find voice-artifacts -maxdepth 1 -name 'sherpa-onnx-2.0.4-arm64-v8a-eng-tts-engine-*.apk' -print -quit)"
unzip -q -o "$apk" 'assets/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/*' -d "$build/stage"
unzip -p voice-artifacts/sherpa-onnx-2.0.4.aar jni/arm64-v8a/libonnxruntime.so > "$build/stage/lib/arm64-v8a/libonnxruntime.so"
unzip -p voice-artifacts/sherpa-onnx-2.0.4.aar jni/arm64-v8a/libsherpa-onnx-jni.so > "$build/stage/lib/arm64-v8a/libsherpa-onnx-jni.so"
"$bt/aapt" package -f -M neural-probe/AndroidManifest.xml -I "$androidjar" -A "$build/stage/assets" -S neural-probe/res -0 onnx -0 bin -F "$build/base.apk"
cp "$build/dex/"classes*.dex "$build/stage/"
(cd "$build/stage" && zip -q -0 "$build/base.apk" classes*.dex lib/arm64-v8a/*.so)
"$bt/zipalign" -f -P 16 4 "$build/base.apk" "$build/aligned.apk"
if [ ! -f "$build/lab.jks" ]; then keytool -genkeypair -keystore "$build/lab.jks" -storepass android -keypass android -alias lab -dname "CN=Quiet Neural Lab" -keyalg RSA -keysize 2048 -validity 3650 >/dev/null 2>&1; fi
"$bt/apksigner" sign --ks "$build/lab.jks" --ks-pass pass:android --key-pass pass:android --out "$build/Quiet-Neural-Lab-0.1.apk" "$build/aligned.apk"
"$bt/apksigner" verify --verbose "$build/Quiet-Neural-Lab-0.1.apk"
"$bt/zipalign" -c -P 16 4 "$build/Quiet-Neural-Lab-0.1.apk"
"$bt/aapt" dump permissions "$build/Quiet-Neural-Lab-0.1.apk"
"$bt/aapt" dump badging "$build/Quiet-Neural-Lab-0.1.apk" | grep -E '^package:|^sdkVersion:|^targetSdkVersion:|^application-label:|^launchable-activity:|^native-code:'
sha256sum "$build/Quiet-Neural-Lab-0.1.apk"

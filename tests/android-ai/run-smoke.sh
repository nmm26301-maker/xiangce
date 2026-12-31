#!/usr/bin/env bash
set -euo pipefail
sdk="${ANDROID_HOME:?}"
bt="$sdk/build-tools/35.0.0"; jar="$sdk/platforms/android-35/android.jar"
temp=$(mktemp -d);trap 'rm -rf "$temp"' EXIT
mkdir "$temp/classes" "$temp/dex"
unzip -p upscale-sdk/dist/FlipYear-Upscale-SDK-1.21.0.aar classes.jar > "$temp/sdk.jar"
javac --release 8 -cp "$jar:$temp/sdk.jar" -d "$temp/classes" tests/android-ai/AiSmoke.java
jar cf "$temp/test.jar" -C "$temp/classes" .
"$bt/d8" --min-api 26 --lib "$jar" --classpath "$temp/sdk.jar" --output "$temp/dex" "$temp/test.jar"
"$bt/aapt2" link -A tests/android-ai/fixtures -I "$jar" --manifest tests/android-ai/AndroidManifest.xml -o "$temp/test-unsigned.apk"
(cd "$temp/dex" && zip -q "$temp/test-unsigned.apk" classes.dex)
"$bt/zipalign" -f 4 "$temp/test-unsigned.apk" "$temp/test-aligned.apk"
"$bt/apksigner" sign --ks signing/flipyear-debug.jks --ks-pass pass:android --ks-key-alias androiddebugkey --out "$temp/test.apk" "$temp/test-aligned.apk"
adb install -r FlipYear-v2.20.0.apk
adb install -r "$temp/test.apk"
adb shell am instrument -w -r com.flipyear.album.tests/.AiSmoke | tee "$temp/result"
adb logcat -d -s FlipYearAiSmoke:I || true
grep -q AI_SMOKE_PASS "$temp/result"
grep -q 'INSTRUMENTATION_CODE: -1' "$temp/result"

adb pull /sdcard/Android/data/com.flipyear.album/files/FlipYear-v2.20.0-retouch.png FlipYear-v2.20.0-retouch.png
adb pull /sdcard/Android/data/com.flipyear.album/files/hd.png hd.png
adb pull /sdcard/Android/data/com.flipyear.album/files/strong.png strong.png
adb pull /sdcard/Android/data/com.flipyear.album/files/FlipYear-v2.20.0-zoom.png FlipYear-v2.20.0-zoom.png

adb pull /sdcard/Android/data/com.flipyear.album/files/ai-chart.png ai-chart.png

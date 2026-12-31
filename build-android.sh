#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?请设置 ANDROID_HOME 指向 Android SDK}"
build_tools="${ANDROID_BUILD_TOOLS:-$ANDROID_HOME/build-tools/35.0.0}"
android_jar="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-35/android.jar}"
upscale_aar="${UPSCALE_AAR:-upscale-sdk/library/build/outputs/aar/library-release.aar}"
[[ -f "$upscale_aar" ]] || { echo '请先编译独立 AI SDK AAR。' >&2; exit 1; }
ort_aar="${ORT_AAR:-build/dependencies/onnxruntime-android-1.22.0.aar}"
[[ -f "$ort_aar" ]] || { mkdir -p "$(dirname "$ort_aar")"; curl -fL --retry 3 --max-time 180 -o "$ort_aar.part" https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.aar; mv "$ort_aar.part" "$ort_aar"; }
echo "04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2  $ort_aar" | sha256sum -c -
rm -rf build/ort build/classes build/dex build/compiled build/generated build/upscale build/apk-native build/apk-assets
mkdir -p build/classes build/dex build/compiled build/generated build/upscale build/apk-native/lib build/apk-assets signing
unzip -q "$upscale_aar" -d build/upscale
test -f build/upscale/classes.jar
mkdir -p build/ort
unzip -q "$ort_aar" -d build/ort
for abi in arm64-v8a armeabi-v7a x86_64; do
    mkdir -p "build/apk-native/lib/$abi"
    cp build/ort/jni/"$abi"/*.so "build/apk-native/lib/$abi/"
done
python3 scripts/fetch-photo-tone-models.py
cp -a app/src/main/assets/. build/apk-assets/
cp -a build/upscale/assets/. build/apk-assets/
cp -a build/upscale/jni/. build/apk-native/lib/
"$build_tools/aapt2" compile --dir app/src/main/res -o build/compiled
"$build_tools/aapt2" link -o build/resources.apk -I "$android_jar" --manifest app/src/main/AndroidManifest.xml -A build/apk-assets -0 param -0 bin --java build/generated --auto-add-overlay build/compiled/*.flat
javac_flags=(--release 8)
# Some minimal JDK distributions omit ct.sym; CI still uses --release 8.
if [[ "${JAVA8_COMPAT_FALLBACK:-0}" == 1 ]]; then javac_flags=(-source 8 -target 8); fi
java com.sun.tools.javac.Main "${javac_flags[@]}" -cp "$android_jar:build/upscale/classes.jar:build/ort/classes.jar" -d build/classes build/generated/com/flipyear/album/R.java app/src/main/java/com/flipyear/album/*.java
java sun.tools.jar.Main cf build/classes.jar -C build/classes .
"$build_tools/d8" --min-api 26 --lib "$android_jar" --output build/dex build/classes.jar build/upscale/classes.jar build/ort/classes.jar
cp build/resources.apk build/unsigned.apk
(cd build/dex && zip -q -u ../unsigned.apk classes*.dex)
(cd build/apk-native && zip -q -0 -r ../unsigned.apk lib)
"$build_tools/zipalign" -P 16 -f 4 build/unsigned.apk build/aligned.apk
key=signing/flipyear-debug.jks
[[ -f "$key" ]] || { echo '缺少旧版覆盖安装签名文件。' >&2; exit 1; }
version=$(python3 -c 'import xml.etree.ElementTree as E; print(E.parse("app/src/main/AndroidManifest.xml").getroot().get("{http://schemas.android.com/apk/res/android}versionName"))')
apk="FlipYear-v${version}.apk"
signed="build/$apk"
"$build_tools/apksigner" sign --ks "$key" --ks-pass pass:android --ks-key-alias androiddebugkey --out "$signed" build/aligned.apk
"$build_tools/apksigner" verify --verbose --print-certs "$signed" | tee build/apk-signature.txt
grep -Fxq 'Signer #1 certificate SHA-256 digest: bc1f2cbc5fbfd8a72b23d7517135eb507f89c45b861ba0da2410b060a75e4ab7' build/apk-signature.txt || {
    echo '签名与旧版覆盖安装证书不匹配。' >&2
    exit 1
}
"$build_tools/aapt2" dump badging "$signed" | awk '/^package:/{print}' > build/apk-version.txt
python3 scripts/verify-release.py build/apk-version.txt
mv "$signed" "$apk"
sha256sum "$apk" > build/SHA256SUMS

#!/bin/bash
# Nagham build script. Needs: JDK17+ at $JAVA_HOME, Android SDK with platforms;android-34 + build-tools;34.0.0
set -e
BT=${BT:-/tmp/sdkroot/build-tools/34.0.0}
ANDROID_JAR=${ANDROID_JAR:-/tmp/sdkroot/platforms/android-34/android.jar}
export PATH=$JAVA_HOME/bin:$BT:$PATH
cd "$(dirname "$0")"
rm -rf build gen && mkdir -p build gen build/classes build/dex
aapt2 compile --dir res -o build/compiled.zip
aapt2 link -o build/nagham-unsigned.apk --manifest AndroidManifest.xml -I "$ANDROID_JAR" --java gen build/compiled.zip
javac -encoding UTF-8 -classpath "$ANDROID_JAR:$(ls libs/*.jar 2>/dev/null | tr '\n' ':')" -d build/classes $(find gen src -name '*.java')
d8 --min-api 26 --lib "$ANDROID_JAR" --output build/dex $(find build/classes -name '*.class') libs/*.jar
cp build/nagham-unsigned.apk build/nagham-dex.apk
cd build/dex && zip -q ../nagham-dex.apk classes*.dex && cd ../..
zipalign -f 4 build/nagham-dex.apk build/nagham-aligned.apk
# sign with YOUR key (same key = in-place update over an installed copy)
apksigner sign --ks "${KS_FILE:-nagham.keystore}" --ks-pass "env:KS_PASS" \
  --key-pass "env:KS_PASS" ${KS_ALIAS:+--ks-key-alias "$KS_ALIAS"} \
  --out build/nagham-signed.apk build/nagham-aligned.apk
apksigner verify build/nagham-signed.apk && echo OK: build/nagham-signed.apk

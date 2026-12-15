#!/bin/bash
set -e
# Signing: put the key at ./tuner.keystore and set KS_PASS (not stored in git)
: "${KS_PASS:?Set KS_PASS to the keystore password}"
cd "$(dirname "$0")"
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf build && mkdir -p build/gen build/classes
aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -I $AJ -F build/res.apk
javac -source 8 -target 8 -bootclasspath $AJ -encoding UTF-8 -Xlint:-options \
  -d build/classes $(find src build/gen -name '*.java')
dalvik-exchange --dex --output=build/classes.dex build/classes
cp build/res.apk build/unsigned.apk
(cd build && zip -q unsigned.apk classes.dex)
zipalign -f 4 build/unsigned.apk build/aligned.apk
[ -f tuner.keystore ] || keytool -genkeypair -keystore tuner.keystore -alias tuner -keyalg RSA -keysize 2048 \
  -validity 10000 -storepass "$KS_PASS" -keypass "$KS_PASS" -dname "CN=Tuner" 2>/dev/null
apksigner sign --ks tuner.keystore --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --out build/Tuner.apk build/aligned.apk
apksigner verify -v build/Tuner.apk | head -4
ls -la build/Tuner.apk

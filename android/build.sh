#!/usr/bin/env bash
# Builds build/ShieldRemote.apk with the Android SDK tools directly (no Gradle).
# Needs a JDK 17 and the SDK (build-tools 34.0.0, platform 28) under %LOCALAPPDATA%\Android.
# KEY and KEY_PASS come from signing.local (see signing.local.example). DEBUG=1 makes a build that can be looked into.
set -euo pipefail
cd "$(dirname "$0")"
A="$(cygpath -u "$LOCALAPPDATA")/Android"
JDK=$(ls -d "$A"/jdk-17* | head -1)
export JAVA_HOME="$(cygpath -w "$JDK")"
BT="$A/sdk/build-tools/34.0.0"
JAR="$A/sdk/platforms/android-28/android.jar"
. ./signing.local 2>/dev/null || { echo "Missing signing.local (copy signing.local.example)"; exit 1; }

rm -rf build && mkdir -p build/classes build/dex build/gen
"$BT/aapt2.exe" compile --dir res -o build/res.zip
"$BT/aapt2.exe" link -o build/base.apk -I "$JAR" --manifest AndroidManifest.xml --java build/gen ${DEBUG:+--debug-mode} build/res.zip
"$JDK/bin/javac.exe" -encoding UTF-8 --release 8 -Xlint:-options -Xlint:-deprecation -cp "$JAR" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8.bat" --release --min-api 26 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && "$JDK/bin/jar.exe" uf ../base.apk classes.dex)
"$BT/zipalign.exe" -f 4 build/base.apk build/aligned.apk
[ -f "$KEY" ] || "$JDK/bin/keytool.exe" -genkeypair -keystore "$KEY" -alias remote -storepass "$KEY_PASS" -keypass "$KEY_PASS" \
    -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=Shield Remote"
"$BT/apksigner.bat" sign --ks "$KEY" --ks-pass "pass:$KEY_PASS" --out build/ShieldRemote.apk build/aligned.apk
echo "Built build/ShieldRemote.apk"

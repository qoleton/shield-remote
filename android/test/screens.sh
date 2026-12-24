#!/usr/bin/env bash
# bash android/test/screens.sh <python with androidtvremote2 and cryptography> <mvn> <folder for results>
# Run build.sh first. The first time, this downloads Robolectric into the results folder.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="$(cygpath -m "$3")"; D="$OUT/data"; SRC="$(cygpath -m "$PWD")"
JDK=$(ls -d "$(cygpath -u "$LOCALAPPDATA")"/Android/jdk-17* | head -1)
export JAVA_HOME="$(cygpath -w "$JDK")"
rm -rf "$D" "$OUT/classes"; mkdir -p "$D" "$OUT/classes/com/android/tools"
[ -f "$OUT/cp.txt" ] || "$2" -q -B -f test/screens/pom.xml "-Dmaven.repo.local=$OUT/m2" dependency:build-classpath "-Dmdep.outputFile=$OUT/cp.txt"
# Some parts come as .aar: Java needs the classes.jar inside.
CP=$(tr '\\' '/' < "$OUT/cp.txt" | tr ';' '\n' | while read -r f || [ -n "$f" ]; do
    case "$f" in *.aar) [ -f "${f%.aar}.classes.jar" ] || unzip -p "$f" classes.jar > "${f%.aar}.classes.jar"; echo "${f%.aar}.classes.jar";; *) echo "$f";; esac
done | tr '\n' ';')
printf 'android_merged_manifest=%s\nandroid_resource_apk=%s\nandroid_custom_package=dev.qoleton.shieldremote\n' "$SRC/AndroidManifest.xml" "$SRC/build/base.apk" > "$OUT/classes/com/android/tools/test_config.properties"
printf -- '-cp "%s;%s"\n' "$OUT/classes" "$CP" > "$OUT/args.txt"
"$JDK/bin/javac" -encoding UTF-8 -nowarn "@$OUT/args.txt" -d "$OUT/classes" $(find src build/gen -name '*.java') test/Check.java test/screens/ScreenTest.java
"$JDK/bin/java" "@$OUT/args.txt" dev.qoleton.shieldremote.Check "$D" cert
"$1" ../test/fake_shield.py "$D" & TV=$!
trap 'kill $TV 2>/dev/null' EXIT
"$JDK/bin/java" "-Duser.home=$OUT" "-Ddata=$D" "@$OUT/args.txt" org.junit.runner.JUnitCore dev.qoleton.shieldremote.ScreenTest

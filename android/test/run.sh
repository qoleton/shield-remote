#!/usr/bin/env bash
# bash android/test/run.sh <python with androidtvremote2 and cryptography> <empty folder for results>
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="$(cygpath -m "$2")"
JDK=$(ls -d "$(cygpath -u "$LOCALAPPDATA")"/Android/jdk-17* | head -1)
mkdir -p "$OUT/classes"
S=src/dev/qoleton/shieldremote
"$JDK/bin/javac" -encoding UTF-8 --release 8 -Xlint:-options -d "$OUT/classes" $S/Msg.java $S/Fields.java $S/Identity.java $S/Tv.java test/Check.java
"$JDK/bin/java" -cp "$OUT/classes" dev.qoleton.shieldremote.Check "$OUT/data" cert
"$1" ../test/fake_shield.py "$OUT/data" & TV=$!
trap 'kill $TV 2>/dev/null' EXIT
sleep 2
R=0; "$JDK/bin/java" -cp "$OUT/classes" dev.qoleton.shieldremote.Check "$OUT/data" run || R=$?
echo "--- what the TV received"; grep -v pong "$OUT/data/tv.log"
exit $R

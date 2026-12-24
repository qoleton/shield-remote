#!/bin/bash
# bash test/run.sh <python with androidtvremote2 and cryptography> <empty folder for results>
set -e
cd "$(dirname "$0")/.."
OUT="$(cygpath -m "$2")"; mkdir -p "$OUT"
MSYS_NO_PATHCONV=1 "$WINDIR/Microsoft.NET/Framework64/v4.0.30319/csc.exe" /nologo /target:exe "/out:$OUT/Check.exe" /main:ShieldRemote.Check \
  /r:System.dll /r:System.Core.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:System.Web.Extensions.dll /r:System.Security.dll 'src\*.cs' 'test\Check.cs'
"$OUT/Check.exe" "$OUT/data" cert
"$1" test/fake_shield.py "$OUT/data" & TV=$!
trap 'kill $TV 2>/dev/null' EXIT
sleep 2
R=0; "$OUT/Check.exe" "$OUT/data" run || R=$?
echo "--- what the TV received"; grep -v pong "$OUT/data/tv.log"; echo "pongs: $(grep -c pong "$OUT/data/tv.log")"
exit $R

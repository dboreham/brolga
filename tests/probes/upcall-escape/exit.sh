#!/bin/sh
# exit.sh WORKDIR: after run.sh, which builds the C library there.
set -u
here=$(cd "$(dirname "$0")" && pwd)
javac -d "$1" "$here/UpcallExitProbe.java"
for c in plain line swaps in-hook; do
    rm -f "$1/mark"
    timeout -s KILL 20 java --enable-native-access=ALL-UNNAMED -cp "$1" UpcallExitProbe $c "$1/libupcalls.so" "$1/mark" \
        >"$1/out" 2>"$1/err"
    echo "=== $c status=$?"
    echo "--- stdout"; cat "$1/out"
    echo "--- stderr"; head -8 "$1/err"
    echo "--- mark"; cat "$1/mark" 2>/dev/null; echo
done
for c in pstS-recurses soe; do
    timeout -s KILL 60 java -Xss1m --enable-native-access=ALL-UNNAMED -cp "$1" UpcallEscapeProbe $c "$1/libupcalls.so" >"$1/out" 2>"$1/err"
    echo "=== $c status=$?"; uniq -c "$1/out"; grep -c . "$1/err"; tail -3 "$1/err"
done

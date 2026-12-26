#!/bin/sh
# run.sh WORKDIR: builds the probe and runs each case on the JVM.
set -u
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$1"
cc -shared -fPIC -fomit-frame-pointer -pthread -o "$1/libupcalls.so" "$here/../../fixtures/native/upcalls.c" -lm
javac -d "$1" "$here/UpcallEscapeProbe.java"
for c in plain cause checked oom soe handlers thread virtual pst pst0-throws pst0-exit pstS-throws pstS-throws-odd \
    pstS-exit pstS-halt pstS-recurses pstS-nested pstS-silent tostring-throws tostring-exit message-throws \
    cause-throws err-replaced err-buffered err-throws err-closed err-null out-buffered; do
    timeout -s KILL 60 java -Xss1m --enable-native-access=ALL-UNNAMED -cp "$1" UpcallEscapeProbe $c "$1/libupcalls.so" \
        >"$1/out" 2>"$1/err"
    echo "=== $c status=$?"
    echo "--- stdout"; head -20 "$1/out"
    echo "--- stderr"; head -14 "$1/err"
done

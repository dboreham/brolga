#!/bin/sh
# Runs each probe on the JVM; the outputs go to reports/probes/.
cd "$(dirname "$0")/../../.." || exit 1
out=$PWD/reports/probes
mkdir -p "$out"
for p in tests/probes/rewrite/*Probe.java; do
    n=$(basename "$p" .java)
    timeout 120 java "$p" >"$out/$n.txt" 2>&1
    echo "$n exit $? lines $(wc -l <"$out/$n.txt")"
done

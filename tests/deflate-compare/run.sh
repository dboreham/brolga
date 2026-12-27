#!/usr/bin/env bash
# Compares the library's compression classes with the JDK's on one JVM.
#
# usage: tests/deflate-compare/run.sh WORKDIR MODE [ARGS...]   (README.md lists the modes)
#
# The classes in jstdlib/java/util/zip cannot share their package with the JDK's, so copies of
# them go into the package "ours". The engines in brolga.internal are compiled as they are.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/../.." && pwd)
work=$1
shift
mkdir -p "$work/ours" "$work/classes"
for name in Deflater Inflater ByteRange; do
    sed 's/^package java\.util\.zip;$/package ours; import java.util.zip.*;/' \
        "$repo/jstdlib/java/util/zip/$name.java" > "$work/ours/$name.java"
done
javac -nowarn -d "$work/classes" "$repo"/jstdlib/brolga/internal/Inflate*.java \
    "$repo"/jstdlib/brolga/internal/Deflate*.java "$work"/ours/*.java "$here"/*.java \
    "$repo"/tests/inflate-compare/Inputs.java
exec java ${DEFLATE_JAVA_OPTS:-} -cp "$work/classes" CompareDeflate "$@"

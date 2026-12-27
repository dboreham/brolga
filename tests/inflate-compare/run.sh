#!/usr/bin/env bash
# Compares the library's decompression classes with the JDK's on one JVM.
#
# usage: tests/inflate-compare/run.sh WORKDIR MODE [ARGS...]   (README.md lists the modes)
#
# The classes in jstdlib/java/util/zip cannot share their package with the JDK's, so copies of
# them go into the package "ours". The engine in brolga.internal is compiled as it is.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$here/../.." && pwd)
work=$1
shift
mkdir -p "$work/ours" "$work/classes"
for name in Inflater InflaterInputStream GZIPInputStream ByteRange; do
    sed 's/^package java\.util\.zip;$/package ours; import java.util.zip.*;/' \
        "$repo/jstdlib/java/util/zip/$name.java" > "$work/ours/$name.java"
done
javac -nowarn -d "$work/classes" "$repo"/jstdlib/brolga/internal/{Inflate*,Streams}.java "$work"/ours/*.java "$here"/*.java \
    "$repo"/tests/fixtures/packages/inflate/deflate/Bits.java
exec java ${INFLATE_JAVA_OPTS:-} -cp "$work/classes" Compare "$@"

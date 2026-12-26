#!/bin/sh
# Compiles this example to a native binary and runs it.
set -e
cd "$(dirname "$0")"
javac --release 21 -d classes WordCount.java
brolgac -cp classes --main WordCount -o wordcount
./wordcount sample.txt
./wordcount < sample.txt

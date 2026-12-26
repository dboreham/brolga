#!/bin/sh
# Compiles this example to a native binary and runs it.
set -e
cd "$(dirname "$0")"
javac --release 21 -d classes Inventory.java
brolgac -cp classes --main Inventory -o inventory
./inventory

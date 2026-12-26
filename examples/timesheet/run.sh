#!/bin/sh
# Compiles this example to a native binary and runs it.
set -e
cd "$(dirname "$0")"
javac --release 21 -d classes Timesheet.java
brolgac -cp classes --main Timesheet -o timesheet
./timesheet

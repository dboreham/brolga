#!/usr/bin/env bash
# build.sh BROLGAC JDK WORK: the server for every runtime and the load generator, in WORK.
# Needs Docker. NATIVE_IMAGE names a GraalVM Community Edition container with native-image, and
# ORACLE_NATIVE_IMAGE one of Oracle GraalVM.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
brolgac=$1 jdk=$2 work=$(mkdir -p "$3" && cd "$3" && pwd)
port=18081
go=golang:1.27.5-bookworm rust=rust:1.100-bookworm
box=(docker run --rm --cap-drop ALL --security-opt no-new-privileges --user "$(id -u):$(id -g)" -v "$work:/w" -w /w)

native_image() { # IMAGE OPTION...
    "${box[@]}" --network none --memory 12g "$1" --add-modules jdk.httpserver -cp classes "${@:2}" Shop
}

mkdir -p "$work/classes"
"$jdk/bin/javac" --release 25 -d "$work/classes" "$here/Shop.java"
rustc -O --edition 2021 "$here/load.rs" -o "$work/load"
"$brolgac" --no-project --main=Shop -o "$work/shop-brolgac" -cp "$work/classes"

# The same shop in Go and Rust, each with its default release build. The network is only there to
# fetch Rust's crates: what comes from outside is compiled without it.
mkdir -p "$work/rivals"
cp -r "$here/go" "$here/rust" "$work/rivals/"
"${box[@]}" --network none -w /w/rivals/go -e HOME=/tmp "$go" go build -o /w/shop-go .
crates=(-w /w/rivals/rust -e CARGO_HOME=/w/rivals/cargo "$rust")
"${box[@]}" "${crates[@]}" cargo fetch --locked
"${box[@]}" --network none "${crates[@]}" cargo build --release --locked --offline
cp "$work/rivals/rust/target/release/shop" "$work/shop-rust"
native_image "$NATIVE_IMAGE" -o shop-ni

# The profile comes from 30 seconds of the ramp's own requests. The server writes it when it is
# told to stop.
native_image "$ORACLE_NATIVE_IMAGE" --pgo-instrument -o shop-instrumented
rm -f "$work/shop.iprof"
"${box[@]}" -d --name shop-profile --network host --memory 2g ubuntu:24.04 \
    /w/shop-instrumented -XX:ProfilesDumpFile=/w/shop.iprof $port > /dev/null
until docker logs shop-profile 2>&1 | grep -q ready; do sleep 0.1; done
"$work/load" $port 4 128 10 1000,3000,5000 "$work/profile.load"
docker stop --time 60 shop-profile > /dev/null
[ -s "$work/shop.iprof" ] || { echo "the server wrote no profile" >&2; exit 1; }
native_image "$ORACLE_NATIVE_IMAGE" --pgo=shop.iprof -o shop-ni-pgo

# A profile turns on -O3, so the build without one asks for it. The two differ in the profile alone.
native_image "$ORACLE_NATIVE_IMAGE" -O3 -o shop-ni-oracle

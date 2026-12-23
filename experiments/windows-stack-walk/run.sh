#!/bin/sh
# Builds the generated object and the walker for Windows x64 with MinGW, and runs the result.
# Needs `x86_64-w64-mingw32-gcc` on PATH, the Rust target `x86_64-pc-windows-gnu`, and a way to
# run a Windows program (WSL interop, Wine, or Windows itself).
set -eu
cd "$(dirname "$0")"
target=x86_64-pc-windows-gnu
mkdir -p build
(cd gen && cargo run -q -- "$target" ../build/java.o) > build/gen.log
for profile in dev release; do
    (cd rt && RUSTFLAGS="-C force-frame-pointers=yes -C linker=x86_64-w64-mingw32-gcc -C link-arg=-Wl,--gc-sections,--print-gc-sections" \
        cargo build -q --target "$target" --profile "$profile") 2>&1 |
        grep -c "removing unused section.*java\.o" | sed "s/^/sections of java.o the linker dropped: /"
    dir=$([ "$profile" = dev ] && echo debug || echo release)
    echo "== $profile"
    "rt/target/$target/$dir/stack-walk-rt.exe"
done

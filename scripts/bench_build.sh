#!/usr/bin/env bash
# Builds the two benchmark binaries from a source tree, for timing with hyperfine.
#
# usage: scripts/bench_build.sh <tree> <out-dir> <corpus-cache>
#   tree          a brolgac source tree
#   out-dir       receives yaml.bin (snakeyaml-engine's YamlLoop) and abl.bin (BenchAblation)
#   corpus-cache  the folder scripts/guards/corpus_fetch.py fills, holding snakeyaml-engine
# The YAML program's classes come from this script's own repository, so every tree builds the same
# program. Prints the md5 of each benchmark's output, so builds can be checked against each other.
set -euo pipefail
tree=$(readlink -f "$1")
mkdir -p "$2"
out=$(readlink -f "$2")
repo=$(readlink -f "$(dirname "$0")/..")
cache=$(readlink -f "$3")
mkdir -p "$out"/{ann,abl}
# The library goes into a folder this script creates, since --build-stdlib writes only into a
# missing or empty one; it is removed on exit.
stdlib=$(mktemp -d "$out/stdlib.XXXXXX")
trap 'rm -rf "$stdlib"' EXIT
cd "$tree"
nice -n 10 cargo build --release -q -p brolgac -p brolga-rt
target=$(readlink -f target)/release
if [ -e crates/brolgac/src/stdlib.rs ]; then
    "$target/brolgac" --build-stdlib "$stdlib" > /dev/null
else
    # Trees from before `--build-stdlib` have jstdlib only.
    javac -nowarn --patch-module java.base=jstdlib -d "$stdlib" $(find jstdlib -name '*.java')
fi
javac -d "$out/ann" $(find tests/annotations -name '*.java')
javac -nowarn -cp "$out/ann" -d "$out/abl" tests/benchmarks/BenchAblation.java
"$target/brolgac" $(find "$stdlib" "$out/abl" -name '*.class') \
    --main BenchAblation -o "$out/abl.bin" --runtime "$target/libbrolga_rt.a"
python3 - "$repo" "$cache" "$out" <<'EOF'
import pathlib, sys
sys.path.insert(0, f"{sys.argv[1]}/scripts")
import compile_budget
compile_budget.build_corpus(pathlib.Path(sys.argv[3]), pathlib.Path(sys.argv[2]), "yaml", "snakeyaml-engine",
                            "core", "YamlLoop", "snakeyaml-engine")
EOF
"$target/brolgac" $(find "$stdlib" "$out/yaml" -name '*.class') \
    --main YamlLoop -o "$out/yaml.bin" --runtime "$target/libbrolga_rt.a"
"$out/yaml.bin" 40 | md5sum
"$out/abl.bin" | md5sum

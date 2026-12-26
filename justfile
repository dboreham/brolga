# Tests abort compiled programs on purpose. A core limit of exactly one byte makes the kernel
# skip the core pipe (apport on Ubuntu), which takes about a second per abort; zero does not.
no_core := "prlimit --core=1:1"
# The sanitizer build needs an explicit target, which is always the host's.
host := `rustc -vV | sed -n 's/^host: //p'`
# The Miri and AddressSanitizer suites' toolchain, pinned in nightly-toolchain.toml.
nightly := `python3 scripts/nightly.py`

# Run the four suites and both corpus tools in parallel, with wall time per part (scripts/guards/verify.py; --cache DIR, --out DIR).
verify *ARGS:
    nice -n 10 python3 scripts/guards/verify.py {{ARGS}}

# Run only the parts of verify a change needs, picked from the paths it touches (scripts/guards/verify_tier.py; --base REV, or --changed FILE where there is no .git).
verify-change *ARGS:
    nice -n 10 python3 scripts/guards/verify.py --change {{ARGS}}

# Opt-in application corpus check against the committed per-app baseline; requires the apps cache.
corpus-apps-check *ARGS:
    nice -n 10 python3 scripts/corpus_apps.py {{ARGS}}

# Compare the compiler's instruction count on four programs with this machine's budget; --record writes a new one (scripts/compile_budget.py).
compile-budget *ARGS:
    nice -n 10 python3 scripts/compile_budget.py {{ARGS}}

# The light checks that need the network, and the setup that fills the caches verify reads: cargo-deny, cargo fetch, Miri's standard library, pinned data, corpus and jar downloads against their hashes, the container image, the outdated report (scripts/online_checks.py; --fresh, --only STEP, --corpus-cache DIR).
online-checks *ARGS:
    python3 scripts/online_checks.py {{ARGS}}

# Print locked vs latest stable version of each direct third-party dependency; needs the network (scripts/outdated.py).
outdated:
    python3 scripts/outdated.py

# Compare OpenJDK, brolgac and GraalVM CE Native Image on the same programs; writes tests/benchmarks/native-image/results.{json,md} (scripts/native_image_compare.py).
native-image-compare *ARGS:
    nice -n 10 python3 scripts/native_image_compare.py {{ARGS}}

# Write target/status/index.html: supported and missing features with evidence, library coverage (scripts/status.py; --perf FILE, --parity DIR).
status *ARGS:
    python3 scripts/status.py {{ARGS}}

# Build the project's web page into target/site/ from docs/site/, INSTALL.md and a status page; publishes nothing (scripts/web_page.py; --status PAGE, --main-status PAGE, --repo URL, --out DIR).
site *ARGS:
    python3 scripts/web_page.py build {{ARGS}}

# Measure class library coverage weighted by what 40 library jars reference; writes tests/status/demand-coverage.md and its history; needs the network once (scripts/demand_coverage.py; --cache DIR, --out DIR).
demand-coverage *ARGS:
    nice -n 10 python3 scripts/demand_coverage.py {{ARGS}}

# Report which public and protected library members have no JVM-compared test, ranked by demand; writes tests/status/member-tests.md and target/member-tests/members.tsv (scripts/member_tests.py).
member-tests *ARGS:
    nice -n 10 python3 scripts/member_tests.py {{ARGS}}

# Differential fuzzer: generated programs on the JVM and through brolgac, optimizer on and off; writes reports/fuzz/ (crates/brolga-fuzz; --seeds N, --from S, --jobs J, --shrink, --out DIR).
fuzz *ARGS:
    nice -n 10 cargo build --release -q -p brolgac -p brolga-rt -p brolga-fuzz
    rm -rf target/fuzz-stdlib
    target/release/brolgac --build-stdlib target/fuzz-stdlib > /dev/null
    nice -n 10 target/release/brolga-fuzz run --brolgac target/release/brolgac --stdlib target/fuzz-stdlib {{ARGS}}

# Build the release archive brolgac-<version>-<target>.tar.gz into <target dir>/dist (scripts/dist.py; --commit ID, --out DIR).
dist *ARGS:
    nice -n 10 python3 scripts/dist.py {{ARGS}}

# Write an IntelliJ project in .idea/ in which the library sources resolve against themselves; --force replaces files it did not write (scripts/idea.py).
idea *ARGS:
    python3 scripts/idea.py {{ARGS}}

# Run all static checks and tests across the workspace.
check:
    cargo fmt --all -- --check
    cargo clippy --workspace --all-targets --features brolgac/test-jit-cache -- -D warnings
    cargo clippy -p brolga-rt --all-targets --features test-macos-waits -- -D warnings
    python3 scripts/guards/classlib_import.py lint
    python3 scripts/guards/classlib_import.py selftest
    python3 scripts/corpus_run.py selftest
    python3 scripts/corpus_check.py selftest
    python3 scripts/corpus_apps.py selftest
    python3 scripts/member_tests.py selftest
    python3 scripts/jtreg_run.py selftest
    python3 scripts/compile_budget.py selftest
    python3 scripts/guards/verify.py selftest
    python3 scripts/guards/verify_tier.py selftest
    python3 scripts/guards/recalled_code.py selftest
    python3 scripts/guards/recalled_code.py check-verdicts
    python3 scripts/guards/recalled_merge.py selftest
    python3 scripts/online_checks.py selftest
    python3 scripts/guards/main_verify.py selftest
    python3 scripts/fuzz_generators.py selftest
    python3 scripts/third_party.py selftest
    python3 scripts/idea.py selftest
    python3 scripts/guards/outside_items.py selftest
    python3 scripts/guards/github_wait.py selftest
    python3 scripts/agent_signal.py selftest
    python3 scripts/guards/bot_endorsement.py selftest
    python3 scripts/native_image_compare.py selftest
    python3 scripts/compare_builds.py selftest
    python3 scripts/target_bench.py selftest
    python3 scripts/guards/weaker_check.py selftest
    python3 scripts/guards/github_checks.py selftest
    python3 scripts/guards/public_surface.py selftest
    python3 scripts/guards/public_surface.py compiler
    python3 scripts/web_page.py selftest
    python3 scripts/release_probes.py selftest
    python3 scripts/status.py selftest
    python3 scripts/ziggurat_tables.py selftest
    {{no_core}} cargo test --workspace

fmt:
    cargo fmt --all

clippy:
    cargo clippy --workspace --all-targets --features brolgac/test-jit-cache -- -D warnings
    cargo clippy -p brolga-rt --all-targets --features test-macos-waits -- -D warnings

test:
    {{no_core}} cargo test --workspace

# Run the regex battery: every case in tests/regex-battery on OpenJDK and natively, compared line by line.
regex-battery:
    cargo test -p brolgac --test differential regex_battery_matches_openjdk -- --nocapture

# Run Miri strict-provenance checks (Stacked Borrows and Tree Borrows) on brolga-rt.
miri:
    MIRIFLAGS="-Zmiri-strict-provenance" cargo +{{nightly}} miri test -p brolga-rt
    MIRIFLAGS="-Zmiri-strict-provenance -Zmiri-tree-borrows" cargo +{{nightly}} miri test -p brolga-rt

# Run the full test suite with GC collection and swept-slot poisoning on every allocation.
gc-stress:
    JRT_GC_STRESS=1 {{no_core}} cargo test --workspace

# Build brolga-rt with AddressSanitizer and run runtime tests plus all AOT differential tests linked with ASan.
asan:
    RUSTFLAGS="-Z sanitizer=address -C force-frame-pointers=yes --cfg jrt_frame_pointers --cfg jrt_asan" cargo +{{nightly}} build -p brolga-rt --target {{host}} --target-dir target/asan
    RUSTFLAGS="-Z sanitizer=address -C force-frame-pointers=yes --cfg jrt_frame_pointers --cfg jrt_asan" cargo +{{nightly}} test -p brolga-rt --target {{host}} --target-dir target/asan
    JRT_RUNTIME_LIB="{{justfile_directory()}}/target/asan/{{host}}/debug/libbrolga_rt.a" JRT_LINK_ASAN=1 {{no_core}} cargo test -p brolgac --test differential

# Run every differential test with the optimizer off, with proofs trusted, then with symbols kept (principle 1). verify runs some tests in each of the first two, and its asan part keeps symbols.
build-configs:
    BROLGAC_TEST_BUILD=unopt {{no_core}} cargo test -p brolgac --test differential
    BROLGAC_TEST_BUILD=notrap {{no_core}} cargo test -p brolgac --test differential
    BROLGAC_TEST_BUILD=symbols {{no_core}} cargo test -p brolgac --test differential

# Print verify's UNOPT_SAMPLE and NOTRAP_SAMPLE (scripts/verify_samples.py), derived from what the differential tests compile (scripts/build_config_sample.py).
build-config-sample:
    nice -n 10 {{no_core}} python3 scripts/build_config_sample.py

# Check that every workspace crate and its tests compile for Apple silicon, without network access; verify runs it too.
macos-check:
    @rustup target list --installed | grep -qx aarch64-apple-darwin || { echo 'missing aarch64-apple-darwin; run rustup target add aarch64-apple-darwin' >&2; exit 1; }
    CARGO_NET_OFFLINE=true cargo clippy --workspace --all-targets --features brolgac/test-jit-cache --target aarch64-apple-darwin -- -D warnings

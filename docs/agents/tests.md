# Tests

Where a test goes and what it must do. The other Rust conventions are in [`AGENTS.md`](../../AGENTS.md).

- A test of compiled Java goes through `assert_fixture_parity_all_modes` (`crates/brolgac/tests/differential/common.rs`), which runs the fixture as an unoptimized build, an optimized build and a JIT run, and compares exit status, standard output and standard error with the JVM's. A test that reads the printed IR uses `assert_fixture_parity_keeping_ir`, which runs the same three. A test that needs a single optimized build uses `assert_differential_parity`. Both build through `test_build`, which is what lets `just build-configs` run the same test with the optimizer off, with proofs trusted and with symbols kept (principle 1).
- The differential tests are one test binary, `crates/brolgac/tests/differential.rs`, whose modules live in `crates/brolgac/tests/differential/`. A new test goes in the module for what it covers: `language` (semantics, class initialization, lambdas, linkage), `optimizer` (what is proven and removed), `strings`, `collections`, `time`, `locale`, `io`, `runtime` (collector, stack traces, limits, signals), `build` (options, project file, caches, linker), `classpath` (jars, resources, bundles, providers), `programs` (JIT, fuzz programs). A helper used by two modules goes in `common`.
- `check_mode.rs` runs the whole-program and the reachable check on the `.java` files under `tests/fixtures/` and fails on any finding. A fixture that must produce findings goes in `tests/fixtures/findings/`, which it skips. A fixture whose gaps sit only in code that cannot execute goes in `tests/fixtures/gaps/`, which gets the reachable check alone.
- A test that asserts optimizer IR or `opt_stats` guards those assertions with `if optimizer_runs()`, so `BROLGAC_TEST_BUILD=unopt` still passes.
- A fix comes with a test of the whole category the bug belongs to, such as every style, overload or kind of argument, and not only the case that failed.
- A test name says what holds, with no `test_` prefix.
- No bare `#[ignore]`. A test Miri cannot run is `#[cfg_attr(miri, ignore = "reason")]`.
- A unit test sits in `#[cfg(test)] mod tests` at the foot of its file.
- Run `just build-configs` after any change to how the optimizer is switched on or off, to the proof checks, or to `test_build` in the differential tests.
- The `check` part of `just verify` derives the `unopt` and `notrap` samples from what each differential test compiles and compares them with `scripts/verify_samples.py`. The summary names the tests the `unopt` list lacks. The part fails when it lacks more than 10, when one of its tests compiles nothing, or when a `notrap` test drops out of the first 36. Then run `just build-config-sample` and paste the lists.
- A compile is logged under its thread's name, which libtest sets to the test. A test that compiles on a thread of its own starts it with `spawn_in_test`; an unnamed thread panics.
- A fixture whose threads share data synchronizes every access, so that the JVM gives the same answer in every run.

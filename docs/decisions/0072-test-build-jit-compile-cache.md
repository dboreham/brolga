# 0072: The test build caches `--run` compiles for one verify run

- Status: adopted
- Date: 2026-12-08

## Decision

Under `just verify`, the compiler's `--run` mode compiles each distinct program once and replays the result in later runs. On a miss the JIT module is built on the production path while a recorder copies what the code generator hands it; on a hit the recorded functions and data are defined into a fresh JIT module, relocated against that process's runtime, and run.

- The cache exists only in the test build, behind the cargo feature `test-jit-cache`, which `scripts/guards/verify.py` and the `justfile` pass on their test builds (`--features brolgac/test-jit-cache`). A self dev-dependency enabled it at first; it was removed on 2026-12-09, because Cargo's maintainers intend to reject that shape, the form keyed by another name made `cargo-deny` panic, and the form keyed by the package's own name drops `--features brolgac/dist`. A plain `cargo test` builds without the cache and skips the cache's own test. The release and `dist` compilers contain no cache code and read no new environment variable.
- Only `verify.py` sets `BROLGAC_TEST_JIT_CACHE`, to a folder that lives for that run (as decision 0024's). A plain `cargo test` caches nothing.
- The key is the SHA-256 of the running compiler binary, the host ISA description, the entry class, every input class's bytes in order, `OptConfig` and `ProgramSettings`. The environment is not in the key, which is what lets plain and stress runs share an entry.
- Runs with `-cp`, `-jar`, a source of resources, `--dump-ir`, `--opt-stats` or `--timings` always compile.

Cranelift's per-function cache (`incremental-cache`) was weighed and dropped.

## Evidence

- Compiling is about 94% of a JIT test run's child time in plain mode and 69% under stress; every mode compiles the same bytes, because the compiler reads no environment variable while compiling (decision 0070).
- Full verify on the build host, same main (`6fd6844`), exclusive lock, each timed run after a warm-up of the same tree. Two pairs, the second in reversed order:

  | Pair | Before | After | Change |
  | --- | ---: | ---: | ---: |
  | 1 | 482.5 s | 431.8 s | −10.5% |
  | 2 | 482.3 s | 435.1 s | −9.8% |
  | Mean | 482.4 s | 433.5 s | −10.15% |

  The bar set before the work was a fall of at least 10%. All parts passed in all eight runs.
- `nm` and `strings` on the release and `dist` compilers find no `jit_cache` symbol and no `BROLGAC_TEST_JIT_CACHE` string; the test-profile binary has 92 and 1.
- A differential test runs fixtures with the cache off, cold, warm, warm under stress, with a truncated entry and with two processes racing, and requires the same exit code, stdout and stderr as each other and as the JVM. A unit test changes each key part and requires a miss.
- The per-function cache would have saved about 750 child-seconds against about 1,900, since our own optimizer, half of each compile, would still run every time. It adds `sha2`, `postcard` and serde to the code generator, and its key is Cranelift's version string, so a patched Cranelift of the same version would be served old code.

## What is given up

- On a hit, that run does not exercise our optimizer, the lowering or Cranelift's code generation. Each distinct program is still compiled once per verify on the production path, in whichever part reaches it first.
- A compile that is not deterministic is now compiled once per verify instead of two or three times. Nothing compared those compiles before.
- The compiler binary the tests run is built with one feature the shipped compiler lacks. The `dist` part compares a shipped-configuration compiler's output with the development compiler's.
- The replay relies on `define_function_bytes` matching `define_function` in `cranelift-jit`. They differ only under that crate's `wasmtime-unwinder` feature, which is off. A Cranelift upgrade rechecks this.
- About 625 lines, `postcard` as an optional dependency, and serde features on two Cranelift crates in test builds.

## What would reopen it

- The compiler reading the environment while compiling: the key then needs it.
- Enabling `wasmtime-unwinder`, or a Cranelift release that changes what `define_function` records.
- The saving falling under a few percent on a faster host, which makes the machinery not worth carrying. Removal is a revert of five source files, the manifest lines and the `verify.py` lines.

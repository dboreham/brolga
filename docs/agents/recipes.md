# Recipes

Steps for changes that have several parts, and pitfalls by area. The other Rust conventions are in [`AGENTS.md`](../../AGENTS.md).

**Adding a runtime entry point** (`crates/brolga-rt`)

- An entry point is an `extern "C" fn` named `jrt_…` with `#[unsafe(no_mangle)]`. It is `unsafe`, with a `# Safety` section in its doc comment, only when the caller must uphold something. Many are safe.
- List it in `runtime_fn_specs()` (`lib.rs`) with whether it may throw. Codegen and the JIT take its signature from there.
- One that may throw opens with `enter_runtime_entry!`. The test `runtime_entry_guards_match_specs` fails when the list and the guards disagree.
- A debug build checks each exception the runtime throws against the `throws` field of the entry points active on the stack. A call from the runtime back into Java code is made while a guard from `pause_runtime_entry()` is held (`let _pause = pause_runtime_entry();`), so the callee's throws are not charged to the entry that called it (`throw_guard.rs`).

**Rules the runtime checks itself** (`crates/brolga-rt`)

- A read of the environment outside `privilege.rs`, `host.rs` and `locale.rs` goes through `privilege::own_variable`. A test scans the sources for any other read.
- A write into a Java object's field from the runtime goes through `runtime_writes::write_field`, and the field is listed in `RUNTIME_WRITTEN_FIELDS`. A class whose objects the runtime creates without running a constructor is listed in `RUNTIME_CLASSES`. Debug builds assert both, because the compiler proves nothing about what these lists name.
- A pointer into an object leads to a payload, and only the system streams hand the runtime a static field's address to write. Tests in `runtime_writes.rs` scan for both, because the optimizer takes the class a field holds from the stores it sees (`opt/exact_fields.rs`).
- No call to `libc::dup2` or `dup3`. A test in `shutdown.rs` scans for them.
- The link name in `gc_alloc_symbol!` (`gc.rs`) changes whenever `GcHeader` or `GcFastAllocState` changes, so a program built for one layout does not link against a runtime of another.
- No path from a failed check to a pending exception, and no collection, depends on the Rust allocator granting memory (decision 0033).

**Adding a dialect op**

- A `java` op that appears in a method body implements `LowerToJrt`. A `jrt` op in a method body implements `EmitCranelift`. Ops that live at module scope are handled by the module walk instead.
- Every `java` op is classified once as throwing, not throwing, or depending on its operands (`may_throw_ops!` in `java_dialect.rs`), and once for the load eliminator (`effect_free_ops!` in `opt/load_elim.rs`). A test in each file fails for an op that is missing or listed twice.

## Importing from TeaVM

Before writing a library class or package, check the pinned TeaVM checkout (`scripts/guards/corpus_fetch.py --only teavm-classlib` fetches it). Where it exists, import it with `scripts/guards/classlib_import.py import`, keep its upstream licence header and change notice intact, and run `scripts/guards/classlib_import.py mark` after a hand edit (`derive` when splitting a file). `classlib_import.py lint`, which `just check` runs, fails on an unmarked edit, a changed header, or a class that exists in both `jstdlib/` and `classlib/src/`. Writing our own instead needs a stated reason (host coupling, a measured fidelity or performance failure), recorded as a decision.

## Pitfalls

- **GC timing in tests.** `just gc-stress` collects on every allocation. A runtime test outside `gc.rs` that depends on when a collection happens sets the interval through `crate::gc::set_stress_interval`.
- **Inline fast paths must leave the heap exactly as the runtime would.** Slot header fields, full zeroing of the aligned payload, and live-byte accounting. Stress mode must still route every allocation through the runtime.
- **A `TempDir` in a `static` is never removed.** Rust does not drop statics at exit, so such a folder outlives every process that makes it. Keep shared test folders in the build folder instead.
- **Benchmarks.** Compare builds in one session, pinned to one core with `taskset` (`AGENTS.local.md` names the core where that file exists) and timed with `hyperfine -N -w 3 -r 30`. Check that output checksums match. A change of a few percent with byte-identical machine code is code placement.
- **When `perf` is unavailable** (`perf_event_paranoid` above 2 and no root), count calls with `gdb` breakpoints and `ignore`.
- **`cargo remove` edits the root manifest.** Run in any member, it deletes `[profile.test.package.brolgac]` from the root `Cargo.toml`, because no other member depends on that crate. Tests then build the compiler unoptimized and run far slower. Check the root `Cargo.toml` diff after `cargo remove` or `cargo add`.
- **No package depends on itself.** A `[dev-dependencies]` entry that points at its own package to switch on a feature for tests makes `--features <package>/<feature>` ambiguous and breaks tools that read `cargo metadata`. A feature that only tests need is passed by `scripts/guards/verify.py` and the `justfile` (decision 0072).
- **Dependency surveys read bytecode, not imports.** A class can reach a library through a parameter type. Use the compiler's `--check` mode, or `jdeps -verbose:class -filter:none`.
- `deny.toml`'s licence allow list is the one in `scripts/third_party.py` (`LICENCES` plus the exceptions). `third_party.py selftest`, which `just check` runs, fails when the two differ, so change the script's list first. A crate that `cargo deny` flags gets a decision from the owner, and no exception is added only to make the check pass.

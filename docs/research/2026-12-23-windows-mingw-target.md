# Can brolgac target Windows through MinGW?

Written 2026-12-23 on the fork's branch `windows-mingw`, from `main` at `35d545a`. Unlike the survey of 2026-12-21 (`2026-12-21-windows-and-macos-ports.md`), everything here was built and run. The work was done by Claude (Fable 5.2) with David Boreham. It is an exploration to learn what a Windows target needs, and it is offered as findings, not as a change to merge.

Updated 2026-12-26, after upstream's 0.2 release (`d4b9950`) was merged into the branch. Sizes and results are the branch's at `24140c1` unless a date says otherwise.

Issue #486 chose the MSVC toolchain and left MinGW as a possible second option. This looks at MinGW first because it cross-compiles from Linux with one package and no Windows SDK.

## Question

- Can a program built by brolgac run on Windows x64 when linked by MinGW-w64?
- Does the collector's stack walk, the survey's main unknown, have an answer?
- How much of the runtime has to change?

## Summary

- **It works.** Cross-compiled on Linux and run on a Windows Server 2025 runner, 696 of 727 standalone fixtures print what the JVM prints and exit as it does. None of the 31 others crashes or computes a different value.
- **The stack walk has an answer that needs no unwind tables from Cranelift.** Generated frames are walked by frame pointer and Rust frames by their unwind tables (section 2).
- **The runtime changed little.** A new crate, `brolga-winposix` (3505 lines), gives the runtime the Linux calls it already makes. The runtime itself has 697 lines added and 92 removed in 21 files, and the compiler 355 added and 24 removed in 7.
- **Calls to C and callbacks from C work** through `java.lang.foreign`, as on Linux (section 7).
- **The Java library is unchanged.** A program sees Windows as one tree of POSIX paths (section 5). That is the largest open design question.
- **Not done:** the JIT, Windows on ARM, a classified command-line option for the target, sockets (a build for Windows refuses a program that uses them), and a comparison with a JVM on Windows.

## 1. What was built

| Piece | Where | Size |
| --- | --- | --- |
| POSIX layer over Win32 and the MinGW C runtime | `crates/brolga-winposix/` | new, 3505 lines |
| Runtime: stack walk, task switch, stack growth, error numbers, calls to C and back | `crates/brolga-rt/` | 697 lines added, 92 removed |
| Compiler: COFF objects, MinGW link, removed-entry stubs, stack probes, the linker's version | `crates/brolgac/` | 355 lines added, 24 removed |
| Experiments and their findings | `experiments/windows-*/` | five folders, each with a README |
| A workflow that builds the fixtures on Linux and runs them on Windows | `.github/workflows/windows.yml` | new |

The target is chosen by the option `--target=x86_64-pc-windows-gnu`, which the owner decided on 2026-12-27 (#486), with the runtime archive given by `--runtime`. The settings record names the target. The linker is `x86_64-w64-mingw32-gcc`, with `-static`, `--gc-sections` and a 16 MB stack.

Toolchain: Ubuntu 24.04's `mingw-w64` (GCC 13, GNU ld 2.41.90), Rust 1.101.0 with the `x86_64-pc-windows-gnu` target (1.100.1 before the merge), JDK 25.0.5, Windows 11 build 26300 by hand and Windows Server 2025 in the workflow.

## 2. The stack walk

The survey found that Rust on Windows x64 sets `rbp` with `lea rbp,[rsp+N]`, so Rust frames break the frame-pointer chain. That was confirmed, also with `panic=abort`.

The two kinds of frame need different things, and each already has what it needs:

- **A generated frame** keeps `push rbp; mov rbp,rsp` under Cranelift's `windows_fastcall`, so its caller is found from `rbp` as on Linux.
- **A Rust frame** has an unwind table, as Windows requires, so its caller is found with `RtlLookupFunctionEntry` and `RtlVirtualUnwind`.
- **A pc with no unwind entry is generated code.** That is the test that tells the two apart.

The walk starts from three registers and needs no unwind tables from Cranelift. `experiments/windows-stack-walk/` holds the experiment: frames of both kinds interleaved 401 deep were all found, where a walk by frame pointer alone found none. A walk of 605 frames took about 31 µs. In the runtime it is `walk_frames` under `cfg(windows)` in `gc.rs`, and it also walks suspended task stacks.

A walk can also start at the caller of a generated frame whose frame pointer is known (`walk_frames_above`). `StackWalker` needs that to go on from where it stopped, and so does a walk that passes C frames between a call to C and a callback from it. On Linux both start again from a frame pointer alone; here the start has to carry a pc and a stack pointer as well, and a generated frame gives all three.

GNU ld removes unused functions from Cranelift's COFF objects, one section a function, without COMDAT.

Not answered: Windows requires unwind tables for generated code if anything is ever to unwind through it, such as a debugger, a profiler or a structured exception. Nothing in the runtime does today.

## 3. The POSIX layer

On Windows the runtime sees `brolga-winposix` under the name `libc`. The crate gives Linux's names, types and error numbers, so the runtime's `cfg(target_os = "linux")` code compiles unchanged once the condition admits Windows.

| Area | How |
| --- | --- |
| Files | `CreateFileW` and C runtime descriptors; `openat`-style calls join the folder's path, read from its handle |
| Memory | `VirtualAlloc`; a mapping is committed whole, except a task stack (section 6) |
| Signals | Console control events (section 4) |
| Waits | One system wait on a signal event, a high-resolution timer and each console; a pipe is looked at again every 16 ms at most, since Windows has no wait for one |
| Time zone | The IANA name from the ICU library in Windows, shown as the link `/etc/localtime` that the Java library already reads |
| Links | Read always; made only when Windows allows, which is in developer mode or elevated |
| Threads | `CreateThread` under the pthread names the runtime uses |

Two things in it were wrong at first and are worth knowing about:

- **`std::io::Error::last_os_error()` is the Win32 error on Windows**, not `errno`. The runtime read it in 11 places, so every error number was wrong, the test for an interrupted call included. The runtime now reads `errno` through one function, `platform::last_errno`.
- **A wait's own time limit counts in clock interrupts**, about 15.6 ms. `Thread.sleep(1)` took 15 ms until the limit moved to a high-resolution timer.

## 4. Signals

Windows has no signals. Console events stand in for the three the runtime handles: Ctrl+C and Ctrl+Break as `SIGINT`, a closed console as `SIGHUP`, logoff and shutdown as `SIGTERM`. Windows calls the handler on a thread it starts. The runtime's handlers only store to atomics or end the process, and already say they run on any thread, so they needed no change.

Checked with a helper that sends real console events (`experiments/windows-console-events/`): with a shutdown hook registered, Ctrl+C and a closed console each ran the hook and ended the program within 16 ms, from `Thread.sleep`, a read of a pipe, a loop that never waits, `Object.wait` and `Thread.join`.

## 5. Paths

The Java library's path classes are the Unix ones. Rather than write `WindowsPath`, the layer shows Windows as one tree: a drive is a folder at the root (`/c/Users/me`), and a share lies under `/unc`. `user.dir`, `user.home`, `java.io.tmpdir` and canonical paths have that form. A path in Windows's own form still opens the right file.

This was the cheap choice and it has a cost under principle 11: a program prints `/c/Users/me` where a JVM on Windows prints `C:\Users\me`, and `Path.of("C:\\x").isAbsolute()` is false. Whether to write `WindowsPath` is the owner's call.

## 6. Memory

Linux gives a page memory when it is touched. Windows commits first, and commit counts against the system's limit at once. Measured (`experiments/windows-memory/`), that took no physical memory, but each task stack was charged 1.3 MB: 2000 sleeping threads charged 2.5 GB.

A task stack is now laid out like a Windows thread's own, with a guard page, and Windows grows it. The task switch moves the thread's stack bounds in the thread information block, as it must for the unwinder anyway. Generated code for Windows gets inline stack probes, so a frame larger than a page touches its pages in order. The 2000 threads now charge 80 MB. The probes' cost in run time was not measured.

## 7. Calls to C and back

Upstream's 0.2 added calls to C and callbacks from C through `java.lang.foreign`. They work on Windows after four changes, all in the runtime:

- **The callback entry reads Windows's argument layout.** The first four arguments are in `rcx`, `rdx`, `r8`, `r9` or `xmm0` to `xmm3` by position, not by kind, and the rest are on the stack above 32 bytes the caller leaves free.
- **The routines that switch floating-point settings around a call** take their own arguments in Windows's registers and leave those 32 bytes for the function they call.
- **The task switch keeps MXCSR and the x87 control word**, which Windows counts among the registers a function preserves.
- **Loading a library** is `LoadLibraryW` and `GetProcAddress` under the `dlopen` names. The default lookup searches `msvcrt.dll`.

`experiments/windows-foreign/` holds the check: a C library function, seven arguments of mixed kinds each way, 2000 callbacks with a collection among them, and callbacks nested six deep with a stack trace taken at the bottom. The output is the JVM's, also with a collection forced on every allocation.

Not covered: a variadic C function that takes a `float` or `double`, which Windows wants in both an integer and a float register; a library named by a path with backslashes, which `Path.of` does not take as absolute; and the report of a stop signal while C runs, which is Linux's alone.

## 8. Results

`experiments/windows-sweep/sweep.py` builds each top-level fixture with a `main` for Windows and compares its output and exit status with the JVM's. It is one optimized build with no arguments, compared with the JVM on Linux, and is not the differential suite. The workflow runs it on every push to the branch: the programs are built on Ubuntu 24.04 and run on Windows Server 2025, and the run fails unless the fixtures that differ are the ones `known-differences.txt` lists.

The run of 2026-12-26 at `24140c1`, of 835 fixtures:

| Outcome | Fixtures |
| --- | --- |
| Same as the JVM | 696 |
| Different | 31 |
| Left out, because it uses sockets or its Linux build does not match the JVM when run this way | 94 |
| Left out, because its name says it probes a limit of the system | 14 |

Before the merge the same sweep, from WSL 2, gave 496 the same and 23 different of 519.

The list had 32 fixtures then, of which 8 may differ or not with the machine:

| Cause of a difference | Fixtures |
| --- | --- |
| Default locale: `en_US` here and `en` on the Linux host | 9 |
| The fixture reads `/proc` itself, or needs `/dev/shm` | 6 |
| Host facts: OS name, home, temporary folder, `/etc/mime.types` | 5 |
| Symbolic links: refused without developer mode, and five fixtures differ where they are allowed | 5 |
| File times: Windows keeps units of 100 ns, and keeps a time before 1970 | 3 |
| The order of a folder's entries, or a drive that the machine has | 3 |
| Opening a folder for writing gave "Permission denied" for "Is a directory" (`PrintFileConstructors`), since corrected | 1 |

The runner makes symbolic links, and the five fixtures still differed there. Their whole output, which the workflow now keeps, showed that links were not the cause, and showed six faults of the POSIX layer that are since corrected (`experiments/windows-sweep/README.md`, "Path errors"). What remains is the permission model, the case of names and the units of a file time.

Also run by hand, and the same as the JVM: collection with a cycle forced on every allocation, `StackOverflowError` on the main thread and on tasks, and 2000 threads.

## 9. What is not done

- **The JIT.** Only objects were built.
- **Windows on ARM.** Rust's `aarch64-pc-windows-gnullvm` keeps the frame record, so the chain walk may work there unchanged. Not tried.
- **Sockets.** The runtime has them on Linux since 0.2. A build for Windows reports a program that uses them as unsupported, through the hook that exists for a system without them.
- **A JVM on Windows as the oracle.** Line endings are the known case: `println` writes `\n` here and `\r\n` there.
- **The default locale from Windows's own setting**, and the console's code page: the codeset is fixed at UTF-8.
- **Dropped-function reporting** for COFF, which reports none.
- **Unit tests for the POSIX layer.** It compiles only for Windows, and no test runs there yet.
- **The differential suite on Windows.** The sweep stands in for it.
- **Logoff and shutdown events**, which no run exercised.
- **A compiler that runs on Windows.** `cargo check -p brolgac --target x86_64-pc-windows-gnu` fails only in the compiler's own code, at about a dozen places: file modes, `O_NOFOLLOW`, paths as bytes, and calls to `sh` and `cp`. Size M. Not started.

## 10. Verification on Linux

After the merge, on 2026-12-25 and 26: `cargo fmt --check`, clippy for the workspace and for the two runtime crates on the Windows target, `cargo test --workspace --lib`, and the 30 differential tests whose names hold `upcall`, `callback`, `stack_walk` or `foreign` all pass. The full run below was not repeated.

`scripts/verify.py --change --base main` on 2026-12-23, before the merge, on a 28-thread WSL 2 machine under a 30 GB memory limit. The change tier chose every part. Peak memory was 19.1 GiB and the run took 1103 s.

| Result | Parts |
| --- | --- |
| PASS | build, check, gc-stress, unopt, notrap, miri, release, corpus-check, the four table checks, dist, tmp |
| FAIL | static, asan, corpus-run |
| SKIP | compile-budget (`perf` is not installed) |

- **static** fails on one thing, which is the owner's to settle: `public_surface.py` reports one environment variable that `tests/public-surface.toml` does not list, `USERNAME`. A program reads it for `user.name`, as a Windows JVM does; `user.home` comes from Windows and not from `USERPROFILE`, also as on the JVM (probed with JDK 21 on 2026-12-27).
- **asan** fails one test, `runtime::limit_settings_follow_the_environment`: with a stack limit of 2^48 bytes, AddressSanitizer stops at start-up with "Shadow memory range interleaves with an existing memory mapping". The same test fails the same way on unmodified `main` on this machine, so it is the machine and not this work.
- **corpus-run** differs from its baseline in one line, the JDK's version string, which ends in `LTS` for the Temurin build used here.

The summary also says `UNOPT_SAMPLE` lacks 3 tests, under the limit of 10. `cargo deny check` passes (advisories, bans, licences, sources).

## 11. The linker and the load address

From Rust 1.101 the runtime's thread-local variables are placed by the linker, and Rust asks for GNU ld 2.44 or newer. An executable from an older GNU ld fails at its first thread-local variable when Windows loads it anywhere but where it was linked for: the offset of each variable in its block is listed among the addresses that a move changes. Ubuntu 24.04 has 2.41.90 and Ubuntu 25.04 has 2.43.1; Debian 13 has 2.44.

So `brolgac` asks the linker for its version before each link, which takes about 20 ms. For GNU ld 2.44 or newer and for LLD it links as usual, and Windows picks the load address for each run. For an older GNU ld, or a linker it does not recognize, it links for one load address with no relocations, and the program runs the same without address space layout randomization. Both cases were run: 42 fixtures linked by GNU ld 2.44 match the JVM, and one linked by LLD 21 does.

Open for the owner: whether a build says which case it took. Nothing is printed now, and the only way to tell is the program's header.

## 12. For the MSVC decision

Most of this carries over to an MSVC target unchanged: the stack walk, the task switch, the POSIX layer's Win32 half, stack growth, console events, paths, and calls to C and back. The linker's fault of section 11 is GNU ld's and does not arise there. What is specific to MinGW is the C runtime underneath (descriptors, `_open_osfhandle`, `setlocale`), the linker flags, and how the linker finds unused functions. MinGW's advantage is that it builds from Linux with one distribution package.

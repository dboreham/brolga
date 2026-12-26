# Can brolgac target Windows through MinGW?

Written 2026-12-23 on the fork's branch `windows-mingw`, from `main` at `35d545a`. Unlike the survey of 2026-12-21 (`2026-12-21-windows-and-macos-ports.md`), everything here was built and run. The work was done by Claude (Fable 5.2) with David Boreham. It is an exploration to learn what a Windows target needs, and it is offered as findings, not as a change to merge.

Issue #486 chose the MSVC toolchain and left MinGW as a possible second option. This looks at MinGW first because it cross-compiles from Linux with one package and no Windows SDK.

## Question

- Can a program built by brolgac run on Windows x64 when linked by MinGW-w64?
- Does the collector's stack walk, the survey's main unknown, have an answer?
- How much of the runtime has to change?

## Summary

- **It works.** Cross-compiled from WSL 2, 496 of 519 standalone fixtures print what the JVM prints and exit as it does. None of the 23 others crashes or computes a different value.
- **The stack walk has an answer that needs no unwind tables from Cranelift.** Generated frames are walked by frame pointer and Rust frames by their unwind tables (section 2).
- **The runtime changed little.** A new crate, `brolga-winposix` (3356 lines), gives the runtime the Linux calls it already makes. The runtime itself changed by 411 lines in 14 files, and the compiler by 270 in 6.
- **The Java library is unchanged.** A program sees Windows as one tree of POSIX paths (section 5). That is the largest open design question.
- **Not done:** the JIT, Windows on ARM, a classified command-line option for the target, sockets, and a comparison with a JVM on Windows.

## 1. What was built

| Piece | Where | Size |
| --- | --- | --- |
| POSIX layer over Win32 and the MinGW C runtime | `crates/brolga-winposix/` | new, 3356 lines |
| Runtime: stack walk, task switch, stack growth, error numbers | `crates/brolga-rt/` | 411 lines changed |
| Compiler: COFF objects, MinGW link, removed-entry stubs, stack probes | `crates/brolgac/` | 270 lines changed |
| Experiments and their findings | `experiments/windows-*/` | four folders, each with a README |

The target is chosen by the environment variable `BROLGAC_TARGET=x86_64-pc-windows-gnu`, with the runtime archive given by `--runtime`. That is a stopgap: a real option has to be classified and named by the owner. The linker is `x86_64-w64-mingw32-gcc`, with `-static`, `--gc-sections` and a 16 MB stack.

Toolchain: Ubuntu 24.04's `mingw-w64` (GCC 13, GNU ld 2.41.90), Rust 1.100.1 with the `x86_64-pc-windows-gnu` target, JDK 25.0.5, Windows 11 build 26300.

## 2. The stack walk

The survey found that Rust on Windows x64 sets `rbp` with `lea rbp,[rsp+N]`, so Rust frames break the frame-pointer chain. That was confirmed, also with `panic=abort`.

The two kinds of frame need different things, and each already has what it needs:

- **A generated frame** keeps `push rbp; mov rbp,rsp` under Cranelift's `windows_fastcall`, so its caller is found from `rbp` as on Linux.
- **A Rust frame** has an unwind table, as Windows requires, so its caller is found with `RtlLookupFunctionEntry` and `RtlVirtualUnwind`.
- **A pc with no unwind entry is generated code.** That is the test that tells the two apart.

The walk starts from three registers and needs no unwind tables from Cranelift. `experiments/windows-stack-walk/` holds the experiment: frames of both kinds interleaved 401 deep were all found, where a walk by frame pointer alone found none. A walk of 605 frames took about 31 µs. In the runtime it is `walk_frames` under `cfg(windows)` in `gc.rs`, and it also walks suspended task stacks.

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

## 7. Results

`experiments/windows-sweep/sweep.py` builds each top-level fixture with a `main` for Windows and compares its output and exit status with the JVM's. It is one optimized build with no arguments, compared with the JVM on Linux, and is not the differential suite.

| Outcome | Fixtures |
| --- | --- |
| Same as the JVM | 496 |
| Different | 23 |
| Left out, because the Linux build does not match the JVM when run this way | 49 |

| Cause of a difference | Fixtures |
| --- | --- |
| Default locale: `en_US` here and `en` on the Linux host | about 9 |
| Host facts: OS name, home, temporary folder, order of a folder's entries | 5 |
| The fixture reads `/proc` itself | 4 |
| Making a symbolic link is refused without developer mode | 3 |
| Not examined | 2 |

Also run by hand, and the same as the JVM: collection with a cycle forced on every allocation, `StackOverflowError` on the main thread and on tasks, and 2000 threads.

## 8. What is not done

- **The JIT.** Only objects were built.
- **Windows on ARM.** Rust's `aarch64-pc-windows-gnullvm` keeps the frame record, so the chain walk may work there unchanged. Not tried.
- **Sockets**, which the runtime does not have on any system yet.
- **A JVM on Windows as the oracle.** Line endings are the known case: `println` writes `\n` here and `\r\n` there.
- **The default locale from Windows's own setting**, and the console's code page: the codeset is fixed at UTF-8.
- **Dropped-function reporting** for COFF, which reports none.
- **Unit tests for the POSIX layer.** It compiles only for Windows, and no test runs there yet.
- **The differential suite on Windows.** The sweep stands in for it.
- **Logoff and shutdown events**, and making a symbolic link, which no run exercised.

## 9. Verification on Linux

`scripts/verify.py --change --base main` on 2026-12-23, on a 28-thread WSL 2 machine under a 30 GB memory limit. The change tier chose every part. Peak memory was 19.1 GiB and the run took 1103 s.

| Result | Parts |
| --- | --- |
| PASS | build, check, gc-stress, unopt, notrap, miri, release, corpus-check, the four table checks, dist, tmp |
| FAIL | static, asan, corpus-run |
| SKIP | compile-budget (`perf` is not installed) |

- **static** fails on one thing, which is the owner's to settle: `public_surface.py` reports three environment variables that `tests/public-surface.toml` does not list, `BROLGAC_TARGET`, `USERNAME` and `USERPROFILE`. They were left unlisted.
- **asan** fails one test, `runtime::limit_settings_follow_the_environment`: with a stack limit of 2^48 bytes, AddressSanitizer stops at start-up with "Shadow memory range interleaves with an existing memory mapping". The same test fails the same way on unmodified `main` on this machine, so it is the machine and not this work.
- **corpus-run** differs from its baseline in one line, the JDK's version string, which ends in `LTS` for the Temurin build used here.

The summary also says `UNOPT_SAMPLE` lacks 3 tests, under the limit of 10. `cargo deny check` passes (advisories, bans, licences, sources).

## 10. The linker and the load address

From Rust 1.101 the runtime's thread-local variables are placed by the linker, and Rust asks for GNU ld 2.44 or newer. An executable from an older GNU ld fails at its first thread-local variable when Windows loads it anywhere but where it was linked for: the offset of each variable in its block is listed among the addresses that a move changes. Ubuntu 24.04 has 2.41.90 and Ubuntu 25.04 has 2.43.1; Debian 13 has 2.44.

So `brolgac` asks the linker for its version before each link, which takes about 20 ms. For GNU ld 2.44 or newer and for LLD it links as usual, and Windows picks the load address for each run. For an older GNU ld, or a linker it does not recognize, it links for one load address with no relocations, and the program runs the same without address space layout randomization. Both cases were run: 42 fixtures linked by GNU ld 2.44 match the JVM, and one linked by LLD 21 does.

Open for the owner: whether a build says which case it took. Nothing is printed now, and the only way to tell is the program's header.

## 11. For the MSVC decision

Most of this carries over to an MSVC target unchanged: the stack walk, the task switch, the POSIX layer's Win32 half, stack growth, console events and paths. What is specific to MinGW is the C runtime underneath (descriptors, `_open_osfhandle`, `setlocale`), the linker flags, and how the linker finds unused functions. MinGW's advantage is that it builds from Linux with one distribution package.

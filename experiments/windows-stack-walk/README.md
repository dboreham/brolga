# Stack walk on Windows x64 with MinGW

An experiment for the "first proof" in `docs/research/2026-12-21-windows-and-macos-ports.md`
(section 6), run for `x86_64-pc-windows-gnu`. It uses no part of the runtime.

**Question.** Can the collector find every root when generated frames and Rust frames are
mixed on Windows x64, where Rust frames do not form a frame-pointer chain?

**Answer.** Yes, with a walk that needs no unwind tables from Cranelift:

- A generated frame keeps `push rbp; mov rbp, rsp` under `windows_fastcall`, so the walk
  reads `[rbp]` and `[rbp + 8]` as it does on Linux.
- A Rust frame is stepped over with `RtlLookupFunctionEntry` and `RtlVirtualUnwind`, from
  the unwind tables rustc writes for every function on this target.
- The walk starts from three registers (`rip`, `rsp`, `rbp`) read in the runtime function
  that begins it. A full `RtlCaptureContext` gives the same result.

## What it runs

`gen` writes a COFF object with Cranelift 0.138.1, set up as `brolgac` sets it up: frame
pointers kept, position-independent, user stack maps, one section per function. `rt` is a
Rust program that links the object, calls into it, and walks the stack from inside.

| Scenario | Stack, outermost first |
| --- | --- |
| sandwich | `main`, generated, Rust (320 bytes of locals), generated, Rust, Rust (192 bytes), Rust (16 KiB, probed), walk |
| deep | `main`, then 401 generated frames alternating with Rust frames of two sizes, then the three Rust frames above |

Each generated frame holds known values in stack-map slots across its call. A scenario
passes when the walk reports exactly those values, frame by frame, and reaches `main`.

## Result

Windows 11 build 26300 under WSL 2 interop, rustc 1.100.1, GCC 13 and GNU ld 2.41.90 from
Ubuntu 24.04's `mingw-w64`. Both the `dev` and `release` profiles pass.

| Walk | sandwich | deep |
| --- | --- | --- |
| Chain and unwind tables, from three registers | 2 of 2 frames | 401 of 401 |
| Chain and unwind tables, from a full context | 2 of 2 | 401 of 401 |
| Frame-pointer chain alone (the Linux walk) | 0 of 2 | 0 of 401 |

- The deep walk took 31 µs for 605 frames in `release`, about 50 ns a frame. The first walk
  of a process took 230 µs for 7 frames, which is the cost of the first table lookups.
- Generated functions have no unwind entry (`RtlLookupFunctionEntry` returns null), and
  the walk does not need one.
- GNU `ld --gc-sections` dropped the section of an uncalled generated function, with no
  COMDAT. `--print-gc-sections` names it.

## Not covered

- A suspended task stack, the hand-written task switch, and stack growth.
- A Windows exception or a debugger passing through a generated frame. Both need unwind
  tables for generated code.
- `x86_64-pc-windows-msvc`. The walk uses only documented Windows functions, so it should
  carry over, but it was not run there.
- Windows on aarch64.

## Running it

`./run.sh`, with `x86_64-w64-mingw32-gcc` on `PATH`, the Rust target
`x86_64-pc-windows-gnu` installed, and a way to run a Windows program.

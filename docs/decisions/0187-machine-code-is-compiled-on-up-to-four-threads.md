# 0187: Machine code is compiled on up to four threads

- Status: adopted
- Date: 2026-12-23
- Issue: #490

## Decision

`brolgac` compiles functions to machine code on as many threads as the process may use CPUs, a container's limit counted, and at most four. `-j <n>` (`--jobs=<n>`) lowers or raises the number.

Under a limit on mapped memory (`ulimit -v`, `ulimit -d`) a build uses one thread, whatever `-j` says. The threads' stacks and the allocator's areas for them count against such a limit even when they are never touched, so a build that fits on one thread would run out on four.

Everything before that stays on one thread: reading class files, the optimizer, lowering, and the translation of each function for Cranelift. The translating thread is the only one that touches the IR and the module.

The number of threads never changes what is built. At most 64 functions are translated ahead, whatever the number of threads, and their code is taken back in the order they were translated. A function whose frame turns out too large to run without a stack check is translated again at that point, so what is written to the module, and when, depends on the program alone.

## Evidence

Measured on an i9-13900HX with 32 logical CPUs and nothing else running, medians of 5 builds (hello: 15).

| Program | before, s | 1 thread | 4 threads | 16 threads | memory before, MiB | 4 threads |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| hello | 0.26 | 0.27 | 0.22 | | 66 | 70 |
| Kanzi | 2.93 | 2.96 | 2.20 | 2.23 | 347 | 364 |
| apgdiff | 4.05 | 4.13 | 3.10 | 3.09 | 493 | 505 |
| snakeyaml-engine | 2.77 | 2.80 | 2.15 | 2.15 | 340 | 350 |

- The programs are the same bytes as the earlier compiler's, at every number of threads tried. A differential test compares one thread with eight on a sample of the fixtures.
- Eight threads were no faster than four on Kanzi (2.19 s) and used more memory (380 MiB).
- 32 builds of Kanzi at once took 8.55 s, and 8.59 s before.
- The smallest `ulimit -v` that builds Kanzi is 398 MiB, as before. With four threads it was 557 MiB, and the build aborted below that.
- 217 programs built with 1, 2, 3, 8 and 64 threads, optimized and not, are the same bytes as the earlier compiler's.
- Translating Kanzi's functions takes 0.24 s and compiling them 0.72 s.

## What is given up

- 2 to 6% more memory and 0.6 to 0.8% more instructions for a build.
- A panic inside Cranelift is reported by the translating thread, with the function's name before the message. That needs a panic hook for the whole process.
- Translation stays serial.
- A machine that sets a large limit on mapped memory gets no faster builds. `--help` says so.

## What would reopen this

- Translation becomes a large share of a build, or the IR can be read from several threads.
- A measured program gains from more than four threads.

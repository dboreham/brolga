# 0192: The current thread is one load, and `Random` keeps nothing for each thread

- Status: adopted
- Date: 2026-12-23

## Decision

In a program with threads, compiled code loads the running thread from `JRT_CURRENT_THREAD`. The scheduler writes it when it switches tasks, when a task ends, when a thread is asked for the first time, and on a reset.

Two further ideas for `ThreadLocalRandom` were tried and dropped:

- a field on `Thread` that holds the generator's seed
- a one-entry cache in `Random` with the last thread and its generator

## Evidence

Measured on 2026-12-23, x86-64, instructions for each operation with `perf stat` and times with `hyperfine`.

| Operation | Before | After |
| --- | --- | --- |
| `ThreadLocal.get` on a started thread | 141 instructions, 5.84 ns | 65, 2.39 ns |
| `ReentrantLock` lock and unlock, program with threads | 237, 11.5 ns | 89, 3.7 ns |
| `ThreadLocalRandom.current().nextInt(100)` | 214, 9.3 ns | 138, 5.8 ns |
| One `Thread.yield` switch | 648 | 662 |

- Programs without threads keep their bytes (`BenchLibrary` and `BenchThreadLocal`, optimized and with `--opt-java=off`).
- The seed field saves 8 more instructions of 138, but programs without threads change their bytes, because the layout keeps every declared field.
- The cache saves 7 instructions and is slower, 6.3 ns against 5.8 ns.

## What is given up

- A switch costs 14 more instructions, about 2%.
- A draw from `ThreadLocalRandom` keeps the 7 or 8 instructions that the dropped ideas would save.

## What would reopen it

- The layout drops fields that no reachable code reads. Then the seed field costs nothing elsewhere.
- Java threads run at the same time (issue 267). The slot then has to exist once for each OS thread.

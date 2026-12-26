# 0170: A half of concat runs no finisher once its reader has stopped

- Status: adopted
- Date: 2026-12-22

## Decision

When the reader of a `concat` has what it needs, a gatherer in either half that has not begun to finish runs no finisher. This is what the JVM does. `flatMap` always runs the finishers of its inner stream, as on the JVM.

`concat` tells the gathering stages of both halves what reads them, once for each traversal, through a virtual walk up each half (`Pipe.readByConcat`). Every program that calls `concat` pays for the walk, also one without a gatherer.

## Context

A finisher can print, throw or push more elements, so a program sees whether it ran. The documentation of `Gatherer` and `Stream.concat` does not say which finishers a `concat` runs. Probes on OpenJDK 25 settled the rule.

## Evidence

Issue 470. Text sizes are for optimized x86-64 programs. Instructions are from `perf stat`, three runs each, with matching sums.

| Version | `.text` of a `concat` program | Instructions per `concat` | Per element pulled | Programs without `concat` |
| --- | --- | --- | --- | --- |
| A field in the pipeline's state | +256 bytes | about 16 | 0 | pay for every pipeline |
| A loop with `instanceof` | +896 bytes | about 34 | 0 | nothing |
| A virtual walk where a half is started | +448 to +512 bytes | about 40 | about 3 | nothing |
| **A virtual walk in `push` and `cursor`** | **+704 bytes** | **about 66** | **0** | **nothing** |

- Ten million `concat` calls over 20 elements each took 2.0% more instructions with `forEach` and 0.6% more with `iterator`. One `concat` over 200 million elements took the same number as before.
- The file size of the measured `concat` programs did not change.
- The fixture `StreamGatherEnds` compares the finishers with the JVM's.

## What is given up

704 bytes and about 65 instructions for each `concat`, in programs that may have no gatherer.

## What would reopen it

A compiler that drops a field nobody reads, which would make the first version free for programs without gatherers, or a program in which the cost of many short `concat` calls matters.

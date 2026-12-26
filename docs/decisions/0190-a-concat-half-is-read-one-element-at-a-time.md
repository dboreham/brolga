# 0190: A half of a `concat` is read one element at a time

- Status: adopted
- Date: 2026-12-23

## Decision

A stream over a `Stream.concat` that can stop early reads each half one element at a time and passes every element on at once. The JVM lets one source element of a half give everything it gives before a stage after the `concat` sees any of it. So the actions of a program run in another order than on the JVM. The result is the same.

An iterator of a stream whose mapper threw keeps the elements that were given before the exception, where the JVM loses the first of them.

The status page lists both.

## Context

Issue 623 made the order of stage actions follow the JVM where the JVM's order costs nothing. The documentation of `java.util.stream` promises no order for the actions of different stages.

## Evidence

A prototype held what one source element gives, in the object stream alone. It ran on 2026-12-23, against the JVM of OpenJDK 25.

| Program | Now | Holding | JVM |
| --- | --- | --- | --- |
| `flatMap` of 10,000,000 elements in a half, then `anyMatch`: peak memory | 5.1 MB | 436 MB | 272 MB |
| The same: time | 0.11 s | 0.42 s | 0.28 s |
| `flatMap` half, 2,000 runs over 10,000 elements | 0.227 s | 0.355 s | not measured |
| Plain half, the same | 0.196 s | 0.413 s | not measured |

- `concat(Stream.of(1).flatMap(x -> Stream.iterate(…)), …).findFirst()` returns at the first element here. On the JVM it had read 2,000,000 elements when the probe stopped it.
- `tests/probes/StreamOrderMatrix.java` runs 30,000 random pipelines. No result differs from the JVM, and 1,660 differ in the order of actions because of a `concat`.

## What is given up

A program whose stage actions have side effects can see them in another order than on the JVM, when its pipeline has a `concat` and can stop early.

## What would reopen it

- The JDK documents an order for the actions around a `concat`.
- Someone finds a way to match the order without holding elements.

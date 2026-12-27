# 0087: A built program has no default heap limit

- Status: declined (a default limit of a quarter of physical memory, as the JVM has); amended by 0234, which takes a container's limit as the maximum
- Date: 2026-12-11

## Decision

A built program's heap grows until the operating system refuses memory, like any native program. A limit is set at build time with `--max-heap` or when the program runs with `BROLGA_MAX_HEAP`, so a program moves to a larger or smaller machine without a rebuild. With no limit, `Runtime.maxMemory()` returns the machine's physical memory (issue 142).

The JVM's default of a quarter of physical memory is not copied. The owner's reasoning: that default exists so a JVM shares a machine politely with other software, and a JVM's collector lets the heap fill to the limit before it works hard. Neither reason carries over to a single native program, and whoever needs a limit can set one.

## Evidence

- `--max-heap` and `BROLGA_MAX_HEAP` are covered by differential tests (`differential.rs`, the heap limit tests), including the run-time override.
- With no limit, `maxMemory()` first returned `Long.MAX_VALUE`, which made `(int) (maxMemory() / 8)` negative on every machine. Physical memory was chosen as the value that is true and finite.

## What is given up

- `maxMemory()` is four times the JVM's default figure on the same machine. Arithmetic such as `(int) (maxMemory() / 8)` goes negative above 16 GB of memory here, where on the JVM it does above 64 GB.
- A program with a leak, or one that sizes a cache from `maxMemory()`, can push the machine into swap or be killed by the kernel, where the JVM would throw `OutOfMemoryError` at a quarter.
- The heap can exceed the reported figure when the machine has swap.

## What would reopen it

A report of a real program that misbehaves without the quarter limit, or a cgroup memory limit that the runtime should honour as its default (the processor count already reads cgroup limits, issue 143).

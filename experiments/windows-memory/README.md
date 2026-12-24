# Memory on Windows

Linux gives a mapping memory when a page is first touched, and the runtime relies on that: its
heap blocks and task stacks "cost nothing until touched". Windows separates the two steps. A
page must be committed before use, and committing counts against the system's commit limit
(memory plus page file) at once, though it takes no physical memory until touched.

## Measured

2026-12-23, Windows 11 build 26300. `mem.c` runs a program and prints its peak working set
(physical memory) and peak commit charge. `T.java` holds the workloads.

| Workload | Working set | Commit, every mapping committed whole | Commit, stacks grown on demand |
| --- | --- | --- | --- |
| Hello | 7.3 MB | 3.7 MB | 3.7 MB |
| 100 threads asleep | 7.7 MB | 130.9 MB | 7.5 MB |
| 2000 threads asleep | 16.0 MB | 2548.9 MB | 80.1 MB |
| 200 arrays of 1 MB, kept | 8.3 MB | 205.1 MB | 205.1 MB |
| 3 million short-lived objects | 8.5 MB | 4.9 MB | 4.9 MB |

Physical memory was never the cost. The commit charge of a task stack was: about 1.3 MB for
each thread, whatever it used.

## Stacks

A task stack is now laid out as Windows lays out a thread's own: addresses for all of it,
memory for the top 32 KB, and a guard page below (`map_stack` in
`crates/brolga-winposix/src/memory.rs`). The task switch already moves the thread's record of
its stack with each switch, so Windows grows a task stack as it grows any stack: touching the
guard page commits it and guards the page below.

That needs every page touched in order. Rust code already probes its large frames. Compiled
Java code did not, so an object for Windows is built with inline stack probes, which a frame
larger than a page runs (`windows_flags` in `crates/brolgac/src/codegen.rs`). Linux and macOS
objects are unchanged.

`D.java` checks it: eight threads each recurse 5000 deep, run 3000 frames with locals, and then
overflow and catch `StackOverflowError`, as does the main thread. Its output matches the
JVM's, also with a collection forced on every allocation.

## The heap

The heap is still committed as it is mapped. An array of 1 GB that is never touched costs 1 GB
of commit and no physical memory. A JVM commits its heap too, so this is left as it is.

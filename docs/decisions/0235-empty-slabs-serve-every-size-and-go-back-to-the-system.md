# 0235: Empty slabs serve every size, and surplus goes back to the system

- Status: adopted
- Date: 2026-12-25

## Decision

A slab stayed with its size class for the life of the program, so a program whose objects change size kept the memory of every phase (issue 812). Now a slab that a collection finds empty can serve another size class, and surplus slabs are unmapped.

- **Regions.** Ordinary slabs come from anonymous mappings of 1 MiB with fifteen positions each. The region's own header holds which positions are in use, so taking and giving back a position needs no other memory. Only a region without a slab in use is unmapped, as a whole, so nothing depends on what `madvise` promises on each system.
- **Pool.** Each size class keeps one empty slab. The others go to a pool. A collection releases slabs that have been in the pool for two collections, down to as many as there are slabs in use and at least 16.
- **Placement.** A slab starts at one of 64 offsets within its padded position, so that the first headers of many slabs don't share one cache set.
- **Same size.** A pooled slab that serves its old size again keeps the chain of free slots that the sweep built. Another size writes its slots anew, in steps (decision 0237).
- **Refusals.** When the system refuses memory, the pool is released before the allocation is tried again or a reserve is spent.

The heap limit counted the bytes of objects here, and not mapped memory. Decision 0234 changed that.

## Evidence

Each program on one core of an i9-13900HX, 30 runs after 3 warm-ups, with a heap limit of 128 MB and the same output from all runtimes and the JVM.

| Program | Before | Now | Peak memory before | Now |
| --- | ---: | ---: | ---: | ---: |
| Objects that change size in phases (`HeapPhases`, larger input) | 327.7 ms | 200.7 ms | 604 MB | 258 MB |
| `BenchEarlyPeak` | 19.06 ms | 16.21 ms | 15.9 MB | 12.3 MB |
| `MapBench` | 498.0 ms | 505.4 ms | 59.7 MB | 58.9 MB |
| Hello world | 1.41 ms | 1.29 ms | 3.1 MB | 3.1 MB |

- 10,000 collections with 32 full slabs take 47.9 ms in place of 53.7, and 200,000 with one slab 20.0 ms in place of 20.7.
- One mapping for each slab, without regions, made `BenchEarlyPeak` 5% and `MapBench` 4% slower. A profile found the time in system calls and in writing the free slots of a slab again.
- Without the 64 offsets, collections took more than 1% longer.
- The tests cover all pairs of sizes, every offset, an interrupted sweep and a refusal at each step. Fourteen of them pass under both of Miri's aliasing models.

## What is given up

- `MapBench` is 1.5% slower, and what is left of that is not explained.
- An unused position beside a slab in use stays mapped, up to fourteen in a region. A program can hold that much memory without using it.
- The first allocation reserves 1 MiB of address space. The memory in use doesn't grow.
- A stripped program is 4 KB larger.

## What would reopen it

A program that keeps much memory in partly used regions, a measured slowdown, or a collector that moves objects.

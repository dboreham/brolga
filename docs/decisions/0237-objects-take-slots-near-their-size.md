# 0237: Objects take slots near their size, and a slab is prepared in steps

- Status: adopted
- Date: 2026-12-26
- Issue: #875
- Supersedes: 0013

## Decision

The heap has 18 slot sizes in place of 10. New are 24, 40, 56, 80, 136, 272, 520 and 2,048 bytes. A slab of 64 KiB is no longer written whole when it is taken: 16 KiB of slots are prepared at a time, as they are needed.

- **The prepared part.** Each slab records how many of its slots are prepared. Sweeps and every other walk stop there, because the rest holds whatever the memory held before.
- **One tail for each size.** Only the newest slab of a size can have an unprepared tail, and it is prepared further before another slab is taken. A slab in the pool is always prepared whole.
- **The reserve** for reporting that memory ran out has a block for every slot size and six more: 24 blocks of 64 KiB, before 16. A block stays with the size that takes it.
- **The link name** of the allocator's state is `JRT_GC_ALLOC_V4`. It changes with the table of slot sizes, because generated code holds indices into the table.

## Context

The heap limit is to cover all memory that the heap takes (#875). With 10 sizes an object of 24 bytes with its header took a slot of 32, so ordinary programs would have fitted 30 to 40% less into the same limit.

## Evidence

Each program on one core of an i9-13900HX, 30 runs after 3 warm-ups, with the same output from all builds and the JVM. The new sizes come from a count of all allocations in the seven programs.

| Program | Peak memory before | Now | Time before | Now | Instructions |
| --- | ---: | ---: | ---: | ---: | ---: |
| `HeapPhases` | 258,516 KiB | 173,260 KiB | 240.9 ms | 209.8 ms | −0.1% |
| Hello world | 3,196 KiB | 3,072 KiB | | | −4.7% |
| `ArrayWindows` | | | | | −3.3% |
| `GraphChurn` | | | | | −1.0% |
| `MapBench` | | | | | −0.7% |
| `TextParse` | | | | | −0.4% |
| `BenchEarlyPeak` | | | | | −0.2% |

- Each new size was taken out alone. Without 272 or 520, `HeapPhases` peaks above 213,000 KiB. A program that keeps 40 MiB of objects of one size needs 7 to 42 MB less with the size that fits them.
- With all slabs written whole, the finer sizes made programs slower, because each collection swept more slots that were never used. Steps of 1 KiB cost `HeapPhases` 5.4% more instructions and steps of 4 KiB 1.0%.
- Compile time doesn't change (at most 0.02% of the instructions).
- The collector's tests pass under both of Miri's aliasing models.

## What is given up

- An object without a field counts 16 bytes and takes a slot of 24.
- Between the sizes above 520 bytes the steps stay coarse.
- The reserve takes 512 KiB more address space.

## What would reopen it

A program that is slower with these sizes, or a count of allocations in real programs with a common size that fits none.

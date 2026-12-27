# 0234: One heap maximum covers all heap memory, and a container's limit sets it

- Status: adopted (amends 0087, 0094, 0099 and 0235)
- Date: 2026-12-26
- Issues: #875, #814, #947

## Decision

**What the maximum covers.** The heap maximum bounds the memory the heap holds: regions of slabs with their unused parts, large objects, the reserve for errors, and the collector's tables. Before, it bounded the bytes of live objects. Program code, stacks, native segments and the runtime's other buffers are outside it.

**Where it comes from.** `--max-heap`, `BROLGA_MAX_HEAP` and `-Xmx` in `JAVA_TOOL_OPTIONS` set it, as before. Without them, a container's memory limit (cgroup v2, the tightest on the way to the root) sets it, less 16 MiB and a tenth of the limit, and at least half the limit stays for the heap. The file is read at the first collection or at the first question about memory, so a small program reads nothing. Without a limit anywhere there is no maximum.

**The reserve belongs to errors.** 24 blocks of 64 KiB are part of the maximum, and only the runtime's error scopes take from them. What such an object used goes back to the reserve when it dies, large traces included. An ordinary object never gets that room. A program that keeps the errors it catches can use the reserve up. Further errors then take memory past the maximum, as long as the system gives it, and that memory stays with errors as well.

**Before a refusal** the heap collects once, returns empty slabs and whole regions, and shrinks its tables. An error that fits a free place of the reserve is made without a collection.

**Freed blocks.** The C library keeps the freed blocks of large objects and tables below its heap's last live block, and a container counts them. Under a maximum the runtime counts what it has freed. When new memory beside that would pass the maximum by more than a sixteenth, it asks the library how much it holds free (`mallinfo2`), and has it give that back when it is too much (`malloc_trim`). Both are glibc only.

**Large blocks on macOS.** Its C library keeps freed blocks above 2 MiB resident. When their sizes differ, nothing bounds their sum, and no call that was tried gives them back. So on macOS the runtime maps each block above 2 MiB itself and unmaps it when it is freed, for large objects and for native segments. Nothing is kept for reuse, and such a block doesn't count as freed.

**Starting a thread** under an address-space limit is refused while less than 2 MiB would be left for the heap. Otherwise a program could catch the refusal and then fail to report it.

**`Runtime`'s questions.** `maxMemory()` is the maximum, or physical memory without one. `totalMemory()` is what the heap holds, at most the maximum. `freeMemory()` is the ordinary part of it less the bytes of objects, garbage included. All three read counters.

## Context

A program with a maximum of 64 MiB could hold several times that, because the parts of slabs that no object used weren't counted: 1.65 times for arrays of 600 bytes and five times for a program whose object sizes change. And a program in a container without a setting grew until the kernel killed it.

The first design held mapped memory to a container's limit only, and left `--max-heap` counting objects. The owner chose one meaning for both.

## Evidence

- Peak memory of a program that keeps 10,000 errors: JVM 48.9 MiB, this 10.2 MiB. With traces of 1,024 frames and 8 KiB of filler: 49.9 and 8.5 MiB.
- Without a maximum, three programs that mostly allocate run within 0.02% of the instructions before, and hello world at +0.2%.
- A collection of a wide heap takes 1.40 times as long at 95% of a 64 MiB maximum, because the worklist is kept small there and the heap is read again. At 50% it takes 1.01 times as long. A deep heap is unchanged.
- An independent review looked for memory that is given back or handed out twice and found none. Its model test ran 2.3 million allocations with every live object's bytes checked, and found the three faults planted for it. It found a collection for every exception on a full heap, a walk over the heap in `freeMemory()` and the kept blocks of the C library. All three are fixed, each with a test.
- Five programs that drop large arrays or interned strings and then fill the heap with something else finish in a container of 300 MiB, with 174 to 246 MiB resident at the end. A first version of the rule for freed blocks followed only the sizes of the blocks, and three of the five were killed.
- Twenty exceptions from 20 calls deep on a full heap of 512 MiB cost one collection. A first version of this change collected for each of them, which took 205 ms. Before this change such an exception took 2 µs.
- In a container of 300 MiB, a program that drops 160, 170 or 180 MiB of arrays and then builds small objects ends normally with at most 206 MiB resident. Without the count of freed blocks the kernel killed it (exit 137).
- On macOS 27.2, a program that drops 399 arrays of up to 40 MiB peaks at 89 MiB instead of 2,430, and with arenas at 44 instead of 2,391.

## What was declined

- A reserve that ordinary objects may use when the system refuses memory. After a few errors nothing is left for the next one.
- Exact counting of tables between collections. They are sampled at each collection and when the slab list grows, so the maximum holds to a few percent.
- cgroup version 1, and `memory.high`, which slows a program down and doesn't kill it.

## What is given up

- Objects get less of a given maximum than before: about a tenth less at 64 MiB, more at small maxima and for the smallest objects. A program that just fitted may need a larger setting.
- A maximum smaller than the reserve, one region and the first tables is refused at the start.
- Errors that a program keeps can pass the maximum.
- glibc gives back whole pages only. A program that drops every other array of 4 to 8 KB, or as much interned text, and then fills the heap with small objects can hold about a third more than its maximum. A container of 300 MiB killed such a probe.
- Asking glibc takes longer the more free blocks it has. With 89,000 of them a question took up to 8 ms. In ordinary programs a thousand questions take less than 1 ms together.
- On macOS a program that makes large arrays of one size again and again pays about 70 µs more for each of 2 MiB and 140 µs for each of 4 MiB, because every page is new.

## What would reopen it

A container that kills a program below its maximum, or a program that needs a much larger setting than on the JVM.

On macOS, a real program that suffers from the new pages. Keeping one mapping for the next block would be the first thing to try, with that program as the benchmark.

# 0212: A loop's bounds are tested once, before a copy without checks

- Status: adopted
- Date: 2026-12-24
- Issue: #711

## Decision

An innermost loop without calls, of at most 200 operations, whose counter runs one way against a bound that doesn't change, is compiled twice. The copy has no bounds checks. A few tests before the loop choose the copy when none of its accesses can fail. Otherwise the loop runs as written, so exceptions, stop signals and the state they leave are the program's own.

Before that, an access that completed proves its index for later accesses to the same array with the same index.

## Measured

i9-13900HX. `WhySlow` clears the bits of one `long[]` that are set in another, 1,563 words:

| | Time | Instructions per word |
| --- | --- | --- |
| Before | 1,255 ns | 22.5 |
| Later accesses to the same array | 925 ns | 18.5 |
| And the copy | 675 ns | 12.4 |
| JVM without vector instructions | 421 ns | |
| JVM | 138 ns | |

- `BitSet.andNot`, `or`, `xor` and `and` take 34 to 49% fewer instructions.
- Compiling takes more instructions: hello world 0.9%, exp4j 1.1%, snakeyaml 1.6%, nbody 2.4%, all built in one folder. Another folder alone can shift such a count by about 1%.
- The code of four programs grows by at most 0.07%.

## Design that was not taken

The range could end at the shortest array instead, with the checked loop for the rest. It helps only a loop that is about to throw or that leaves early, and counting down needs a second form of it.

## What is given up

- A range that ends past an array runs with its checks from start to end.
- A function with copied loops needs more registers. `BitSet.cardinality`, inlined beside such loops, takes 1.8% more instructions.
- A loop with a call, or with an index such as `a[off + i]`, keeps its checks.

## What would reopen it

- A measured program whose hot loop is refused for a call, for its index or for its size.
- Unrolling. By hand, four elements a pass took another 37% off this loop, and it would start from this copy.
- Vector instructions for such loops.

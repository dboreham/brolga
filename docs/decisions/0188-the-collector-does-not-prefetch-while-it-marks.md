# 0188: The collector does not prefetch while it marks

- Status: dropped after measurement
- Date: 2026-12-23
- Issue: #378

## Decision

Marking reads the header of each object as soon as it finds a reference to it. A ring that holds references back for a moment, so that their headers can be fetched into the cache first, is not adopted.

## Context

A collection stops the program while it marks, and on a large heap most of that time is spent waiting for memory. The ring held 32 references in front of the header test. A reference had its header prefetched when it entered and was marked when it left. The mark stack and its rule that a push may fail stayed as they are, and nothing new was allocated.

The rule fixed before building was that small heaps don't get slower, a linked list loses at most 2%, and the gain is clear.

## Evidence

Measured on one pinned core against the same runtime without the ring. The same binary moves by up to 25% between runs on that machine, so differences below 5% count as noise unless the ranges separate. AArch64 was only compiled.

| Collection time | Change with a ring of 32 |
| --- | --- |
| Tree of depth 22 | −23% |
| Array of 10 million objects | +2 to +3% |
| Linked list, 1 and 10 million | about +3% |

| Longest collection of the frame loop | Without | With |
| --- | --- | --- |
| 8 MB live | 1.51 ms | 1.56 ms |
| 50 MB | 11.19 ms | 11.09 ms |
| 200 MB | 48.49 ms | 45.26 ms |

| Whole run, a tiny heap collected often | Without | With |
| --- | --- | --- |
| Array of 10,000 | 24.69 ms | 27.27 ms |
| List of 1,000 | 28.57 ms | 30.30 ms |
| Tree of depth 13 | 96.33 ms | 93.25 ms |

- Depths from 4 to 64 were tried. The tree's gain is steady from 32 on, and the list's loss does not depend on the depth.
- The list loses the same without the prefetch instruction, so the trip through the ring is what costs.
- Two ways past the ring made lists 11 to 12% faster than today. Each lost 10% or more of the tree's gain or slowed the array.

## What is given up

About a quarter of the marking time on a heap that is mostly large trees, and about 7% of the longest pause of the frame loop at 200 MB.

## What would reopen it

- A ring that is used only when the last collection found a large live heap. Small heaps would keep today's loop. This was not tried, and it would not help a large list.
- A real workload that is mostly large trees.

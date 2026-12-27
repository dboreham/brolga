# 0198: The collector does not sweep in pieces by default

- Status: dropped after measurement, for every build
- Date: 2026-12-23
- Issue: #378

## Decision

A collection sweeps the whole heap before the program goes on. Sweeping 8 KiB at a time as the program allocates is not adopted for every build. It stays a candidate for a mode that asks for short pauses (decision 0186).

## Context

Decision 0025 dropped a sweep of whole slabs on demand and named pieces smaller than the L1 cache as a reason to reopen. Such a sweep also takes most of its work out of the stop, which #378 wants. The rule fixed before building was that it goes into every build only if the programs of 0025 lose at most 1%.

An allocation that finds no free slot sweeps at most 64 pieces and then takes a new slab. A new collection first finishes the open sweep. Large objects and the table of interned strings are still swept in the stop.

## Evidence

Medians on one build machine against the same runtime without the change. The machine has two speeds, so small differences are noise. Output and the number of collections were the same everywhere. The figures for 200 and 800 MB come from an earlier form of the sweep loop, which timed the same on the programs where both ran.

| Frame loop | Longest stop | Longest step | Whole run |
| --- | --- | --- | --- |
| 8 MB live | 1.58 → 1.28 ms | 2.10 → 1.97 ms | 6 to 7% slower |
| 50 MB | 11.29 → 8.76 ms | 12.50 → 11.82 ms | 2 to 8% slower |
| 200 MB | 46.2 → 37.2 ms | −5% | |
| 800 MB | 175 → 124 ms | −14% | |

| Small heap collected often | Whole run |
| --- | --- |
| List of 1,000 | 27.9 → 31.6 ms |
| Tree of depth 13 | 89.9 → 106.4 ms |
| Array of 10,000 | 22.8 → 24.7 ms |
| `early-peak` | 23.7 → 21.1 ms |

- The step that collects also allocates, so it pays for part of the sweep itself. That is why the step shortens less than the stop.
- The list runs 18% more instructions, all in the sweep, with no more cache misses. Which ones is not known.
- `minimal-json` and `exp4j`, which lost in 0025, were not run. The frame loop had already missed the limit.

## What is given up

A longest stop that is 14 to 29% shorter, and about 11% of the run time of programs like `early-peak`.

## What would reopen it

- A mode for short pauses, together with marking in steps. The sweep has to leave the stop there.
- A loop over pieces that costs no more than the whole sweep on a small heap.

# 0044: The full verification run stays on a 32-core host

- Status: declined (a 64-core host), with a measured floor recorded
- Date: 2026-12-07

## Decision

`just verify` keeps running on 32 cores. A 64-core host of the same CPU model is not used by default, and the default thread counts in `scripts/guards/verify.py` (8 test threads per suite, 8 corpus jobs) stay as they are.

## Evidence

One rented 64-core host (AMD EPYC 9R45, the CPU with a compile-budget entry) ran the verification of main `77a070b` five times in a row. The first run was discarded as a warm-up. The 32-core figure is the same tree's warm run on a 32-core host of the same CPU model, taken the same evening.

| Host | Settings | Total | check | gc-stress | asan | miri | corpus-run |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 cores | default | 119 s | 118 s | 119 s | 119 s | 118 s | 91 s |
| 64 cores | default | 90 s | 85 s | 86 s | 85 s | 89 s | 80 s |
| 64 cores | 16 test threads | 97 s | 73 s | 73 s | 69 s | 97 s | 79 s |
| 64 cores | 16 test threads, 16 corpus jobs | 96 s | 73 s | 74 s | 69 s | 96 s | 81 s |
| 64 cores | 24 test threads, 16 corpus jobs | 106 s | 72 s | 72 s | 66 s | 106 s | 85 s |

- Twice the cores cut the run by 24%.
- More test threads shorten the three test suites and lengthen Miri, which then sets the total. The corpus run does not respond to the job count.
- The floor on this CPU is about 89 s, set by Miri and the corpus run. Neither scales with cores.
- At the spot prices of the day the 64-core host costs about twice as much per hour, so a run costs 47% more for 24% less time.
- The first run on a newly created host took 191 s on 64 cores and 218 to 231 s on 32. A disk made from an image reads its blocks on first use, and that outweighs the core count.

## Given up

- 29 seconds per verification run.
- A quarter less time in which a rented spot host can be reclaimed mid-run. Two reclaims happened on the evening of the measurement; each cost one rerun.

## What would reopen it

- Miri or the corpus run gets faster or is split, so that the test suites set the total again. Then more cores and more test threads would pay.
- Verification grows until its wall time on 32 cores passes the bound in design principle 10.
- The price ratio between the two sizes changes markedly.

# 0205: The null check still runs on functions it cannot change

- Status: adopted
- Date: 2026-12-24

## Decision

Issue 671 asked for a quarter less optimizer time. Three changes give 11% to 14%, and the rest is not built:

- A cached dominator tree is checked against the function in place, without a new copy of its blocks.
- The inliner looks up targets only for calls that have one.
- Removing local variables walks a function once.

Skipping the null check on functions that it cannot change is left for later.

## Evidence

| Program | Optimizer time before | After | Instructions of the whole build |
| --- | ---: | ---: | ---: |
| Hello world | 0.070 s | 0.061 s | −4.6% |
| exp4j | 0.133 s | 0.118 s | −5.0% |
| nbody-1 | 0.232 s | 0.203 s | −5.6% |
| `LockMapCollections` | 1.121 s | 0.994 s | −4.6% |
| snakeyaml-engine | 1.145 s | 0.984 s | −5.5% |

Times are the median of 7 runs on a machine that ran nothing else. 105 programs compile to the same bytes as before.

Per function, the null check does 30% of the passes' work, and 53% to 62% of that is in runs that change nothing. That is about 15% of the optimizer. [0041](0041-pass-skips.md) says why these runs can't simply be left out: the check reads facts about other functions, their results, their parameters and the fields they write.

Leaving out functions that are dropped later would save at most 3%, because a function is known to be unused only after inlining.

## What is given up

The other half of the goal, until someone records which function's facts each run has read.

## What would reopen it

A record of those dependencies, or a program whose build spends much more than a third of its optimizer time in the null check.

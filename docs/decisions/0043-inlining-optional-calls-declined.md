# 0043: Inlining `Optional.filter` and `Optional.or` at their gateway call site is not built

- Status: declined
- Date: 2026-12-07

## Decision

`Optional.filter` and `Optional.or` stay calls where the gateway's `keyFor` uses them. Three ways to inline them were measured and none is built:

- one more null-check run before the first inlining round, so the receiver is known non-null in time;
- raising the callee block limit (`MAX_CALLEE_BLOCKS`, 8) to 16 or more;
- raising the per-caller inline count (`MAX_INLINES_PER_CALLER`, 16) to 24 or 32, alone or with the first.

## Evidence

Each variant against main `6571e85` built from the same tree, in one session, both orders, with equal output checksums. Compile figures are instructions on hello, gateway, exp4j and nbody-1.

Why the calls are not inlined today: in the first round the receiver may be null, because the first null-check run uses no field facts; in the second round the callees have grown to 14 blocks.

| Variant | Compile | Run time, instructions |
| --- | --- | --- |
| Extra null-check run | +2.4%, +2.2%, +0.9%, +2.3% | gateway −1.8%, minimal-json −1.9%, exp4j −0.5%, Havlak +6.9% (+10.3% wall, peak 12.2 to 13.7 MB) |
| Block limit 12 | +1.7%, +3.2%, +1.1%, +3.6% | minimal-json −1.7%; does not reach `filter` or `or` |
| Block limit 16 | +15.2%, +9.2%, +8.8%, +9.0% | gateway −1.2%, Havlak −1.1%, minimal-json −1.7% |
| Block limit 24 | as 16, slightly more | as 16 |
| Extra run and count 24 | +4.9%, +3.1%, +3.4%, +4.1% | gateway −1.8%, minimal-json −3.0%, exp4j −1.2%, Havlak +6.8% (+8.6% wall) |
| Extra run and count 32 | not recorded | Havlak +6.3% (+9.8% wall) |
| Count 24 alone | not recorded | exp4j +1.9% (+5.3% wall), Havlak +3.6% |

- Block limit 16 alone exceeds the 5% compile budget.
- Havlak's regression under the extra run is all in the collector: the same 55 collections, each 8.1 M instructions against 5.2 M, 160.6 M in total. More data is live at each collection. The inlined callees themselves save about 160 M (`Vector.append` −70.8 M, `Dictionary.atPut` −41.0 M, `Dictionary.at` −32.2 M).
- Raising the count limit does not remove the regression. With 24 or 32, `findLoops` makes the same inlining choices as main and Havlak is still slower.
- Which objects stay live longer was not found. The runtime has no report of live bytes by class.
- Corpus scalar replacements under the extra run: 575 to 585; with count 24, 621.

## Given up

- 175,000 `filter` calls and 100,000 `or` calls per gateway run, about 1.8% of its instructions.
- 1.9% to 3.0% on minimal-json.
- No allocation is given up. The `Optional`s meet `EMPTY` at a join and `keyFor` returns its result (decision [0040](0040-scalar-replacement-through-joins-declined.md)).

## Not measured

- The variants against a main with the pass skips and the dominator-tree cache (decision [0041](0041-pass-skips.md)). Those lower the base, so the relative compile cost of an extra pass run is probably a little higher now.
- Sweeps of the callee operation limit.

## What would reopen it

- Havlak's growth in live data under the extra null-check run is explained and removed. A report of live bytes by class at each collection would find it.
- The inliner's limits get the measured study that decision [0030](0030-inline-deepest-call-first.md) says they lack, and it changes them.
- `keyFor` becomes inlinable into its callers, so that removing the `Optional`s becomes possible and the gain is allocations, not calls.

Decision [0213](0213-a-method-that-calls-nothing-has-a-larger-inline-limit-where-calls-run-often.md) raises the block limit only for callees that call nothing, where calls run often. It doesn't reach `Optional.filter` or `Optional.or`, because they call.

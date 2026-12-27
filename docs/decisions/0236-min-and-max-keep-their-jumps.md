# 0236: `min` and `max` keep their jumps

- Status: declined (a form of `Math.min` and `Math.max` without jumps on x86-64)
- Date: 2026-12-25

## Decision

`Math.min` and `Math.max` of `float` and `double` treat NaN and the two zeros in their own way, which x86-64's `minss` and `maxss` don't. Cranelift's code for them tests for "unordered or equal" and jumps. Issue 800 asked for a form without jumps. The code stays as it is. On AArch64 one instruction does it already.

A form for one constant operand was built as well. There a single `minss` or `maxss` gives Java's answer, unless the constant is NaN or the winning zero. It is not kept either.

## Evidence

Nanoseconds for each element of 4,096, medians of 5 runs on one core of an i9-13900HX. The range covers three forms built from two `minss` or `maxss` and bit operations.

| Loop | With jumps | Without |
| --- | ---: | ---: |
| `max`, random values | 0.58 | 0.79 to 1.06 |
| Running `max`, random values | 1.06 | 2.07 to 2.40 |
| `clamp` in a chain, random values | 2.92 | 3.98 to 4.89 |
| `max`, NaN and zeros mixed in | 0.80 | 0.79 to 1.06 |
| `max` of `double`, NaN and zeros mixed in | 1.00 | 0.66 to 0.93 |

The jumps are predicted unless NaN or equal values are mixed in at random, and every form without jumps makes a chain of dependent operations longer. Cranelift's own vector form took up to 9.3 ns in the chain.

Against a constant, `max(x, 0.5f)` went from 0.62 to 0.53 ns, and `min(max(s + a, b), 1f)` in a chain, on data with NaN, from 1.58 to 2.37. `maxss` also hands on a signaling NaN as it is, and Cranelift's code makes it quiet. Whether an operand is a constant depends on inlining, so an optimized build could print other NaN bits than an unoptimized one, which design principle 1 rules out.

## What is given up

- Up to 0.4 ns for each element on data with NaN and zeros in no order.
- About 0.1 ns for each `min` or `max` against a constant.

## What would reopen it

A gain on another x86-64 processor without the cost in chains. The report in issue 800 came from a Ryzen 9 7940HS, which was not measured again. Or a shorter form in Cranelift.

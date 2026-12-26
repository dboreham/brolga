# 0199: `equals` does not compare stored string hashes

- Status: dropped after measurement
- Date: 2026-12-23
- Issue: #655

## Decision

A string keeps its hash once it is computed. `String.equals` compares the length and the text only, and doesn't return early when two stored hashes differ.

## Evidence

One pinned core, two runs, in nanoseconds.

| | Text only | Hashes first |
| --- | --- | --- |
| `HashMap.get` that finds a copied key | 7.9, 9.6 | 10.0, 10.1 |
| `HashMap.containsKey` that finds nothing | 4.72, 4.84 | 4.78, 4.81 |
| `equals`, texts differ, both hashed | 4.62, 4.67 | 2.30, 2.34 |
| `equals`, same text, both hashed | 3.98, 4.14 | 4.48, 4.48 |

`HashMap` compares its own copy of the hashes before it calls `equals`, so the early return almost never happens there.

## What is given up

`equals` called directly on two different strings of one length that both have a hash would take half the time.

## What would reopen it

A program where such calls are a measured cost.

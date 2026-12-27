# 0013: Finer slab size classes above 512 B

- Status: superseded by 0237
- Date: 2026-12-05

## Decision

No size classes are added above 512 B.

## Context

The guess was that rounding large objects up to a coarse class wasted memory and caused extra collections.

## Evidence

An instrumented copy of `main` at `9d08a0a`, one run per program:

- Objects of 512 B or more die in the hundreds to low thousands per program, against millions of small ones.
- Their rounding waste is 0% of the total on gateway, Storage, exp4j and early-peak, 5% on Havlak and 23% on minimal-json (3.45 MiB over 150 collections).
- Rounding never changes the collection count: the trigger adds the requested size, not the slot size. It costs resident memory only.
- The waste sits in the small classes. The 96 B class wastes 17 to 25%; the 48 B and 64 B classes 4 to 12%.

## Consequences

The data points at two other changes, neither built: an 80 B class (resident memory only), and a smaller object header, since slab's 24-byte header is why it collects more often than the mark-region prototype did.

## What would reopen it

A program whose live data is dominated by objects between 512 B and the large-object limit.

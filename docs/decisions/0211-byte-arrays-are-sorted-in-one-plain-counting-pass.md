# 0211: `byte` arrays are sorted in one plain counting pass

- Status: two faster variants dropped after measurement
- Date: 2026-12-24
- Issue: #691

## Decision

`Arrays.sort(byte[])` counts each of the 256 values in one table and writes the array back value by value. Two changes that make it faster on long arrays are left out:

- four counting tables, filled in turn, so that equal neighbours don't wait for each other
- writing each block of equal values back with `System.arraycopy`

## Measured

i9-13900HX, best of 15 rounds, in a small benchmark of the loops alone:

| Change | 1,000,000 bytes | Short arrays |
| --- | --- | --- |
| Four tables | 1.49 → 1.05 ms | 256 bytes: 2.1 → 4.0 µs |
| Blocks with `arraycopy` | 1.48 → 1.08 ms | 4,096 bytes: 7.7 → 8.4 µs |
| Both | 0.95 ms | |

The JVM takes 0.32 ms for a million random bytes. Before #691 this library took 70 ms.

## What is given up

About half a millisecond per million bytes. Even with both changes the sort would take three times as long as on the JVM. Short arrays are the common case and stay faster.

## What would reopen it

A program that spends real time sorting long `byte` arrays, or counting loops that compile to vector instructions (#711).

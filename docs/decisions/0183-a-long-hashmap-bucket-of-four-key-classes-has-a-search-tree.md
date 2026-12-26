# 0183: A long HashMap bucket of four key classes has a search tree

- Status: adopted
- Date: 2026-12-23

## Decision

`HashMap`, and so `HashSet` and `LinkedHashMap`, keeps every bucket as a chain. Above 24 entries a bucket also gets a search tree, ordered by hash code and, for `String`, `Long`, `Double` and `UUID` keys, by `compareTo`. A program's own `compareTo` is never called.

`ConcurrentHashMap` does the same for its long chains, with a tree class of its own (`BinIndex`). `Hashtable` has no tree. It hashes a key once for each operation, as the JVM does.

## Context

Keys with one hash code made every operation walk the whole bucket (#580). Strings with one hash code are easy to make, so a program that fills a map from outside input could be slowed down on purpose. The JVM orders a long bucket by `compareTo` for every `Comparable` class.

`HashMap` promises no iteration order. Ours is bucket and then chain order (0005), and the tree doesn't change it.

## Evidence

Measured on an i9-13900HX, one pinned core.

| Case | Before | After | OpenJDK 25 |
| --- | ---: | ---: | ---: |
| 16,000 strings with one hash code, put and got | 1,215 ms | 15.5 ms | 11.9 ms |
| The same with a `Comparable` class of the program | 870 ms | 802 ms | 7 ms |

- On the JVM, 1,000 keys whose `compareTo` disagrees with `equals` were put in a map: it found 7 of them, and held 1,993 after equal keys were put.
- One reached call of `Comparable.compareTo` in `put` adds 12 to 45 KB to the measured programs other than hello world, since it keeps every `compareTo` in the program.
- Ordinary maps: at most 1.6% more cycles in thirteen benchmarks, medians of nine alternating runs. A map and an entry take the same number of bytes as before.
- Four planted faults were each found by two of the three new fixtures, one of which runs 144,000 random operations against a list of pairs.
- `ConcurrentHashMap`, 16,000 strings with one hash code: 1,103 ms before, 20.3 ms after, 58.7 ms on OpenJDK 25. `Hashtable`: 4,034, 1,111 and 891 ms.
- A program that does nothing but `ConcurrentHashMap` operations on ordinary keys takes 5% longer (370.0 and 388.5 ms, medians of 15). About 1.5% of that comes with any field added to the map.
- One tree class for both maps saves a program nothing in size. It costs `HashMap` 1.1 ms in the first case above and hello world 4 KB.
- A `hashCode` that emptied or grew the map made `get` and `remove` throw, and one that wrapped the change count while making the first index left a removed entry in the tree. Lookups now hash before they read the map, and every removal finds its entry again. `BucketIndexShape` checks the tree's balance and that lookups search it.

## What is given up

- Every program has 10 to 15 KB more code, hello world included, because the library itself reaches `HashMap`. Hello world's file grows from 1,000,800 to 1,017,184 bytes.
- Keys of a program's own class that share one hash code stay slow. Use this instead: a `hashCode` that tells the values apart, a `String` key, or a `TreeMap`.
- `ConcurrentHashMap` is 5% slower on ordinary keys, and a program that uses it grows by 8 to 16 KB.
- The tree code exists twice.
- A `Hashtable` with many equal hash codes stays slow, as on the JVM.

## What would reopen it

- A proof in the compiler that a class's `compareTo` returns 0 exactly when its `equals` is true.
- A real program whose own keys collide in large numbers.
- One entry type that `HashMap` and `ConcurrentHashMap` can share at no cost.
- A smaller structure that is as fast, or a way to leave the tree out of programs that never fill a map from outside.

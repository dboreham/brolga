# 0196: `WeakHashMap` iterates in its own order

- Status: declined
- Date: 2026-12-23

## Decision

`WeakHashMap` does not reproduce OpenJDK's iteration order. A program that needs an order uses `LinkedHashMap` or `TreeMap`, or sorts the keys.

## Evidence

- The documentation of `java.util.Map` says that some maps promise an order and others do not, and the one of `WeakHashMap` promises none.
- The fixture `WeakHashMapContract` differed from the JVM only where the output depended on the order.
- Entries leave the map when the collector clears their keys, so on a JVM too the order of what is left depends on when it runs.
- Matching the order would mean copying the layout of OpenJDK's table. `HashMap` does match it ([0005](0005-hashmap-iteration-order.md)), because programs print hash maps and their output has to agree.

## Consequences

A program that prints a `WeakHashMap` prints its entries in another order. Whether a view's iterator reaches a key that is added during the walk can differ too.

## What would reopen it

A program whose results depend on the order.

# 0203: A walk over a changed collection fails where the JVM's does, for additions

- Status: adopted
- Date: 2026-12-23
- Issues: #650

## Decision

When a program adds elements to a `java.util` collection during a walk, `ConcurrentModificationException` comes at the same point as on OpenJDK 25, where that costs little. This holds for `ArrayList` and its sublists, `LinkedList`, `Vector`, `PriorityQueue`, `HashSet`, `HashMap`'s views, `Hashtable` and the linked hash collections, for spliterators, streams and iterators.

These stay different, and the status page lists them:

- `TreeSet`, `TreeMap`'s views and `IdentityHashMap`'s views throw at the next element. A JVM finishes most of these walks first.
- `ArrayDeque`'s spliterator throws after an addition that a JVM doesn't notice, and its `forEach` and iterator throw at once, where a JVM's finish first.
- A walk over an `EnumSet` can see a constant added during the walk.
- After a removal, the elements visited before the exception can differ, because on a JVM they show how it stores its elements.

## Context

The documentation promises the exception only on a best-effort basis. Programs that catch it, or that change a collection in their last step, still see where it comes.

## Evidence

- Fixture `CollectionWalkChanges` compares `ArrayList` and its sublists, `LinkedList`, `Vector`, `Stack`, `PriorityQueue`, `HashSet`, `LinkedHashSet` and the views of `HashMap`, `LinkedHashMap` and `Hashtable` with OpenJDK 25.
- **Trees:** a program of 3 MB that streams a `TreeMap` grew by 12 KB when only the key set matched, and by 29 KB when all three views did.

## What is given up

- The same visited elements after a removal.
- The same point of failure for trees, identity maps and `ArrayDeque`.

## What would reopen it

- A program that depends on one of these.
- A way to check trees at the end of a walk that adds less than 5 KB.

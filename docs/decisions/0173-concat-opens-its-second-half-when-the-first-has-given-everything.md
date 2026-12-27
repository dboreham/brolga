# 0173: A pulled concat opens its second half when the first has given everything

- Status: adopted
- Date: 2026-12-22

## Decision

A `concat` that is read through `iterator` or `spliterator` opens its second half when its reader asks for more than the first half had. A reader that stops before that never opens it, with one exception. A `spliterator` opens it earlier when it is asked for its size or characteristics, and at its first `tryAdvance` when the second half reports a size. The JVM opens the source of the second half inside `Stream.concat`.

## Context

The documentation of `Stream.concat` does not say when the second source is opened. That of `StreamSupport.stream` says that a supplier is asked only after the terminal operation has begun. The JVM does not keep to that under `concat`, and this library does. Version 0.1.0 opened it late after a plain first half and early after one that ends in a `sorted`. In the second case it also read from it, so a second half that waits kept back elements that were ready (issue 558).

A program sees the difference in three ways:

- A supplier with a side effect runs later than on the JVM, or never.
- A collection behind the second half may change while the first half is read. The JVM throws `ConcurrentModificationException`. Here the stream gives the changed content.
- A second source that fails to open does so after the first half's elements. On the JVM `concat` itself throws.

## Evidence

Issue 558, probe `OpenWhen` on OpenJDK 25.

| First half | Case | OpenJDK 25 | 0.1.0 | Now |
| --- | --- | --- | --- | --- |
| plain | supplier, all read | `(opened) 1 2 8 9` | `1 2 (opened) 8 9` | `1 2 (opened) 8 9` |
| sorted | supplier, all read | `(opened) 1 2 8 9` | `(opened) 1 2 8 9` | `1 2 (opened) 8 9` |
| plain | list changed | `1 2`, then the exception | `1 2 7` | `1 2 7` |
| sorted | list changed | `1 2`, then the exception | `1 2` | `1 2 7` |

The fixture `StreamConcatPulled` compares the elements, their order, the close handlers and the stops of a pulled `concat` with the JVM.

A half that failed to open is opened again when the program reads on. Its supplier, or the `iterator()` of a program's own stream class, then runs more than once, and each read throws. A read that reported the end instead would hide the failure. A supplier stream without `concat` also asks again on the JVM. Asking only once was built and measured: it added about 1,400 bytes to every program with a `concat`, and was taken out.

**Binding at the call was built and dropped (2026-12-24, issue 610).** `concat` took the iterator and the size of each input's collection at once, so that a later change threw as on the JVM. An `ArrayDeque`, a concurrent queue, an emptied `Vector` and a program's own list each needed a rule of its own. After three rounds a review still found three defects:

| Program | OpenJDK 25 | With binding |
| --- | --- | --- |
| Reversed `ArrayDeque`, element removed after `concat` | `ConcurrentModificationException` | an extra `null` |
| `ArrayBlockingQueue`, element added, then `count()` | 4 | 3 |
| `AbstractList` of two elements | 2 calls of `get` | 3 calls of `get` |

It also ran a supplier whose half is never read. The documentation of `Stream.concat` says that later changes to a source "may not be reflected in the concatenated stream result", which leaves both behaviours open.

## What is given up

The JVM's order of opening, its exception for a second source that changes while the first is read, and its early failure for a second source that cannot be opened.

## What would reopen it

A real program that depends on one of these, or documentation that states the order.

# 0185: A referent is a field that the collector does not follow

- Status: adopted
- Date: 2026-12-23

## Decision

- `Reference.referent` is left out of the fields that the collector traces. The runtime keeps a list of every reference that a program constructs.
- One pass with the program stopped handles the references. It runs after marking, clears each reference whose referent is not marked, and sets those with a queue aside. Library Java moves them into their queues later, so the collector calls no Java and asks for no memory.
- `get()` and `refersTo` are calls into the runtime. IR verification refuses any other load or store of `referent`.
- A reference that is set aside is kept only while it or its queue is reachable.
- A program that constructs no reference links neither the pass nor its table.

This is the first step of issue 127. `SoftReference`, `Cleaner`, `WeakHashMap` and a `ReferenceQueue.remove` that waits are not part of it.

## Context

The optimizer may keep a loaded field in a register over a collection. For a referent that would bring back an object that the collector has freed. A runtime call and a rule in the verifier rule that out without a fact that every pass has to know.

## Evidence

Measured on 2026-12-23 on one pinned core, three runs, medians.

| Work | Cost |
| --- | --- |
| `get()` against a field load, 1,000 references | 5.05 ns against 4.78 ns |
| `get()` against a field load, 1,000,000 references | 5.40 ns against 4.50 ns |
| 1,000,000 live references in one collection | 1.9 ms more, of 13.3 ms |
| 1,000 live references in one collection | not measurable |
| Construction, against an object with one field | 11 ns more at 1,000 references, 7 ns at 1,000,000 |

- A program without references gets the same bytes from the new compiler, given the same library and runtime. The runtime itself grows by about 700 bytes.
- 14 planted faults, one at a time, are each caught by a test.

## What is given up

- `get()` costs a call where a JVM has a load.
- A chain of waiting references in which each one keeps the queue of the next can take the pass a time that grows with the square of its length. No program is known to build one.

## What would reopen it

- A measured program where the call in `get()` matters. A collector that marks in steps (issue 378) needs a barrier here anyway, and that barrier would allow an inline load.

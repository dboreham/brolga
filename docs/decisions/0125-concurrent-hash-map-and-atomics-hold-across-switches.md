# 0125: `ConcurrentHashMap` and the atomics hold across switches

- Status: adopted
- Date: 2026-12-13

This supersedes decision 0064, whose classes assumed one thread. Its iteration-order rule and everything else that does not concern threads stay as 0064 states them.

## Decision

- `ConcurrentHashMap` records which thread runs each computation. A write to a key that another thread is computing parks until that computation ends, then searches again. A write by the computing thread still throws `IllegalStateException("Recursive update")`. A compute function runs at most once per call.
- A cooperative search does not start again. It asks each mapping and each computation of the hash at most once, goes on over what was added during the callbacks, and takes no removed mapping as an answer. So it ends unless the callbacks keep adding keys of its hash or computations of it, and no answer comes from a map that changed under it.
- A conditional `remove` or `replace` holds its key while the value's `equals` runs, and other threads' writes to that key wait.
- `clear` waits for other threads' computations to end.
- The atomics already read, apply, compare and write only if unchanged, which is the JVM's compare-and-set contract. No code changed.
- In a program that can start no thread, all of this sits in folded `Threads.cooperative()` arms, and the map runs 0064's code.

## Evidence

- Fixture `ConcurrentMapYields` (test `concurrent_hash_map_stays_atomic_when_a_callback_yields`): a same-key wait, a second `computeIfAbsent` that waits and then sees the first one's value, a yield inside a key's `equals`, different keys computed at once, a conditional remove, and a lookup during growth. It matches the JVM in all modes.
- Fixture `AtomicRetry` (test `atomic_updates_keep_a_change_made_while_the_function_yields`) prints only what holds in every legal order. No atomic changed, so it passes on the old code too; it is regression cover.
- Cost: a program with no threads runs a `put` and a `get` in 1.5 more instructions than before (+0.4%, +3% time on `BenchLibrary map`); a program whose threads take turns, 80 more (+20%, +26% time on `BenchLibraryThreads map`).

## What is given up

- A lookup goes on for as long as other threads or its own callbacks add keys of its hash, or start computations of one.
- Two threads that each compute a key and, inside, write the other's key get the deadlock report. On the JVM the outcome depends on bin placement, and the documentation forbids such functions.
- 4 bytes per map for the number the next mapping gets.
- 0064's other given-up items still stand, except the last one ("these classes must be rewritten"), which this record does.

## What would reopen it

- Real OS threads.
- A measured starvation in a real program.

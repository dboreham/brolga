# 0117: `ThreadLocal` holds one value per thread

- Status: adopted
- Date: 2026-12-13

This supersedes decision 0050, which gave `ThreadLocal` one value while a program had one thread.

## Decision

`ThreadLocal` and `InheritableThreadLocal` keep values in an `Object[]` on each `Thread`, indexed by a number each instance takes. Inheritable values are copied through `childValue` when a `Thread` is constructed, unless its builder turned inheritance off. In a program without threads a cache on each instance, keyed by the count of started hooks, answers `get` without the array; a branch on `Threads.cooperative()` removes it from programs with threads.

## Context

Stage 4 of cooperative threads (decision 0090, issue 198) makes `Thread` public, so a program can have more than one thread and a `ThreadLocal` must keep a value for each.

## Evidence

Probe `InheritAtConstruction` (copy at construction, `childValue` only when the parent has a value, a stored null inherited, a removed value not). Fixtures `ThreadLocalsPerThread`, `ThreadLocalHooks`. `BenchThreadLocal`, against main `cd443ce`: the array alone cost 1.74x (`get`), 2.03x (`many`) and 1.73x (`inherited`); with the cache, 0.98x, 1.00x and 0.89x, checksums equal.

Fixture `InheritConcurrent` (test `inheritable_values_stay_per_thread_while_threads_take_turns`) orders every step with a shared turn counter. It shows each thread's value surviving switches, and a child copying its parent's value at construction after a change and after a `remove`.

## What is given up

A value whose `ThreadLocal` is unreachable lives until its thread ends (Q14), and in a program without threads the cache keeps the previous thread's value until the next access. Only memory use, weak references or a `Cleaner` can see either.

## What would reopen it

A program that drops many `ThreadLocal`s on a long-lived thread and runs out of memory for it.

## Amendment (2026-12-14, issue 286): `ThreadLocalRandom` draws from a generator per thread

`ThreadLocalRandom.current()` returns one object in every thread, as a probe shows OpenJDK 25 does across a platform and a virtual thread. In a program with threads, `Random.next` and `nextGaussian` send that object's draws to a `Random` held in a `ThreadLocal`; in a program without threads the branch folds away and the instructions run are those of before (15.28 G to 15.08 G on 400 M draws).

- Evidence: fixture `ThreadRandom`; test `thread_local_random_draws_are_not_changed_by_another_thread`, which fixes the entropy source and compares a run where two threads draw by turns with a run where they draw one after the other. Two planted faults each fail it.
- Given up: a draw in a program with threads costs 238 instructions against 59 (10.4 ns against 2.8 ns), and such a program that uses `Random` alone links `ThreadLocal`.
- Declined: overriding `next` in `ThreadLocalRandom`, which cost a program without threads 35% more instructions because `Random`'s own calls to `next` stopped being direct.
- What would reopen it: a program with threads whose profile shows the draw. The cheaper form is a seed slot the scheduler swaps with the task, a runtime change.

Open beside it, issue 290: a `ThreadLocal` instance's slot index is never reused, so a program that creates instances in a loop grows each thread's array (measured: 4.04 GB peak against the JVM's 114 MB for a million instances with a 1 KB value).

## Amendment (2026-12-14, issue 290): without threads a plain `ThreadLocal` holds its own value

In a program that starts no thread, a plain `ThreadLocal` keeps its value in a field of the instance and nowhere else, so the value is collected with the instance. Shutdown hooks are the only other threads there, they run one after another, and none runs again once the next has begun, so one field with the thread's number is enough. Whether a program can start a thread is decided for the whole program, so no value ever has to move. `InheritableThreadLocal`, and every `ThreadLocal` in a program with threads, keep the per-thread array described above.

- Evidence: test `dropped_thread_locals_do_not_keep_their_values` (fixture `ThreadLocalsDropped`, 4000 rounds of two dropped instances with 32 KB values under a 32 MB heap, compared with the JVM; it fails with `OutOfMemoryError` on the earlier library), and fixture `ThreadLocalsBeforeStart`. Peak memory for a million dropped instances with 1 KB values: 4.04 GB before, 9 MB after, 114 MB on the JVM. `BenchThreadLocal` runs the same instructions (11.80 G, 9.80 G, 12.00 G).
- Still given up, and open as issue 290: in a program with threads, and for inheritable values in any program, a dropped instance's values stay in each thread's array, and its index is never reused. Removing that needs weak references in the collector, or values kept on the instance and keyed by thread.

## Amendment, 2026-12-15: a plain `ThreadLocal` holds its own values (issue 290)

In a program with threads a plain `ThreadLocal` keeps its values in a table on the instance, keyed by thread id, with a one-entry cache for the thread that used it last. The table is rebuilt without the entries of ended threads when it fills. A dropped instance is collected with every thread's value. `InheritableThreadLocal` keeps the per-thread array.

- Evidence: tests `dropped_thread_locals_do_not_keep_their_values_in_a_program_with_threads` and `a_thread_local_does_not_keep_the_values_of_ended_threads` (fixtures `ThreadLocalsDroppedThreaded`, `ThreadLocalsEndedThreads`). A million dropped instances with 1 KB values peak at 7.5 MB against 4,037 MB before and 113 MB on the JVM. `BenchThreadLocalThreads` against main: 1.14x to 1.36x faster for a static instance, 1.29x for an inheritable one; programs without threads run the same instructions.
- Given up: a dropped `InheritableThreadLocal` keeps its slot and its value until the threads that hold them end, unless `remove()` is called (a million with 1 KB values: 4,115 MB against 113 MB on the JVM; `BenchThreadLocalDropped`, `BenchThreadLocalDroppedThreads`). A plain instance's value for an ended thread stays until the instance's table next fills. A program with threads links a different class record for `ThreadLocal`, so its bytes differ from before although its code is the same.
- Reopen when: weak references exist in the collector (also what `Cleaner` needs), or a program that drops inheritable instances in a loop runs out of memory (issue 348). With weak references, a thread could list its inheritable instances weakly and the instance could own its values.

## Amendment, 2026-12-23: an `InheritableThreadLocal` holds its own values too (issue 348)

Weak references exist now, so inheritable instances keep their values as plain ones do. A thread lists its inheritable instances weakly, and a new thread holds the values it inherits until it first runs. No per-thread array is left. `childValue` is called in the order in which the thread first stored the values. The JVM's order isn't specified.

- Evidence: a million dropped inheritable instances with 1 KB values peak at 7 MB, where they took 4.1 GB before. Fixtures `InheritListed`, `InheritConcurrent` and `InheritRoots` match OpenJDK 25.
- Given up: an ended thread's inheritable values stay until the instance's table next fills. A thread that hasn't run yet holds its inherited values strongly.
- Reopen when: a program holds many ended threads' values through one long-lived inheritable instance.

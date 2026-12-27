# 0222: A `Cleaner` runs on a daemon thread, and its collections wait until they pay

- Status: adopted. Amends 0204.
- Date: 2026-12-25
- Issue: 127

## Decision

`java.lang.ref.Cleaner` is library code on `PhantomReference`, `ReferenceQueue.remove` and a daemon thread. An action runs on that thread, or in the call of `clean()`.

- **The thread ends once the cleaner is unreachable and every registered action has completed**, also an action that another thread's `clean()` is running. OpenJDK 25 ends it only when a timed wait of about 60 s returns, and then even while such an action runs. The class documentation is followed.
- **`register` calls `Thread.yield()`** when the cleaner's queue holds a reference, so a loop that registers and never blocks still runs its actions.
- **The scheduler's collection for a waiting `remove`** (0204) depends on what else can wake a thread. When nothing will, it collects at once. When a timer, I/O or a signal wait will, it collects only once the program has allocated a quarter of its live heap, and at least 256 KiB, since the last collection.

## Evidence

Measured on x86-64 Linux, one run each.

| Case | Before | After | JVM |
| --- | ---: | ---: | ---: |
| 1 ms sleep over 100 MiB live | 18.3 ms | 1.08 ms | |
| Delay of an action, 64 KiB allocated in each 17 ms frame, median | | 18 ms | none ran in 100 frames |
| Delay of an action, 1 MiB allocated in each frame, median | | 1 ms | 406 ms |
| `register` and `clean`, together | | 35 ns | 42 to 70 ns |
| Memory of a live registration | | 113 bytes | |

- With a minimum of 1 MiB the median delay in the first case was 104 ms, because the ordinary collection came first.
- Four million objects registered and dropped in a loop without a yield left under 1 MiB of heap in use.
- The fixtures are `CleanerContract`, `CleanerCollected`, `CleanerExit`, `CleanerEnds`, `CleanerNeverBlocks` and `ReferenceRemoveAtRest`.

## What is given up

- An action comes later the more live data a program has. An idle program that allocates nothing runs none.
- A `remove` with a time limit can time out although its referent is dead.
- A loop that neither registers, blocks nor yields runs no action.
- Another thread can run during `register`.
- After many registrations were live at once, the set that holds them keeps its table: 8.8 MB after a million.

## What would reopen it

- A program that is hurt by late actions or by these collections.
- Java threads on several OS threads.

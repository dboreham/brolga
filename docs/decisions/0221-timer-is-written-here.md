# 0221: `java.util.Timer` is written here

- Status: adopted
- Date: 2026-12-24
- Issue: 735

## Decision

`Timer`, `TimerTask` and their queue are written for this project and not imported from TeaVM. A timer has one thread, started by its constructor, which waits with `Object.wait` and runs the tasks in the order of their times.

The timer's thread holds the `Timer` through a weak reference, so a timer that the program has dropped can end. Nothing wakes the thread when that reference is cleared, so it looks at least every 500 ms.

A `Timer` stays reachable until `schedule`, `cancel` or `purge` returns, so `new Timer().schedule(task, 0)` always runs its task. Tasks due at the same millisecond run in the order in which they were scheduled. The documentation leaves that order open, and the JVM's differs.

## Evidence

- TeaVM's `Timer` is built on the browser's timers. It starts a new thread for every run, where the documentation asks for one thread for each timer. It has no `purge` and no `scheduledExecutionTime`, and a task that was cancelled before it was scheduled can still be scheduled.
- An idle timer costs about 3 ms of processor time in 20 seconds, with 39 context switches.
- The fixtures `TimerTimes`, `TimerThread`, `TimerErrors`, `TimerCancels` and `TimerReach` compare the documented behaviour with the JVM.

## What is given up

- An idle timer wakes twice a second, and a dropped one ends up to 500 ms after the collection that finds it.
- The state of an idle timer's thread is `TIMED_WAITING`, where the JVM shows `WAITING`.

## What would reopen it

- A way to wake a thread when a reference is cleared, such as `java.lang.ref.Cleaner` (#127). The wait then needs no limit.

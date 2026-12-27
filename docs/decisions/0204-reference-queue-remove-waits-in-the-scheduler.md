# 0204: `ReferenceQueue.remove` waits in the scheduler, which collects for it

- Status: adopted. Amended by 0222.
- Date: 2026-12-23
- Issues: #127

## Decision

A thread in `ReferenceQueue.remove` waits in the scheduler like one that sleeps or parks. References are queued only when a collection runs, so the scheduler starts one for a waiting thread when all of these hold:

- a reference is registered with a queue,
- no thread can run,
- enough was allocated since the last collection for this thread to pay for one (0222), or the program would otherwise end with a deadlock report. In the second case it collects once.

Also:

- **A `remove` that nothing can end is a deadlock** and is reported as one (decision 0090).
- **In a program without threads,** `remove` collects, and then sleeps for its time limit or ends with the report.
- **`remove` reads its queue through a private method,** directly before it waits. An override of `poll` could let another thread fill the queue in between, and the wait would miss it. A JVM calls no override of `poll` either.

## Context

On a JVM a thread of its own queues the references after a collection. Here Java has one OS thread, and collections run when a program allocates. A thread that waits in `remove` allocates nothing, so without help it would wait forever.

## Evidence

- `ReferenceRemove`, `ReferenceRemoveIgnoresPoll` and `ReferenceRemoveIgnoresPollAlone` match OpenJDK 25 in the unoptimized, optimized and JIT runs, and with a collection at every allocation.
- With a call of `poll` put back in any of the three places, `remove_calls_no_override_of_poll` fails.

## What is given up

- While other threads only sleep and nothing allocates, a waiting thread isn't woken by a collection.
- Beside a thread that sleeps and allocates in turn, a dead object waits until the allocation pays for a collection (0222).

## What would reopen it

- A program in which these collections still cost noticeable time.
- Java threads on several OS threads.

# 0090: One OS thread runs all Java code through 0.1; threads are stacks the runtime switches between

- Status: adopted by the owner on 2026-12-11, for 0.1; to be revisited before 1.0
- Date: 2026-12-11

## Decision

Concurrency is cooperative on one OS thread. Virtual threads and platform threads are both stacks that the runtime switches between when a thread blocks, sleeps, parks or yields. `Thread.start` on a platform thread makes such a task; it does not throw. Real parallel threads are not built before 0.1.

The owner accepted this for 0.1 and expects to revisit it by 1.0.

## Context

The serverless target needs concurrent network calls, "through `Thread` or virtual threads, whichever is easier to build" (`PROGRESS.md`, Direction). Issue 157 asked which design gives that.

## Evidence

`docs/research/2026-12-11-serverless-concurrency.md`, with probes on OpenJDK 25.0.5.1:

- All five real handlers read fan out blocking calls and then wait for them. Three of the five use a fixed pool of platform threads, so refusing platform threads would reject them.
- Across 127 sample handler modules, at most five use any concurrency.
- A JVM limited to one carrier (`jdk.virtualThreadScheduler.parallelism=1`) ran locks, `wait`/`notify`, `sleep`, sockets and `HttpClient` correctly, and gave one interleaving in 40 runs of a yield-only program. So it can be the oracle for differential tests of the schedule.
- Estimated sizes, with no prototype: this design L; real threads XL, and they need this design's stack switching, parking locks and poller first.

## Consequences

- Blocking calls overlap. CPU work does not: two computing threads run one after the other, and `parallelStream` is sequential.
- A thread that spins on a flag another thread sets never ends, with no message. Calling `Thread.onSpinWait()` in the loop lets the other thread run. [Decision 0145](0145-cooperative-threads-keep-explicit-switch-points.md) records why the measured back-edge polls were dropped.
- A blocking call with no readiness form (regular files, name lookup) goes to a helper OS thread that runs no Java code, so "one thread runs Java code" stays an invariant of the collector, the allocator and the optimizer.
- The lock state is laid out so that a compare-and-swap fast path can replace the plain one later.
- The scheduler does not copy the JDK's quirks (a yielding thread starving a timer wake-up). Differential tests use programs whose output the JVM fixes.
- The one-thread implementations of `ThreadLocal` (0050), `Collections.synchronized*` (0053) and atomics and `ConcurrentHashMap` (0064) are replaced or given concurrent fixtures when a thread can start, as those records require.
- Structured concurrency stays refused while it is a preview API (decision 0046).
- This is a "use a JVM" case for programs that need parallel speedup or preemption, until real threads exist.

## What would reopen it

The owner's review before 1.0. Before that: the games target moving up, a serverless workload where parallel CPU work is measured to matter, or a measured back-edge poll cheap enough to remove the hang.

## Amendment, 2026-12-12: stage 2 (issue 196)

Stage 2 adds task stacks, the switch, and how a process with tasks ends. Nothing a `javac` program can reach starts a task yet; the entry points are reachable only from `jdk.internal.brolga.Tasks`, which the tests drive.

- **Java `main` stays on the OS stack** as task 0. The scheduler ends the process from that stack.
- **Each task has its own mapping:** one guard page, 16 KB of slack, the requested size and a limit margin of 256 KB. A finished stack goes back to a pool of 16. A refused mapping throws `OutOfMemoryError` before the task exists.
- **The shutdown hooks run as one task.** Tasks a hook starts are daemons.
- **Scheduler state is static, not thread-local,** so no thread-local destructor frees a stack another context is still running on.
- **A program with no tasks links no task code.** The runtime reaches tasks through a table of function pointers that compiled code hands it. A direct reference let the linker keep the task code in every program.
- **Measured** on the reference CPU, same session as `main`: a switch costs 42 ns in the scheduler's driver; the compile budget moves by at most 0.11%. The deepest write below a check stays inside the limit margin in debug, release and ASan builds on x86-64 and on a Graviton 4.
- **Reviewed** by one adversarial reviewer before the merge. Its five findings were low or informational; three became tests (`a_signal_runs_the_hooks_and_ends_with_its_status`, `tasks_without_a_start_report_none_live`, `a_large_checked_frame_widens_the_task_floor_and_overflows_cleanly`), one a corrected comment, and one (the stack bounds are not checked under Miri, because the switch is inline assembly) is left for stage 3.
- **Known difference, for stage 4:** after a signal, a ready `main` runs to its end before the hooks. The JVM on one carrier thread never resumes it.

## Amendment, 2026-12-12: stage 3 (issue 197)

Stage 3 adds monitors, `wait`/`notify`, class initialization across tasks, and a `Thread` per task. Tasks are still reachable only from `jdk.internal.brolga.Tasks`, but `wait`, `notify`, `notifyAll` and `Thread.holdsLock` are public.

- **A program's thread mode is decided by reachability.** A program that reaches `Tasks.start` or any of `Object.wait` (three forms), `notify`, `notifyAll` or `Thread.holdsLock` is cooperative; any other runs Java code on one thread, its `synchronized` compiles to null checks, and it links no task code. The library calls none of the four, so only the program's own code can make it cooperative. In the corpus 0 of 166 programs and 0 existing differential fixtures change mode; hello world does not.
- **Locks live in the header word** (decision 0110's amendment): thin locks by an inline path in compiled code, inflated ones in a scheduler table. The final exit hands the lock straight to the head of the entry queue (FIFO).
- **Locking must be structured.** The lifter refuses a method whose `monitorenter`/`monitorexit` are not paired on every path with a finding (`UnstructuredLocking`, issue 187); `javac` never writes one, and the corpus has none. An exit by a non-owner is then impossible and panics. `wait`/`notify` without the monitor throw `IllegalMonitorStateException`.
- **A held object is a collector root**, whether or not the code that holds it uses it again: every object with a monitor record is a task root, and when marking reaches fewer thin-locked objects than the tasks hold, the collector searches the heap for the rest. A collection-heavy loop inside one held lock runs 1.01x the time of the same loop with no lock.
- **Synchronized methods are wrapped in IR** after reachability, in cooperative programs only, and the wrapped functions are verified right after, in every build.
- **Class initialization has an owner.** A task that needs a class another task is initializing waits for it, without interrupt; a cycle across tasks is reported as a deadlock with status 1, where the JVM hangs.
- **Each task has its own `Thread`**, made on its first `Thread.currentThread()`: unnamed, virtual and a daemon, as a virtual thread is on the JVM.
- **Optimizer:** in a cooperative program no field is treated as stable across a call, and `monitorenter` counts as a call for load elimination.
- **Measured**: a program without tasks has the same instruction count as `main` on `BenchLocks`; in a cooperative program an uncontended lock and unlock costs 44 instructions (3.5x the one-thread form) and a recursive entry 318 (12.8x, a runtime call; an inline re-entry path is filed as a follow-up).
- **Known differences, for stage 4:** `Thread.interrupt` of a task already waiting does not end its `wait` (it sets the status; the JVM throws `InterruptedException`); a task's `Thread.toString` differs from the JVM's virtual-thread form.

## Amendment, 2026-12-13: stage 4 (issue 198)

Stage 4 makes threads public. `Thread.start`, `startVirtualThread`, the builders and `join` run each thread as a task on the one OS thread. A thread runs until it blocks, sleeps, joins, waits, parks, yields or calls `Thread.onSpinWait`; then the next ready thread runs, in FIFO order. No thread is preempted, so a thread that loops without one of those calls keeps every other thread from running, and a blocking read or write blocks every thread (owner decision 3).

Whether a program has more than one thread is a program fact: reachability decides it by whether `Thread.start0`, `LockSupport.parkFor` or `unpark`, or a monitor method reaches the task runner. `jdk.internal.brolga.Threads.cooperative()` asks it, and `reach::prune` folds every branch on it; IR verification fails if a query is left. A second fact, `Threads.uncaughtNeedsThread()`, holds once a handler setter or `Thread.setName` is reachable, and keeps `Thread` out of programs that need neither. Hello world is unchanged in stripped size (1,107,296 bytes).

Stage 4 builds five choices that change what a program with threads does. The owner reviewed them on 2026-12-13: choices 1, 2, 4 and 5 are confirmed (1 with a plainer first line; 2 later the same day), choice 3 is a consequence of one OS thread and not a choice, and choice 2 is refined by [decision 0126](0126-a-signal-waits-inside-a-print-to-the-standard-streams.md): a signal waits while the thread is inside a print to a standard stream.

### 1. The deadlock report

- **Decision.** When every live thread waits and none can wake another, the program prints `Deadlock: no runnable threads` and one line per thread, `"name" #id` and what it waits for, then ends with status 1 and runs no hook. That includes a hook that called `exit`, as long as another thread still waits on something other than being stopped. When every remaining thread has stopped for good, the program pauses for good, as `Runtime.exit` documents.
- **Evidence.** Tests `the_deadlock_report_names_each_thread_and_what_it_waits_for` (monitor cycle, `wait`, join cycle with a self join, `park`) and `a_cross_task_initialization_cycle_is_reported_as_a_deadlock`, each compared with the documented text. The JVM waits for good in every case.
- **Given up.** A program that relies on an outside event the runtime cannot see, such as another process writing a file, to end a wait. No API here offers such a wait.
- **Reopen.** A wait that something outside the program can end, such as blocking I/O on a second OS thread.
- **Amended 2026-12-15 (issue 329).** With a hook registered and the shutdown not begun, the report is printed and the program then waits for a signal, at which the hooks run. See decision 0131's amendment.

### 2. A signal stops the polled thread for good (confirmed; refined by 0126)

- **Decision.** A signal that a thread's poll sees begins the shutdown and stops that thread where it is, keeping its locks. Threads that were ready, `main` included, run before the hooks (Q7). A hook that then waits for a lock the stopped thread holds gets the deadlock report.
- **Evidence.** `a_signal_runs_the_hooks_and_ends_with_its_status` (`ThreadSignals`: polled loop, `main` 1,000 frames deep, idle, overflow), `a_lock_held_when_a_signal_runs_the_hooks_keeps_its_object`, `a_hook_waiting_for_a_stopped_thread_s_lock_is_a_deadlock`.
- **Given up.** On the JVM a signal runs on its own thread and the interrupted threads keep running beside the hooks.
- **Reopen.** Threads on more than one OS thread.

### 3. Blocking I/O blocks every thread (a consequence, not a choice)

- **Decision.** A read or write that blocks blocks the one OS thread, and so every Java thread. It is listed on the status page (row "Threads").
- **Evidence.** The runtime has no I/O multiplexing; adding it is out of stage 4's scope.
- **Given up.** A program where one thread reads the console while others compute.
- **Reopen.** Demand for such programs, or threads on more than one OS thread.

### 4. FIFO hand-off by direct grant

- **Decision.** A released monitor goes straight to the first thread waiting for it, which then runs in FIFO order with the other ready threads.
- **Evidence.** Stage 3's monitor tests; part j's sleepers measurement.
- **Given up.** Barging, which the JVM allows and which can raise throughput.
- **Reopen.** A measured throughput loss on a contended lock.

### 5. Guard pages limit live threads to about 32,000

- **Decision.** Each thread's stack has a guard page; the kernel's mapping limit bounds live threads at about 32,000 on the default `vm.max_map_count`. A start beyond that throws `OutOfMemoryError: unable to create native thread`, as the JVM does at its own limit.
- **Evidence.** `TaskStartFail`; part j's 10,000 parked threads (peak resident set in the report).
- **Given up.** Millions of parked virtual threads, which the JVM supports.
- **Reopen.** A program that needs more, or growable stacks.

### The `yieldThenFill` test hook stays in the library

- **Decision.** `jdk.internal.brolga.TestHooks.yieldThenFill` and its native `yieldThenFill0` stay in `jstdlib`, bound by lowering to the runtime's test entry. No test-only runtime feature, and no native declared in a fixture class.
- **Why principle 11 holds.** `javac` compiles user code against the real JDK, which has no `jdk.internal.brolga.TestHooks`, so no program can name the class. Only the task fixtures reach it, through a shim compiled for the JVM side (`tests/fixtures/tasks/jvm/jdk/internal/brolga/TestHooks.java`). A program that does not call it links none of it.
- **Given up.** The runtime entry ships in every runtime archive, unreachable unless a fixture calls it.
- **Reopen.** A second test-only hook, or a way to declare a native in a fixture class without a finding.

## Amendment, 2026-12-14: choice 2 stops only in program code (issue 296)

Choice 2 now reads: a signal that a thread's poll sees begins the shutdown and stops that thread where it is, keeping its locks. A thread polls only in the program's own code, and inside library code it stops only where it waits (decision 0133). The 0126 regions are removed, because a print no longer polls. Evidence and cost are in 0133. Issue 302 asks whether the stopped thread should keep running beside the hooks, as the `Runtime` documentation says; until that is ruled on, choice 2 stands.

Choice 2 is reopened by decision 0135 (2026-12-14): the thread that sees the signal is to keep running beside the hooks. The text above describes the code until issues 325 and 326 are merged.

## Amendment, 2026-12-15 (decision 0135, stage 1, issue 325)

A compiled poll that finds the signal no longer stops its task. It begins the shutdown, yields, and returns. From the signal until the process ends every poll yields, so the hooks and the program's tasks take turns. A task still stops for good where the signal finds it waiting for input or output. A program that can reach `Runtime.addShutdownHook` runs as a program with threads (issue 300).

## Amendment, 2026-12-15 (decision 0135, stage 2, issue 326)

During the shutdown of a program with a hook, threads take turns of 10 ms at their own polls, and a ready hook goes first at the end of each turn. A blocking read, write or sleep then lets the other threads run while it waits. Before the shutdown, choice 3 stands as written.

## Amendment, 2026-12-23 (decision 0182, issue 163)

Regular files stay direct calls on the thread that runs Java. A helper thread makes a name lookup, the opening of a FIFO and a close with a positive linger.

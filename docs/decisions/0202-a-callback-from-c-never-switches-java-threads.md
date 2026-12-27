# 0202: A callback from C never switches Java threads

- Status: adopted
- Date: 2026-12-23
- Issues: #379

## Decision

`Linker.upcallStub` gives C a function that calls Java, on x86-64, with numbers and pointers as arguments and result. An address that C passes is a segment of the global scope with the size of its layout's target, and a misaligned one ends the program. Of a returned segment only the address is used, as on a JVM. All Java threads share one OS thread, and C's frames stay on that thread's stack until C returns. So another Java thread can't run while a callback is open. Agreed with the owner on 2026-12-23:

- **`Thread.sleep` in a callback pauses the whole program, and `Thread.yield` does nothing.**
- **A socket call or a name lookup in a callback holds the whole program too,** until the socket is ready, the answer is there or the time is up. A call that waits for another Java thread, such as a read whose sender is one, holds the program for good when it has no time limit. A read behind another thread's read of the same socket ends the program with a report.
- **What could never finish ends the program with a report.** That is a `join`, a `wait` or a park without a time limit, and a monitor or a class initialization that another thread holds. The same goes for `System.exit` with a hook, also beside threads that sleep or wait, and `ReferenceQueue.remove` with no time limit that a collection doesn't end. A timed `remove` lets its time pass.
- **A read or a write on a descriptor that doesn't block fails as it does outside a callback.** `Runtime.halt` is at once also when a stop signal is pending.
- **A stop signal during a callback waits until C has returned,** and the hooks run then. A second signal ends the program without the hooks and names the call, however much Java the callback runs meanwhile. Its polls don't count, and no call in it is held back or cut short for the signal. `addShutdownHook` and `removeShutdownHook` there throw, as on a JVM whose shutdown has begun.

And as consequences of how calls are recorded:

- **Each call to C in a program with callbacks records its Java frame.** A callback saves that record, and the collector walks from Java frame to Java frame. It never reads a frame of C, so C may be built without frame pointers.
- **A stub works only on the thread that called C, during that call.** C that uses one on a thread or a stack of its own, or after the call has returned, ends the program with a report. So does a stub whose arena has closed.
- **The record is valid only while C runs.** The record or the callback's `CSegment` is valid at every instant of a call to C, which the signal handler relies on. So there are a few instructions at a callback's entry and exit in which both are. When a handler of C's calls back just then, the walk passes over the interrupted callback, in which no Java runs. The runtime clears it before it takes a lock and restores it as its last step. So a callback from a signal handler of C's never waits for a lock of the runtime's that the code it interrupted holds. It runs whole or ends the program with a report, with one exception. The Java heap gets its memory from `malloc`, so a callback that interrupts C inside `malloc` or `free` can hang when it allocates. C must not call back from there, as it must not call any other function that isn't safe in a signal handler. A handler that interrupts Java itself is refused, where a JVM runs it.
- **`System.exit` in a callback ends the program with a report when a hook is registered,** and exits otherwise. An exception that leaves a callback ends the program as on a JVM, and with a hook the same way: a JVM runs the hook, and here the report says that it didn't run. In a callback inside a hook, `exit` ends with the report too. `Runtime.halt` ends the program at once, without hooks.

## Context

The JVM gives each Java thread an OS thread, so a callback there can wait for another thread. `sleep` and `yield` don't need another thread to finish, so a report for them would end programs that work.

A JVM starts its hooks at once when a signal arrives. Doing the same here would stop the thread that C runs on for good. A hook that stops the main loop and waits for it would then never return.

## Evidence

- `c_calls_back_into_java` compares results, nested calls, exceptions, traces and floating-point settings with OpenJDK 25. It runs unoptimized, optimized, as a JIT run and with a collection at every allocation.
- `a_callback_that_breaks_a_rule_ends_with_a_report` covers each refusal.
- `callbacks_take_and_return_addresses` sorts with `qsort` and a Java comparator, and `a_later_signal_ends_a_program_that_stays_in_a_callback` sends the signals.
- **Speed:** a callback takes about 39 ns on an i9-13900HX, OpenJDK's 21. In a program with callbacks, every call to C takes about 4 ns more. Other programs keep their speed and gain 1.5 KB of runtime code.

## What is given up

- Callbacks in which Java threads need each other.
- Callbacks from threads that C makes (#267).
- Hooks that start while C is still running.
- C that leaves a callback with `longjmp` isn't always noticed.
- AArch64 and structs, for now (#379).

## What would reopen it

- Java runs on several OS threads.
- A library that a game or a server needs calls back from its own threads.

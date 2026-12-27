# 0181: A later stop signal ends a program whose call to C has not returned

- Status: adopted
- Date: 2026-12-23
- Issues: #605, #379

## Decision

In a program with a shutdown hook, the first stop signal waits for a running call to C, because the hooks run on the thread that is in C. When C doesn't return, the next stop signal ends the program with that signal's status. It runs no hooks and prints which call it was waiting for.

- **A call to C records nothing.** The signal handler unwinds the stack to the first return address that the compiler listed as a call to C.
- **A count of polls** says whether Java ran since the signal before. If it did, the signal is handled as any other (decision 0133).
- **Loading a library counts as a call,** because its constructors can hang too.
- **Only programs that call C and can register a hook** link this.

## Context

Without this a program stuck in C could only be killed. The owner chose the rule for the two signals on #379.

## Evidence

- **Speed:** the path of a call is unchanged, a load and an indirect call.
- **What the walk finds:** calls through `pause`, `sleep`, `read`, a spin, a `qsort` callback, `clock_gettime`, `memcpy` and 40 frames of recursion, in C built with `-O2 -fomit-frame-pointer`.
- **Test:** `a_later_signal_ends_a_program_whose_call_to_c_has_not_returned` covers one signal in a long call, two in a call that never returns (in `main`, deep in the stack, in a hook, after `System.exit`, while loading), two with a return in between, and signals that land on a thread of C's.
- **Planted faults:** a count that is not raised and a signal that is not passed on from a thread of C's each fail that test.
- **Programs without calls to C** have the same instructions and symbols as before.

## What is given up

- C code built without unwind tables is not seen. The signal then waits as the first one does.
- macOS has no such watch yet.
- The handler calls `_Unwind_Backtrace`, which POSIX doesn't list as safe in a handler. The unwinder finds its tables through glibc's `_dl_find_object`, which is safe there and came with glibc 2.35. `libgcc_s` of GCC 16 imports nothing else for it. An older system goes through `dl_iterate_phdr`, which takes the loader's lock, so a thread of C's that holds the lock could hang the handler. The program can then only be killed, as it could without this decision.
- A signal that lands in the few instructions before or after `dlopen` or `dlclose` counts as one during the load.
- A hook stuck in C takes two more signals: the first waits for that call and the next ends the program.

## What would reopen it

- Java threads that are OS threads.
- Calls from C into Java. A C frame further down the stack then no longer means that the program waits for C, so the walk has to stop at the first frame of Java. Decision 0202 answers this for a program that makes stubs: where the unwinder finds no call, the watch reads it from the record. In such a program, a second signal in the few instructions between C's return and the clearing of the record counts as one during the call.
- A common C library built without unwind tables.
- A walk that is seen to hang or crash.

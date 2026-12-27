# 0094: On an exactly full heap, implicit exceptions are still built where the JVM throws `OutOfMemoryError`

- Status: adopted (a difference kept on purpose); the reserve is described in 0234
- Date: 2026-12-11; the behaviour dates from the runtime-limits phase and was recorded only in `PROGRESS.md` and the status note until now

## Decision

The runtime keeps a reserve so that an implicit exception can always be built. When the heap is exactly full, a null dereference, a failed bounds, division, cast, array-size or array-store check, and a second use of a class whose initializer failed, each throw the exception the language names (`NoClassDefFoundError` for the class). The JVM throws `OutOfMemoryError` at those points, because it cannot allocate the exception.

## Context

Building an exception, its message and its stack trace takes nothing from the system allocator, so the same holds under an address-space limit such as `ulimit -v`.

## Evidence

Fixtures `HeapLimit` and `SystemMemoryLimit`, and the test `system_allocator_refusal_throws_as_on_the_jvm`, pin what matches. The difference appears only when an implicit exception is raised with no free heap at all; the status note lists the sites. Reasoning: the named exception tells the program more than the JVM's answer does, and matching the JVM would mean giving up the reserve that makes exception delivery certain.

## Consequences

- A program that fills the heap exactly and then expects `OutOfMemoryError` from a null dereference sees `NullPointerException`.
- The "`OutOfMemoryError`" status row stays `partial` for other reasons: the `Requested array size exceeds VM limit` variant (issue 174) and runtime buffers the system allocator must grant (issue 175).

## What would reopen it

A program whose recovery depends on which error it gets there.

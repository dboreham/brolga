# 0193: `StackWalker` leaves out bytecode indexes and method types

- Status: declined; bytecode indexes and method types can be added later
- Date: 2026-12-23
- Supersedes: the `StackWalker` row of [0153](0153-the-0-1-library-bar-names-what-it-leaves-out.md)

## Decision

`StackWalker` is supported except for two members. Each one is a build finding.

| Left out | Use instead |
| --- | --- |
| `StackFrame.getByteCodeIndex` | `getLineNumber` |
| `StackFrame.getMethodType` | `getDescriptor` |

`Option.SHOW_HIDDEN_FRAMES` exists and adds no frames. The API documentation lets a JVM hide frames that are specific to its implementation, and the option shows them. Here there are none to show.

The library's own helper methods, whose names begin with `__jrt`, never appear in a trace or a walk. That holds in every program, so a trace doesn't depend on what the optimizer did.

## Evidence

Measured on 2026-12-23 against OpenJDK 25.0.5.

- The frame table records source lines and no bytecode indexes. An index for each call would split the frame chains that calls on one line share.
- The library has no `java.lang.invoke.MethodType`.
- With hidden frames shown, the JVM adds a frame for each call through a lambda or a method reference. Its class is named `Main$$Lambda/0x…`, and that name changes from run to run.

## Consequences

A walk with `SHOW_HIDDEN_FRAMES` lists fewer frames than on a JVM when a lambda or a method reference is on the stack.

A program that calls `getDeclaringClass` or `getCallerClass` carries a table with the class of every compiled method, and one that calls `getDescriptor` carries the descriptors. On a one-line program each table adds 12 KB to the file. A program that calls neither has neither table.

## What would reopen it

- A surveyed program needs a bytecode index. The index would then be recorded only in programs that ask for it.
- `MethodType` arrives with #437.
- A surveyed program reads hidden frames.

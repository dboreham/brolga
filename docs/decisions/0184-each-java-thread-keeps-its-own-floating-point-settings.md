# 0184: Each Java thread keeps its own floating-point settings, and number text ignores them

- Status: adopted
- Date: 2026-12-23
- Issue: #619

## Decision

- A switch between Java threads saves and loads the floating-point control bits: the rounding mode, flush-to-zero, denormals-are-zero and the trap masks. The status flags stay as they are.
- A new thread and each shutdown hook start with the settings of the process. A virtual thread has its own.
- A library's constructors change the settings only as far as on OpenJDK.
- The text of a number, the number a text names, and `Math.sin`, `cos` and `tan` are rounded to nearest under every setting.

## Context

Calls to C (0180) let C change settings that every Java thread then computed with. A JVM gives each platform thread its own.

## Evidence

Probes on OpenJDK 25.0.5.1:

- Threads and hooks get the default MXCSR. They inherit the x87 control word from the thread that starts them. Virtual threads share their carrier's settings.
- Loading a library undoes a changed rounding mode and denormals-are-zero, and keeps any other change (42 cases).
- `parseDouble` returns a neighbouring value for 20 to 45% of inputs in a directed mode, and doesn't return on some input under denormals-are-zero.

Before this change, brolgac's `tan(1.5707963267948963)` was 3.96e11 in a directed mode, for 3.53e15.

Cost, i9-13900HX, one core, 30 alternating runs: a switch takes 0.75% longer when both threads have the same settings and 3.2% longer when they differ. Parsing and printing numbers show no difference.

## What is given up

- A new thread's x87 control word, virtual threads, parsing, `rint`, and `sin`, `cos` and `tan` in a directed mode differ from a JVM. The status page lists them.
- A program that parses a number is one page (4 KiB) larger.
- A result can be reused across a call to C that changes the mode (#642), and `fma` of doubles is wrong in directed modes (#643).
- A C function can see a status flag that another thread raised.

## What would reopen it

Java threads on several OS threads, calls from C into Java, or a program that needs a JVM's x87 inheritance.

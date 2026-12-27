# 0246: Whether exact VarHandles exist is a program fact

- Status: adopted
- Date: 2026-12-27
- Issue: #915

## Decision

An access through a `VarHandle` that a program finds at run time gets the path for handles with exact behaviour only when the program can reach `VarHandle.withInvokeExactBehavior`. The answer is a program fact, like whether a program can start a thread. It counts every way to reach the method: a direct call, the library, a callback, a method reference, a method handle and a computed lookup.

One fact holds for the whole program. The compiler doesn't look at which handle reaches which access.

## Context

Every such access had two paths. The second throws when the handle is exact and the types differ. Most programs never make an exact handle.

## Evidence

Measured on 2026-12-27 on an i9-13900HX with release compilers, three runs each. The program has 20 classes of 40 fields and uses `get`, `set` and `compareAndSet`.

| | Before | After | |
| --- | --- | --- | --- |
| Compiler instructions | 46.0 G | 26.5 G | 42% fewer |
| Peak memory of the compiler | 727 MiB | 481 MiB | 34% less |
| Binary | 11.9 MB | 6.4 MB | 47% smaller |

- The largest `VarHandle` fixture compiles with 6% fewer instructions and is 5% smaller.
- Programs that don't look up handles at run time stay the same byte for byte.
- All 18 programs measured print what they print on OpenJDK 25.
- Three planted mistakes in the analysis each make a test fail.

## Consequences

- A new way to make an exact handle has to be added to the fact's triggers in `program_facts.rs`. Today every factory makes plain handles, and only `withInvokeExactBehavior` makes an exact one.
- One reachable call keeps the second path for every access.

## What would reopen it

- A real program that makes one exact handle and pays for it with much size or compile time.

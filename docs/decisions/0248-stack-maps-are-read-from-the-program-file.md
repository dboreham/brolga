# 0248: Stack maps are read from the program file, and the heap is left to the system at exit

- Status: adopted; string literals made at their first use declined
- Date: 2026-12-27
- Issue: #964

## Decision

- **Stack maps** are grouped by function. The program file holds one address for each function, and each call holds its distance from it. The runtime reads the maps where they lie. It copies and sorts the list of functions only when the linker placed them in another order than the compiler did.
- **Checks.** A debug runtime and a program built with proof checks look at every call and every slot when they start. A release build looks only at the order of the functions, and the compiler asserts the order of a function's calls.
- **Exit.** A compiled program doesn't free its heap when it ends. `reset_runtime` and builds with a sanitizer free it as before.
- **String literals** are still made when the program starts.

## Context

A program with a large library part spent much of its start on work that grows with its code: the loader wrote an address for each call, and the runtime copied the whole table. At its end it freed the heap just before the system took the memory back.

## Evidence

Measured on 2026-12-27 on an i9-13900HX with release compilers, 60 runs each. `Big` uses many parts of the library. `Deep` collects 414 times under 96 frames.

| | Before | After | |
| --- | --- | --- | --- |
| `Big`, start to end | 3.3 ms | 2.4 ms | 27% less |
| `Big`, instructions | 6.41 M | 5.00 M | 22% fewer |
| `Big`, peak memory | 10,348 KiB | 8,412 KiB | 19% less |
| `Big`, binary | 7,759,584 bytes | 7,173,856 bytes | 8% smaller |
| Hello, instructions | 0.475 M | 0.441 M | 7% fewer |
| `Deep`, instructions | 122.8 M | 123.7 M | 0.7% more |

- Compiler instructions change by 0.04% or less.
- Three planted mistakes in the lookup and its checks each make a test fail.

**Literals at their first use** save the work for those a run never reaches. But each later use cost at least 15 instructions instead of one load, and strings of constant fields still had to be made at the start to stay alive as long as on the JVM.

## What is given up

- A collection finds a call's map in two searches instead of one.
- A release build no longer notices at its start that a call or slot is wrong. Proof-check builds do, and the tests use those.
- A linker that merges identical functions makes the program stop at its start, because one address would have two maps.

## What would reopen it

- A platform whose linker always reorders functions, so that every start sorts.
- For literals: a way to make them on demand that keeps a use at one load, such as strings that lie ready in the program file.

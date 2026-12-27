# 0218: A loop of calls to C reuses its loads and keeps its comparisons

- Status: adopted
- Date: 2026-12-24
- Issue: 611

## Decision

In a program that can make no callbacks, load elimination takes a call to C to write no field and no array element. A loop with a call to C is peeled, so that the loads and null checks of its first pass serve the rest. A repeated `checkcast` of one value is reused. The comparisons of the handle and the arena stay at every call.

"Can make no callbacks" is decided once, by whether the function that runs a callback is reachable. C runs no Java code in any other way: a stop signal is only noted, a poll in the loop counts as a call, and Java threads switch in calls of the runtime alone.

## Evidence

i9-13900HX, one core, loop included.

| | Instructions | Time |
| --- | ---: | ---: |
| Empty function | 36 → 23 | 2.8 to 3.2 → 2.2 ns |
| One pointer | 72 → 43 | 3.5 → 2.8 ns |
| Empty function, with a shutdown hook | 50 → 40 | not timed |
| Empty function, with a callback made | 83 → 83 | not timed |

Hello world, a program of collections and one that uses segments without calls to C compile to the same bytes as before.

## What is given up

- The comparisons run at every call.
- A program with callbacks or Java threads gains little, because its loops hold calls of Java code.

## What would reopen it

- Something new that runs Java code or writes the Java heap during a call to C, such as critical calls with segments over arrays. The rule has to be checked again before that is added.
- Java code on several OS threads, where a shared arena can close during a loop.
- A measured program whose time is in these comparisons.

# 0217: An object that no call keeps lives in the frame

- Status: adopted
- Date: 2026-12-25
- Issue: 683

## Decision

An allocation of a class with only primitive fields goes to a stack slot when no use of the object can keep it. Summaries for each function, parameter and exact class say what a call does with it. The pass runs last in the optimizer.

- The object's header is marked for good, so the collector stops at it.
- A function on a cycle of direct calls gets no such object. Any other function gets at most 64 bytes of them.
- The IR check derives every mark again, in builds that verify each pass. A release build of the compiler does not run it, because it costs 0.8% of the compile instructions.
- In a build with proof checks, `JRT_GC_STRESS` also checks by address that nothing the runtime or the heap keeps points into a stack, and that no frame holds a reference into a frame it called.

## Context

A `Long` made for one lookup in a map was allocated and collected for nothing. Replacing the object by its fields was not an option, because the key is used in loops and by calls that are dispatched at run time.

## Evidence

40 million lookups on x86-64 Linux, medians of three runs, with the first version of the pass. The limits on recursion and bytes came later and leave the instructions of these programs unchanged.

| Program | Before | After | JVM |
| --- | ---: | ---: | ---: |
| `Long` key | 308 ms | 245 ms | 69 ms |
| `Integer` key | 280 ms | 227 ms | 64 ms |
| Record key with three `int` fields | 236 ms | 183 ms | 117 ms |

- Three planted faults, one for each way to keep an object, are each reported by the check under GC stress and name the holder.
- A direct or mutual recursion reaches the same depth as without the pass. With eight objects in each frame instead of 64 bytes, it reached a third of it.
- `FrameObjects`, `FrameBorrows` and `FrameRecursion` are the fixtures.

## What is given up

- Recursion through a call with several possible targets can be up to 1.7 times shallower.
- A recursive function boxes its keys on the heap.
- A method that uses three kinds of keys keeps two thirds of the gain, because the third doesn't fit in 64 bytes.
- An object with a reference field, such as a record with a `String`, stays on the heap.

## What would reopen it

- A program whose boxed or small keys carry references.
- A collector that moves objects.

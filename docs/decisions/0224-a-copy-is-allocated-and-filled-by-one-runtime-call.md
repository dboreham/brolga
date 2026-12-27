# 0224: A copy is allocated and filled by one runtime call

- Status: adopted
- Date: 2026-12-25
- Issues: 689, 692

## Decision

`Arrays.copyOf`, `copyOfRange`, array `clone`, `toCharArray`, `String.repeat` and the runtime's string makers take memory that isn't zeroed and fill all of it before they return. A collection can start only inside the allocation, before the object is placed, so none sees an unfilled array.

Copies of primitives below 64 bytes of elements, and `toCharArray` below 48 chars, stay in compiled code. Compiled code also tests an `arraycopy` of length 0 and skips the call when nothing could fail.

## Evidence

Measured on x86-64 Linux, pinned to one core, median of three, in ns per copy.

| | Before | After |
| --- | ---: | ---: |
| `System.arraycopy` of nothing (JVM 0.64) | 2.88 | 1.32 |
| `copyOf(int[8])` | 9.10 | 8.22 |
| `copyOf(int[64])` | 34.6 | 21.3 |
| `copyOf(long[32])` | 34.8 | 17.5 |
| `copyOfRange(byte[1000])` | 110 | 29 |
| `clone` of `int[1000]` | 133 | 112 |
| `String.repeat` of one char, 1,000 times | 999 | 521 |

- Below the limit the runtime call was slower than the old inline copy, by up to 0.5 ns.
- A debug runtime fills unfilled memory with a pattern. Without the zeroing of an array's tail, a unit test and the fixture `FreshCopies` fail.

## What is given up

- `copyOfRange(long[])` of one to four elements is about 1 ns slower, `copyOf(char[])` below 24 about 0.25 ns.
- Programs that copy arrays compile with up to 0.6% more instructions.
- `toCharArray` of 65,536 chars in a loop is about 15% slower while glibc gives memory back to the system after each collection. The cause isn't known.

## Declined

- A pass that proves each element of a new array is written before it is read. It would be much wider, and no measured program asks for it.

## What would reopen it

- A program that spends measurable time zeroing arrays its own code then fills.

# 0241: Composed callbacks get no class facts from their arguments

- Status: dropped (following the exact class of a value through arguments, returns and fields)
- Date: 2026-12-26

## Decision

`Comparator.comparingLong(f).reversed().thenComparingInt(g)` is a chain of objects that hold other callbacks. A sort with it makes three calls through an interface for each comparison, and a comparator written by hand makes one. Issue 903 asked for less.

The optimizer keeps finding the exact class of a field from its stores alone. A pass that also followed a class through call arguments, returns and field reads was built, measured and removed.

Giving each call of a factory its own lambda class was ruled out before building. On the JVM two calls of `comparingLong` return objects of one class, and a program can see that.

## Evidence

x86-64, an i9-13900HX, median of three runs, all programs checked against the JVM's output.

| Program | Before | With the pass | Build instructions |
| --- | ---: | ---: | ---: |
| Sort by a composed comparator, for each element | 86.2 ns | 92.1 ns | +3.5% |
| The same by a comparator written by hand | 47.7 ns | 47.5 ns | |
| Two composed comparators in one program | 91.4 ns | 91.4 ns | +6.1% |
| Ten of them | 91.5 ns | 91.5 ns | +6.0% |
| A stream pipeline with composed functions | 92.9 µs | 76.4 µs | +6.1% |
| Hello world | | | +7.0% |

The chain of the sort stays, because the sort is one method for every comparator of the program, and all calls of `comparingLong` share a class. The class of the outer object doesn't say which function it holds.

## What is given up

The stream pipeline's 18%. Every program would have paid for it with 7% of its build.

## What would reopen it

- Copies of a method for the shape of its callback: the class of the object and of the callbacks it holds. This is a large change (L), because a copy needs a name of its own in the lowering, the liveness analysis and stack traces. Issue 903 stays open for it. It is worth building when it brings the two composed comparators at least 5% and costs hello world at most 0.5% of its build.
- A form of the pass that costs programs without such chains nothing.

The fixture `ComposedCallbacks` holds what either has to keep: the order of the calls, exceptions and the classes that a program can see.

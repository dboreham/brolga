# 0176: Memory outside the heap has one kind of segment, and its checks are library code

- Status: adopted
- Date: 2026-12-23
- Issues: #569, #379, #596

## Decision

`java.lang.foreign` works for memory outside the heap: `Arena.global`, `ofConfined` and `ofShared`, segments with `get` and `set`, layouts and strings. Calls to C are the next part (#379).

- **One segment class and one arena class.** The lifetime is an object of its own that segments and arenas share. Global, confined and shared arenas differ in two fields of it.
- **The checks are Java.** `get` and `set` check read-only, bounds, alignment, thread and lifetime in that order, and then call a load or store that the compiler turns into an operation of its own. Two such operations may never be merged, moved or dropped. The optimizer takes a store to change no field and no array element.
- **No poll stands between a check and its access.** So no other thread and no signal hook can close the arena there.
- **A library method can ask to be inlined.** `@brolga.internal.Inline` takes it into its callers whatever its size, in a third round of the inliner. A caller takes at most 128 such calls and grows to at most 4,000 operations. The annotation counts only in library classes.
- **A cleanup action runs before the memory is freed,** and an unterminated UTF-32 string ends in an exception at any offset. A JVM can read freed or foreign memory in both cases. The status page lists them.

## Context

Games and C libraries need memory that the collector doesn't move or own. A segment is the only way to it, so each access costs what its checks cost.

## Evidence

- **Behaviour:** four fixtures compare every accessor, each check with its message, lifetimes, layouts and strings with OpenJDK 25, unoptimized, optimized and as a JIT run. The suites pass, with a collection at every allocation too. AddressSanitizer with leak detection and Miri pass on the runtime's part.
- **Speed:** 2,048 packed particles, four reads and two writes each, one core, best of 15 runs of 20,000 rounds. The loop over a `float[]` takes 1.46 ns a particle.

| | Before the speed step | After it | Against `float[]` |
| --- | --- | --- | --- |
| Confined arena | 26.98 ns | 12.68 ns | 8.7x |
| Shared arena | 25.10 ns | 11.13 ns | 7.6x |
| `getAtIndex`, `setAtIndex` | 32.31 ns | 19.19 ns | 13x |
| Loop written inside a `try` | 34.89 ns | 21.04 ns | 14x |

OpenJDK 25 takes 0.47 to 0.48 ns in each row. The checksums are equal.

- **Other programs:** the third inliner round leaves `HelloWorld`, `StackTraces` and `ScopedValueThreads` byte for byte the same with one library, and compile time within the spread (277.9 and 278.9 ms, 377.3 and 382.1 ms, 680.4 and 682.9 ms).

## What is given up

- **Speed.** The target was three times the `float[]` loop. The rest needs general work on null checks, `long` range checks and cold code in loops (#596).
- A loop inside a `try` keeps its calls, because no call inside a handler is inlined.
- An arena that is never closed keeps its memory until the program ends, as on a JVM. `Arena.ofAuto` doesn't exist yet.

## What would reopen it

- Segments over arrays or buffers, which are a second kind of segment.
- More than one thread running Java code at a time. The check and the access are then no longer one step.
- The compiler work of #596, if it makes the annotation unnecessary.

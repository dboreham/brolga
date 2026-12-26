# Bugs in other projects

Bugs we have run into in OpenJDK, in the libraries the compiler is built from, and in the tools we use: what happens, what brolga does about it, and where the other project stands. Each row was reproduced here or is confirmed in the other project's tracker.

## Open

| Project | What happens | What brolga does | Upstream | Status | Checked |
| --- | --- | --- | --- | --- | --- |
| OpenJDK 25.0.5.1 | `SymbolLookup.find` on a lookup from `libraryLookup(path, arena)` crashes with `SIGSEGV` when the arena is closed and the library is unloaded | Answers without loading the library again; a test covers it | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `Linker.downcallHandle` with `Linker.Option.captureCallState()` and no name ends the JVM with an internal error | Has no `captureCallState` yet | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `new ByteArrayInputStream(buf, offset, length)` where `offset + length` passes the `int` range: `readAllBytes` throws `OutOfMemoryError`. The documentation gives the smaller of `offset + length` and `buf.length` as the end | Stops at the end of the array ([0077](decisions/0077-jvm-failures-its-documentation-rules-out-are-not-copied.md)) | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `PropertyResourceBundle(InputStream)` throws `MalformedInputException` for a file that ends in a cut UTF-8 sequence. The documentation says that malformed input is read again as ISO-8859-1 | Reads it again as ISO-8859-1 ([0077](decisions/0077-jvm-failures-its-documentation-rules-out-are-not-copied.md)) | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | The index and the caret of a `PatternSyntaxException` are off when a `\Q...\E` quotation stands before the error. The message about an unknown character property gives a quoted name with added backslashes. The documentation calls the index approximate | Counts in the pattern as written and gives the name as written ([0209](decisions/0209-a-syntax-error-after-a-quotation-is-counted-in-the-pattern-as-written.md)) | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `String.toLowerCase` picks the final sigma by an older rule than Unicode's | Follows Unicode ([0113](decisions/0113-final-sigma-follows-unicode.md)) | [JDK-8133167](https://bugs.openjdk.org/browse/JDK-8133167) | Fixed in 28 | 2026-12-25 |
| OpenJDK 25.0.5.1 | A lenient date from an aligned week and `DAY_OF_WEEK` falls on another day of the week than the one asked for, or the resolve throws. `resolveDate` of `IsoChronology` and `AbstractChronology` documents the next or same matching day of the week | Follows the documentation ([0223](decisions/0223-week-dates-follow-the-documentation.md)) | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | Smart mode refuses week 53 of a week-based-year that has 52. `WeekFields.weekOfWeekBasedYear` documents a check from 1 to 53 and a date in the following week-based-year | Follows the documentation ([0223](decisions/0223-week-dates-follow-the-documentation.md)) | [JDK-8311670](https://bugs.openjdk.org/browse/JDK-8311670) names the same case for 2022 | Closed as "Not an Issue" | 2026-12-25 |
| OpenJDK 25.0.5.1 | `MessageFormat.toPattern` leaves a literal `}` outside quotes. The class documentation calls such a pattern, `"ab } de"`, invalid | Quotes it (fixture `MessagePatterns`) | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `MessageFormat.hashCode` is not made from `toPattern`, as its documentation says: an override of `toPattern` is not called, and the value is that of the text without quotes | Uses `toPattern` | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `new MessageFormat("{{")` is accepted and makes an empty message. The class documentation asks for balanced braces | Refuses the pattern | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `JapaneseChronology.resolveDate` throws `UnsupportedTemporalTypeException` for the aligned weeks in the strict and the smart style. Its documentation describes the result for all three | Gives the documented date (0223) | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `MessageFormat.toPattern` writes `{0,date,}` for an empty `SimpleDateFormat`, which reads back as the default date format | Leaves the type and style out | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | `DecimalFormat.toPattern` can write a pattern that reads back as another format: a suffix set to `E` is written `#0E`, and the prefix pattern `'#''#'` is written `'#''''#'` | Writes `#0'E'` and `'#''#'` (test `message_patterns_the_jvm_cannot_read_back_differ_from_openjdk_where_intended`) | None found | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | After `PushbackInputStream.transferTo`, `read` still returns a byte that was pushed back and transferred. `InputStream.transferTo` documents that the stream is at its end | Is at its end | Not in [JDK-8296431](https://bugs.openjdk.org/browse/JDK-8296431), which gave the class its own `transferTo` in 20 | Not reported | 2026-12-25 |
| OpenJDK 25.0.5.1 | A regex lookbehind misses a character outside the BMP when the pattern itself holds no surrogate: `(?<=\x{1F600})4` finds nothing in `😀4`, and neither do `[\x{1F600}]` and `\p{So}` | Matches it (test `regex_lookbehind_agrees_with_a_forward_match`) | [JDK-8394579](https://bugs.openjdk.org/browse/JDK-8394579) | Open | 2026-12-25 |
| javac 25.0.5.1 | `long r = 100L + switch (n) { case 0 -> { try { yield f(); } finally { g(); } } default -> 2L; };` with a method `f` that returns `long` ends javac with a `NullPointerException` of its own | Nothing: there is no class file to compile | None found; [JDK-8220018](https://bugs.openjdk.org/browse/JDK-8220018) was another crash of this shape, fixed in 13 | Not reported | 2026-12-25 |
| regalloc2 0.15.4 | A value that lives across a call after a loop is spilled inside the loop | Accepts the slower code ([0055](decisions/0055-regalloc2-spill-fix-not-carried.md)) | [regalloc2#271](https://github.com/bytecodealliance/regalloc2/issues/271), [regalloc2#272](https://github.com/bytecodealliance/regalloc2/pull/272) | Fixed on their main branch on 2026-12-16, in no release yet | 2026-12-25 |
| Cranelift 0.139.1 | Slower code since [wasmtime#15205](https://github.com/bytecodealliance/wasmtime/pull/15205), which computes more values again at each use: 2.7% to 3.6% more cycles in four programs with `HashMap`, `ArrayList` and text, over nine layouts each on an i9-13900HX | Accepts the slower code; no patched Cranelift ([0171](decisions/0171-cranelift-is-not-patched-to-keep-addresses-in-loops.md)) | [wasmtime#15210](https://github.com/bytecodealliance/wasmtime/issues/15210) | Known. Closed there on 2026-11-18, because real cycles on a Ryzen 9950X showed no difference. Our figures are not reported | 2026-12-25 |
| clippy 1.101.0 | `redundant_closure` asks to pass an `extern "C"` function where a `fn()` is wanted, which does not compile | Expects the lint at the one place, in a test of the runtime | [rust-clippy#7881](https://github.com/rust-lang/rust-clippy/issues/7881) | Known | 2026-12-25 |
| krates (inside cargo-deny) | Panics on a renamed dev-dependency of a package on itself | Has no such dependency ([0072](decisions/0072-test-build-jit-compile-cache.md)) | [krates#127](https://github.com/EmbarkStudios/krates/issues/127) | Reported | 2026-12-25 |

## Fixed

| Project | What happened | Upstream | Fixed in | Here |
| --- | --- | --- | --- | --- |
| ristretto_classfile | Every successful read made and dropped an error value, about 20% of the time to parse a class file | [ristretto#1326](https://github.com/theseus-rs/ristretto/issues/1326) | 0.37.0 | We use 0.37.0 |
| GNU ld before 2.44, for Windows | A thread-local variable's offset in its block was listed among the addresses that a move of the program changes, so a program that Windows loaded anywhere but where it was linked for failed at its first thread-local variable | Not identified | 2.44 | A build for Windows asks the linker's version and links for one load address when it is older |
| cranelift-frontend 0.132 | Two live references could share one stack slot around a loop, which gave a wrong value | Not identified | 0.133 | We use 0.139.1 |

## Adding a row

1. Reproduce the bug with a small program of your own, and settle it against the documentation of the other project. Behaviour that differs from what we expected, and that the documentation allows, is no bug.
2. Look for an existing report in the other project's tracker, and link it.
3. Add the row in the same change as the workaround. If there is no workaround, add it on its own.
4. A bug that could be a security hole does not go here until the other project has published it. Tell the owner privately, with "Report a vulnerability" on this repository's Security tab.

An agent never files a report; the owner does. Many projects have rules about reports written with AI.

The statuses are: not reported, reported, known (someone else reported it), fixed on their main branch, fixed in a release, and won't fix. A row moves to "Fixed" when the version we use, or a newer release, has the fix.

Every open row is checked again before a release and at each upgrade of a dependency, and gets the new date.

## What is not listed

- **TeaVM.** Part of our class library comes from it, and we correct what we find in our own copy. `classlib/imported.toml` marks each file we edited.
- **Missing features** and behaviour that the other project documents.
- **Differences from OpenJDK that are ours.** Those are on [the status page](jdk-differences.md).

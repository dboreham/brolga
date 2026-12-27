# Bugs in other projects

Bugs in OpenJDK, in the libraries the compiler is built from, and in the tools we use, once the other project has a public report of them: what happens, what brolga does about it, and where the other project stands. Each row was reproduced here or is confirmed in the other project's tracker.

A bug that the other project has not published is not listed here. The owner keeps those in a private list, so that the other project hears of a bug first and can decide how to handle it.

## Open

| Project | What happens | What brolga does | Upstream | Status | Checked |
| --- | --- | --- | --- | --- | --- |
| OpenJDK 25.0.5.1 | `String.toLowerCase` picks the final sigma by an older rule than Unicode's | Follows Unicode ([0113](decisions/0113-final-sigma-follows-unicode.md)) | [JDK-8133167](https://bugs.openjdk.org/browse/JDK-8133167) | Fixed in 28 | 2026-12-26 |
| OpenJDK 25.0.5.1 | Smart mode refuses week 53 of a week-based-year that has 52. `WeekFields.weekOfWeekBasedYear` documents a check from 1 to 53 and a date in the following week-based-year | Follows the documentation ([0223](decisions/0223-week-dates-follow-the-documentation.md)) | [JDK-8311670](https://bugs.openjdk.org/browse/JDK-8311670) names the same case for 2022 | Closed as "Not an Issue" | 2026-12-26 |
| OpenJDK 25.0.5.1 | A regex lookbehind misses a character outside the BMP when the pattern itself holds no surrogate: `(?<=\x{1F600})4` finds nothing in `😀4`, and neither do `[\x{1F600}]` and `\p{So}` | Matches it (test `regex_lookbehind_agrees_with_a_forward_match`) | [JDK-8394579](https://bugs.openjdk.org/browse/JDK-8394579) | Open | 2026-12-26 |
| OpenJDK 25.0.5.1 | `Collections.rotate(list, Integer.MIN_VALUE)` leaves a `LinkedList` of 100 or more elements in another order than the documented formula gives. An `ArrayList` is right. 29-ea does the same | Follows the documentation (test `a_rotation_by_any_distance_follows_the_documented_formula`) | [JDK-8394544](https://bugs.openjdk.org/browse/JDK-8394544) | Open | 2026-12-27 |
| OpenJDK 25.0.5.1 | `HttpExchange.sendResponseHeaders` sends any `int` as the status code, such as -5 or 12345. RFC 9110 has codes of three digits | Throws an `IOException` outside 100 to 999 ([0182](decisions/0182-sockets-wait-in-one-poller-and-files-stay-direct-calls.md)) | [JDK-8360132](https://bugs.openjdk.org/browse/JDK-8360132) | Known | 2026-12-26 |
| OpenJDK 25.0.5.1 | After an interim response such as 103, `com.sun.net.httpserver` goes on to the next request and never sends the final one | Closes the connection ([0182](decisions/0182-sockets-wait-in-one-poller-and-files-stay-direct-calls.md)) | [JDK-8349670](https://bugs.openjdk.org/browse/JDK-8349670), [JDK-8369513](https://bugs.openjdk.org/browse/JDK-8369513) | Known | 2026-12-26 |
| OpenJDK 25.0.5.1 | On macOS, the seconds of `Socket.setSoLinger` and `SO_LINGER` count as hundredths of a second | Takes seconds, 327 at most (test `a_linger_time_is_in_seconds_up_to_the_systems_longest`) | [JDK-8392734](https://bugs.openjdk.org/browse/JDK-8392734) | Open | 2026-12-26 |
| javac 25.0.5.1 | `long r = 100L + switch (n) { case 0 -> { try { yield f(); } finally { g(); } } default -> 2L; };` with a method `f` that returns `long` ends javac with a `NullPointerException` of its own | Nothing: there is no class file to compile | [JDK-8396813](https://bugs.openjdk.org/browse/JDK-8396813), with [JDK-8396810](https://bugs.openjdk.org/browse/JDK-8396810) for a wrong value from the same shape | Fixed in 29 | 2026-12-26 |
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

## When you find a bug

This repository is public, and so is every pushed branch, pull request, issue and comment. Do steps 1 to 3 before any of them mentions the bug.

1. **Reproduce it** with a small program of your own, and settle it against the documentation of the other project. Behaviour that differs from what we expected, and that the documentation allows, is no bug.
2. **Look for a public report** in the other project's tracker. Try at least three searches: the class and method, the symptom or message, and other words for it. The search in OpenJDK's tracker is literal, so `httpserver` misses "Http server". For OpenJDK, also run the program on the newest early-access build, because the bug may be fixed there.
3. **With a public report,** add the row here with its link, in the same change as the workaround. **Without one,** add no row. Tell the owner through "Report a vulnerability" on this repository's Security tab, with the program and its output.
4. **Describe our side.** Code comments, tests, commit messages, decisions and the status page say what brolga does and which documentation it follows. They may name a difference from OpenJDK that a user has to know. They do not name what OpenJDK does when someone else's input could set the bug off (a request, a file, a certificate), when it can stop a program that serves others, or when it weakens a check. When you are not sure, leave it out and ask the owner.

An agent never files a report; the owner does. Many projects have rules about reports written with AI. A row comes here when the report is public.

If an unpublished bug has become public here anyway, tell the owner at once and stop pushing. Deleting the text in a later commit leaves it in the history and in the pull request.

The statuses are: reported, known (someone else reported it), fixed on their main branch, fixed in a release, and won't fix. A row moves to "Fixed" when the version we use, or a newer release, has the fix.

Every open row is checked again before a release and at each upgrade of a dependency, and gets the new date.

## What is not listed

- **TeaVM.** Part of our class library comes from it, and we correct what we find in our own copy. `classlib/imported.toml` marks each file we edited.
- **Missing features** and behaviour that the other project documents.
- **Differences from OpenJDK that are ours.** Those are on [the status page](jdk-differences.md).

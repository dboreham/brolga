# 0014: OpenJDK's tests run unread, behind a text scan and the container

- Status: adopted
- Date: 2026-12-05

## Decision

OpenJDK's `jtreg` tests are run through the compiler without anyone on the project reading a test body. A text scan by the harness replaces the reader that the third-party code rule otherwise requires.

## Context

Two rules conflict for these tests. The third-party rule says never to run a test folder unread, because such folders hold socket, process and file tests. Record 0002 says nobody opens OpenJDK source, and the tests are GPLv2 without the Classpath exception.

## Evidence

Reasoning, not measurement. The unread rule exists to keep careless or hostile code away from real resources. That is met by other means:

- The harness drops any test whose sources mention `java.net`, `java.nio.channels`, `ProcessBuilder`, `Runtime.getRuntime`, `ProcessHandle`, `java.io.File`, `java.nio.file`, `System.load`, `sun.*` or `jdk.internal.*`, and reports the count per reason.
- `javac -proc:none`, the JVM baseline and both binaries run only in the container with the full flag set from `AGENTS.md`, with no network, mounting only the test tree read-only and a per-test work folder.
- The run happens on a rented machine that holds no credentials.

## Consequences

- Tests are fetched at a pinned commit into a folder outside every checkout. No test source, class file, binary or full output is copied back; only outcomes, relative paths and the first line of our own error output.
- Triage uses our own output. A defect gets a new reproduction written from the API documentation.
- The scan drops some harmless tests. The published figure states the filter.

## First run

`scripts/jtreg_run.py`, `openjdk/jdk` at `jdk-25-ga` (`6c48f4ed707bf0b15f9b6098de30db8aae6fa40f`), JVM 25.0.5.1, compiler at `1bd5099`, one run on the rented machine.

- 186 of the 2,407 tests in the four groups were selected: 112 under the strict filter, and 74 more whose only VM options steer HotSpot's compilers. Most of the rest need jtreg's test library or `@requires`.
- All 186 produced an outcome: 125 pass, 39 unsupported, 17 fail, 2 crash the compiler, 2 time out, 1 fails `javac`.
- 125 of the 147 tests that compiled and ran pass. The compiler group passes 68 of 68 that ran.
- Defects found: a panic in static-load hoisting (2 tests), `BigDecimal` (9), `StrictMath.cbrt` (1, wrong and slow), and eight in collections.
- The harness fails unless every selected test has an outcome. Every container run and every `docker` call has a time limit. A first attempt lost its results to an unbounded wait on a hung `docker kill` and to an exception that silenced the result loop.
- Given up by the filter: tests needing `@library` or `@requires`, tests whose sources mention files, processes or the network, and stdout comparison, because a jtreg test passes by exiting normally.

## Second run

After the library fixes (2026-12-06), same selection and commit: 138 pass, 34 unsupported, 11 fail, 2 time out, 1 fails `javac`, and no compiler crash.

- Fixed with fixtures written from the documentation: the eight collection defects, `BigDecimal.sqrt` on exact roots, and scale overflow in `BigDecimal` found by our own probes. `Thread.dumpStack()` and `Optional.orElseThrow(Supplier)` were added.
- Seven `BigDecimal` tests still fail with their first messages. None reproduces in a probe written from the documentation, and nobody reads the tests, so they are parked and named on the status page.
- Three tests that were unsupported now run and fail (`ToArrayTest`, `EmptyMapAndNulls`, `BigBinarySearch`).
- `StrictMath.cbrt` differs from `fdlibm` by one unit in the last place on about 8% of inputs, as do ten other `StrictMath` functions at lower rates. A bit-exact fix means porting `fdlibm`'s C, which waits for the owner's decision.

## Third run

At main `4542269` (2026-12-06), same selection and commit, on a rented machine: 142 pass, 33 unsupported, 9 fail, 1 times out, 1 fails `javac`, and no compiler crash.

- `ToArrayTest`, `BigBinarySearch` and `EmptyMapAndNulls` now pass, and `HashMap/ToArray` moved from unsupported to pass.
- `Collections/RotateHuge` no longer times out and now fails with an index of `Integer.MIN_VALUE` on a list longer than 2^30 elements, which is an overflow in our `rotate`.
- Unchanged: the seven parked `BigDecimal` failures, and `StrictMath.cbrt`.

## Fourth run

With the 0.0.1 release archive (`0.0.1+c6a64cf`), installed by its own guide on the owner's second build host on 2026-12-10, before that machine held any credential. Same selection and commit: 148 pass, 30 unsupported, 6 fail, 1 times out, 1 fails `javac`, and no compiler crash. All 186 have an outcome. The run took about three minutes on 32 threads.

- The compiler group passes 68 of the 68 that ran.
- Failing: five `BigDecimal` tests (`AddTests`, `ConstructorUnscaledValue`, `MovePointTests`, `ToPlainStringTests`, `ZeroScalingTests`) and `ArrayList/Bug6533203`. `Collections/RotateHuge` times out again with the optimizer on.
- The harness was run with a local `--stdlib` option, because a release compiler ships a prebuilt library and cannot build one (issue 133).
- "A rented machine that holds no credentials" above now reads as any machine that holds none.

## What would reopen it

The owner asking for a reader, a test found to have done something the scan and container did not anticipate, a way to use jtreg's test library without reading it, or outcomes that differ between runs at one commit.

## Fifth run

At main `a644711` (2026-12-15), same commit pin, compiler built from that commit on a build host, 12 jobs, 30 s per run. This run added two groups and ran only those: `concurrent` (`java/util/concurrent`, including `atomic` and `locks`) and `threads` (`Thread`, `ThreadGroup`, `ThreadLocal`, `InheritableThreadLocal`). 52 tests selected, all with an outcome: 23 pass, 29 unsupported, none fails or times out.

- The scan now admits `Runtime.getRuntime().availableProcessors()` when it is the only way a source uses `Runtime.getRuntime`, with whitespace or a line break allowed before each `.` and each `(`. The call reads one number and starts nothing, so a test that makes only that call cannot run a process, halt the VM or load code. Every other use, including `Runtime::getRuntime`, still drops the test. `jtreg_run.py selftest` covers both directions. The change added 18 tests to the new groups and none to the four older ones.
- The filter keeps 40 of 132 `concurrent` tests and 12 of 123 `threads` tests. One `Thread` test, `virtual/stress/TimedWaitALot`, is among them. The largest drops are `@library`, `@requires`, `@modules`, and `testng` or `junit`.
- `concurrent`: 11 pass and 29 stop at a missing class or member (`Phaser`, `ForkJoinPool`, `ThreadPoolExecutor`, `ScheduledThreadPoolExecutor`, `CyclicBarrier`, `DelayQueue`, `LinkedTransferQueue`, `ConcurrentSkipListMap`, `StampedLock`, `SplittableRandom`, `DoubleAdder`, field updaters, `ReferenceQueue`, `Executors.privilegedCallable`). `threads`: all 12 pass. The tests that reach the blocking queues pass.
- Given up: the same as the earlier runs, plus most `Thread` and `ThreadGroup` tests, which the filter drops. The run says little about `Thread` itself.
- What would reopen it: a library class from the list above landing, since each stop hides what the test would show.

## The 0.2.0 archive

With the archive of `aff9031a` (2026-12-25), same commit pin, all six groups, on a rented machine without credentials: 238 tests, all with an outcome. The 0.1.0 archive had the same selection.

| Outcome | 0.1.0 | 0.2.0 |
| --- | ---: | ---: |
| pass | 180 | 186 |
| unsupported | 50 | 44 |
| fail | 6 | 6 |
| timeout | 1 | 1 |
| javac-fail | 1 | 1 |

- No test that passed with 0.1.0 fails or stops now. `ZeroScalingTests` and `RotateHuge` pass now, and four tests that did not build.
- Two tests build now and do not pass. `CheckedNull` finds a call on a checked map that should throw (#839). `LockSupport/ParkLoops` runs at full load without an end, also with 120 seconds, and stops at a signal. That fits the one thread of the system that all Java threads share, but nobody has confirmed the cause.

# 0159: A difference from OpenJDK that is kept names the documentation sentence that allows it

- Status: adopted
- Date: 2026-12-18

## Decision

Each difference from OpenJDK on the status page has an entry of its own, `[[difference]]` in `tests/status/features.toml`, with one of three categories:

- **defect**: the documentation or the JVM's plain behaviour is right and this build is wrong. It names the open issue.
- **unsupported**: this build cannot do it. It names a finding, a probe, a test or the source text that shows it.
- **allowed**: the documentation leaves the behaviour open and this build chose differently. It names the decision record that chose it, quotes the sentence that leaves it open with the page the sentence stands on, and names a program or a test that shows the difference.

A supported row has only allowed differences. `status.py --check-evidence` refuses an entry that lacks what its category needs. `status.py --check-quotes`, which `just online-checks` runs, looks for each quote on its page. When no sentence leaves a behaviour open, the difference is a defect or unsupported.

These differences had no record and are settled here as allowed:

- **Thread ids.** Ids count from 1 for `main`. The documentation promises a positive number that is unique and does not change.
- **The source of a log record that a library method made.** The record names this library's class and method. The documentation says the inferred source may be approximate, and the names on the JVM are often those of private classes such as `ImmutableCollections$List12`. This covers `java.util.logging` and `System.Logger` (#436).
- **The blocker of a thread that waits for a latch or a semaphore.** It is the latch or the semaphore, as decision 0124 has it for locks.
- **The size of a bit set that was cloned** (added 2026-12-24). `clone` leaves the original's `size()` as it was, where OpenJDK trims it. The documentation says the size is related to the implementation and may change with it.

The class name of the single-thread executor (#435) stays as decision 0141 left it.

## Context

Issue 407. A row's note mixed what works, defects, and places where OpenJDK does something its documentation does not promise. A reader could not tell which was which, and nothing checked that a difference called "unspecified" was unspecified.

## Evidence

- `status.py selftest` breaks a good entry of each category in 17 ways and expects the named problem each time.
- Every allowed entry's probe is run on OpenJDK 25 and as a compiled program on each `just status`, and the run fails when the two outputs are equal. So an entry leaves the page when its difference does.
- The quotes were copied from the Java SE 25 API documentation and the JLS at docs.oracle.com on 2026-12-18.

## What is given up

- A program that prints a thread id, or the source of a record a library method logged, prints something else here.
- Copying the JVM's names for private classes, which a JDK update can change.

## What would reopen it

- A surveyed library or a reported program whose behaviour depends on one of the differences listed as allowed.
- A change to the documentation that settles a behaviour an entry calls open. `--check-quotes` fails when the sentence is gone.

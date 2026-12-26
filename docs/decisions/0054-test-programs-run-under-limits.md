# 0054: Compiled test programs run under time, memory and output limits

- Status: adopted
- Date: 2026-12-07

## Decision

Every compiled Java program the differential tests start (native binaries and the command-line JIT) runs under a supervisor in `crates/brolgac/tests/test_program/`. A small C launcher sets the limits in the child and then executes the program:

- a CPU-time timer in the kernel (`ITIMER_PROF`): 120 s, 600 s under GC stress (300 s until 2026-12-24, when two correct programs passed it on slow or busy machines), 300 s for the ASan regex battery, 10 s for fuzz programs. Amended 2026-12-11 (issue 168): the limit was wall-clock, and a build host at load 116 failed three correct tests by it. Two more limits catch what CPU time misses: a program that uses no CPU for 60 s fails with its thread states printed, and wall time is capped at ten times the CPU limit. The launcher also resets `SIGHUP`, `SIGINT`, `SIGQUIT` and `SIGTERM` to their defaults before it starts the program, because a test run started as a background job inherits `SIGINT` ignored and the program then cannot be interrupted;
- an address-space ceiling for plain builds, skipped under ASan, which reserves large ranges;
- resident memory sampled every 5 ms against 768 MiB;
- when `BROLGAC_TEST_CGROUP` names a delegated cgroup v2 folder, a cgroup of its own per program with that memory ceiling and no swap;
- 64 MiB of captured output per stream.

A breach fails that one test, naming the fixture, the limit and the amount. The JVM oracle, `javac` and the compiler running inside the test process are not supervised.

## Why

On 2026-12-07 a library bug made one fixture's loop grow without bound. Three copies took 29 GB on the shared build machine, filled it, and stopped another stream's work. The harness had no limit of any kind on a program's memory.

## Evidence

- Fixture `Runaway` has one case that keeps and touches arrays and one that spins. Tests assert that each is stopped and named; the allocation case stops within 55 to 122 ms, the spin within 4 ms of its 250 ms deadline.
- Budgets come from 3,053 supervised runs across five configurations: the largest program peaked at 368 MiB, and each deadline is 1.8 to 2.2 times the longest run it governs.
- Full verify passes on the final tree with and without per-program cgroups.
- One adversarial review, briefed on the hazard that the harness kills processes and removes cgroups on a shared machine. It found, and the reviewer of record confirmed in the code, that both kill sites go through the spawned child's own handle, which is dropped only when the child is reaped, and that the only cgroup removed is one the harness created with a create that fails on an existing folder. Five low-severity findings are queued as follow-up; none lets a program run without a limit.

## What is given up

- A program launch costs more: the median over 465 matched native runs went from 8.7 ms to 25.7 ms. An earlier design that forked the test process cost 155 ms and was dropped for that.
- Under ASan without a delegated cgroup, memory is guarded only by sampling, which can overshoot while the test process is not scheduled.
- A runaway inside the compiler itself is contained only by whatever limit the whole test command runs under.
- About 690 lines of harness, with Linux pidfd as a requirement.

## What would reopen it

- A launch cost that shows up in `just verify`'s total.
- A fixture that legitimately needs more than 768 MiB or 120 s: raise the budget for that test, with the measurement.

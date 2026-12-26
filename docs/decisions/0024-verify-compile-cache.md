# 0024: The three differential runs of one verify share compiled objects

- Status: adopted
- Date: 2026-12-06

## Decision

Within one `just verify`, the plain, GC-stress and AddressSanitizer runs of the differential tests compile each program once and share the object file. Each run links it against its own runtime. The cache exists for one verify run only.

## Context

Verify's three differential runs are bound by CPU, not by waiting, and half of that CPU is compiling in-process. The stress and ASan runs repeated the plain run's compiles byte for byte, because the compiler reads no environment and only the runtime differs between them.

## Evidence

Measured on the reference build machine, suites only, the same build with and without the cache, a warm-up of each and then two interleaved rounds:

| | Without | With |
| --- | ---: | ---: |
| Verify wall | 257.4 s | 200.9 s (−22.0%) |
| Verify CPU | 6,820 s | 4,821 s (−29.3%) |

- The check part falls 27%, stress 29%, ASan 24%.
- The cache peaks at 1.55 GB over 395 entries, once IR text is stored only for the tests that read it.
- The miri part now sets verify's total on that machine.

## Consequences

- A stale entry cannot make a later run pass. `scripts/guards/verify.py` creates the folder empty and removes it at the end, and a test run outside verify uses no cache unless `BROLGAC_TEST_COMPILE_CACHE` names one.
- The key is the test binary's own bytes (which contain the compiler), the entry class, every class's bytes in order, and `OptConfig` and `ProgramSettings` through their derived `Hash`, so a new option joins the key without a change to the cache. A test shows each of these missing the cache when changed.
- ASan coverage is unchanged. The compiler was never built with the sanitizer; only the runtime is, and each run still links its own.
- Each program is now compiled once per verify, not three times. Nothing compared the three compiles before, so nothing is lost there.
- Tests keep IR text only when they read it, and a test that reads text it did not keep panics.
- Dropped from the same work, record 0021: returning early from tests that repeat their plain run.

## What would reopen it

- The compiler starting to read anything outside its inputs and options, such as an environment variable, which would have to join the key.
- Building the compiler itself with a sanitizer in one of the runs, after which that run must compile for itself.

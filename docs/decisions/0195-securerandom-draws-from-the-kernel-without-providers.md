# 0195: `SecureRandom` draws from the kernel, without the provider framework

- Status: adopted
- Date: 2026-12-23
- Issue: #430

## Decision

`java.security.SecureRandom` asks the kernel's random source for every byte at the moment a program asks for it. The class buffers nothing and drops every seed, which its documentation allows, because a seed only adds to the randomness.

- **The C library may answer without a system call.** From Linux 6.11 and [glibc 2.41](https://github.com/bminor/glibc/blob/glibc-2.41/sysdeps/unix/sysv/linux/getrandom.c) on, `getrandom` runs the kernel's own generator inside the process, through the vDSO. We use that call and don't force a system call. The process then holds a key and a small batch of coming output, in memory that the kernel [wipes on a fork and leaves out of core dumps](https://github.com/torvalds/linux/blob/v6.11/mm/mmap.c), and the generator takes a new key [whenever the kernel reseeds](https://github.com/torvalds/linux/blob/v6.11/lib/vdso/getrandom.c).
- **A failing source ends the program.** No weaker generator takes its place.
- **`SHA1PRNG` is refused** with `NoSuchAlgorithmException`. Seeded before its first use, it repeats its stream on a JVM, and kernel bytes can't.
- **Not there yet:** every member that takes or returns `Provider`, `SecureRandomSpi` or `SecureRandomParameters`. #961 counts their uses and weighs a `Provider` with only a name, a version and a description.
- **Written here, not imported.** TeaVM's class takes its bits from a browser's Web Crypto, ignores seeds and knows three names, so nearly all of it would be replaced.

## Evidence

A probe on OpenJDK 25: two `SHA1PRNG` instances with one seed give the same bytes, and two of any other name don't. A test links its own `getrandom` and checks that the program gets those very bytes, also after a short read, an interruption and a failure.

Timed on one machine with 300,000 draws a round:

| | brolgac | OpenJDK 25 |
| --- | --- | --- |
| `nextInt` | 21 to 22 ns | 72 to 92 ns |
| `nextBytes(32)` | 71 ns | 259 to 285 ns |

A C loop on it gives the price of forcing the system call: 265 ns a draw, where `getrandom` takes 15 ns.

A separate review looked for a value that someone else could predict and found none. It covered the members inherited from `Random`, what the optimizer may assume about the array, short reads and failures. `nextGaussian` hands out the second value of a pair one call later, as on the JVM. That stored value has no lock, which is safe while one thread runs Java code at a time, and parallel threads (0.6) have to add one.

The omitted members rest on reasoning. How many libraries reach them was not counted.

## What is given up

A program that needs a repeatable stream uses `Random`, or a JVM for `SHA1PRNG`'s own. `getAlgorithm()` gives the name that `getProvider()` would lead to.

## What would reopen it

A surveyed library that needs an omitted member, or `java.security.Provider` arriving for another reason.

# 0200: Primality rounds follow the certainty

- Status: adopted
- Date: 2026-12-23
- Issue: #660

## Decision

`BigInteger.isProbablePrime(certainty)` promises that a composite passes with a chance of at most 2^-certainty, whoever chose the number.

- **Any number above 81 bits:** `ceil(certainty / 2)` Miller-Rabin rounds, each with a new base from `SecureRandom`.
- **Up to 81 bits:** the first 13 primes as bases, which decides exactly.
- **Numbers the library draws itself:** `probablePrime` and the constructor use the smaller round counts of Damgård, Landrock and Pomerance. Those hold only for uniformly random candidates.
- **`nextProbablePrime`:** 50 rounds.
- **A certainty above 512 counts as 512.** That is a departure from the documented bound. `Integer.MAX_VALUE` has to finish, as it does on a JVM, and a chance of 2^-512 is far below that of a hardware fault.

## Context

The imported class took few rounds with bases that anyone can know, so a number could be built to pass. The fixture `PrimeChecks` holds such numbers.

## Evidence

`isProbablePrime(100)` on a prime, alone on one core:

| Bits | Before | Now | OpenJDK 25 |
| --- | --- | --- | --- |
| 512 | 4.2 ms | 26.1 ms | 1.5 ms |
| 1,024 | 17 ms | 212 ms | 7.5 ms |
| 2,048 | 61 ms | 1,528 ms | 43 ms |

Most of the distance to OpenJDK is the speed of `modPow` (#674). Finding a prime costs about the same per candidate as before. Programs without primes keep their size, and one with primes grows by about 5 KB.

## Consequences

- `isProbablePrime` is 6 to 25 times slower than before.
- A seeded `Random` gives other primes than before, and other primes than a JVM.

## What would reopen it

A published worst-case bound for a cheaper test, such as Grantham's Frobenius test.

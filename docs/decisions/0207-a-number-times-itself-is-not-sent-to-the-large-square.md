# 0207: A number times itself is not sent to the large square

- Status: declined
- Date: 2026-12-24

## Decision

`a.multiply(a)` uses the general product, which already squares short numbers faster, and splits long ones as any other product. `pow` keeps the special square for long numbers.

## Evidence

Measured for issue 674 on an i9-13900HX:

- For a number of 16,384 bits the special square would take 46 µs, and `multiply` takes 95 µs. The JVM takes 29.
- A program that only adds and prints a `BigInteger` would grow by 12,376 bytes, because a constant in the class is computed with `multiply`.

One shared work array for all products of a `modPow` was tried too and brought nothing: 5,928 µs against 5,922 at 2,048 bits.

## What is given up

Half the time of squaring numbers of about 16,000 bits and more through `multiply`. A program that needs it can call `pow(2)`.

## What would reopen it

A way to keep that code out of programs that never multiply.

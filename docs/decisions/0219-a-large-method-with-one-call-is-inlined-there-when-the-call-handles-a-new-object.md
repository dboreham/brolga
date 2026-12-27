# 0219: A large method with one call is inlined there when the call handles a new object

- Status: adopted
- Date: 2026-12-24
- Issue: 768

## Decision

After the inlining rounds, a static or private method or a constructor of a program class with one call in the live program is inlined there, whatever its size, when all of these hold:

- the site runs often (decision 0213) and can return;
- the call passes an object the caller has just created, or returns one that the caller only reads fields of;
- the caller is on no cycle of calls; a call through a lambda or an interface counts, and a call to C counts as reaching every callback;
- the caller stays within 1,000 operations.

The method's own function then has no caller and is left out.

## Evidence

The program of the issue steers objects through small records. `byHand` is the same work without records. i9-13900HX, one core, median of 7.

| | Before | After |
| --- | ---: | ---: |
| With records | 153 µs per frame | 74 µs |
| By hand | 71 µs | 72 µs |
| With records on the JVM | 50 µs | |
| Instructions, with records | 13,686 M | 5,261 M |

None of the benchmark programs in `tests/benchmarks` that were compared has such a call.

## What is given up

- A large single caller that handles no new object stays a call. One benchmark shows that this can cost time (`BenchInterfaceCall elements`, 25%).
- Where a call is taken, compiling the program costs about 1.5% more instructions.
- A callee that has taken its own single callees can be too large for its caller. Callers are read in module order.
- A large, rare branch that returns can cost a hot loop its registers. Only a branch that throws is left alone.

## What would reopen it

- A hot program where a large single caller gains without a new object, such as from constant arguments.
- A program that gets slower because a rare branch was taken.
- A hot method that the module order leaves out.

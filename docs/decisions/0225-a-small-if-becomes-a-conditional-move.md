# 0225: A small `if` becomes a conditional move

- Status: adopted
- Date: 2026-12-25
- Issue: 693

## Decision

After the passes on the `java` dialect, an `if` whose sides hold at most two cheap integer operations and pick at most two integers becomes `jrt.select`, in the `jrt` program. In a loop, a value that leads back to its own condition keeps the jump.

The verifier of `jrt.select` checks its types, in builds that verify the function. After the class switches and this pass, a function that got a class switch is verified in every build. One that only this pass changed is verified in debug-assertion builds and with `--verify-each-pass`, as after the `java` passes.

## Evidence

Measured on x86-64 Linux, one core of an i9-13900HX.

| | Before | After |
| --- | ---: | ---: |
| Unpredictable condition, for each element | 4.2 to 4.4 ns | 0.44 to 0.53 ns |
| Binary search | | up to 2.7 times faster |
| Predictable condition, for each element | | up to 0.27 ns slower |

Compiling takes 0.3 to 0.7% more instructions (hello world, snakeyaml, exp4j, nbody). This was measured with the compiler's own crates built as one codegen unit, because builds with 16 units differ by up to 0.9% whatever the change is.

## What is given up

- Loops with a predictable condition lose up to 0.27 ns for each element. No fixed rule tells them from the others.
- A wrong result of this pass alone is not caught by IR verification in a release build. Verifying there too would cost 1.3 to 2.3% of the compile instructions.

## Declined

- Leaving out values used as an array index. Every binary search that was measured got faster with the move.
- Floating point, which is a jump on x86-64 either way, references, and multiplication in a side.

## What would reopen it

- A profile or a hint that says a branch is predictable.
- A real program that loses, or a processor on which the converted binary search loses.
- A measurement of floating point on AArch64.

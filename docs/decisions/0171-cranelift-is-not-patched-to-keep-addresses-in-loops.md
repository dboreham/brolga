# 0171: Cranelift is not patched to keep addresses in loops, and moving code out of loops stays on

- Status: declined
- Date: 2026-12-22

## Decision

A function declares each data item once. Cranelift is not patched to leave data addresses in loops, and its pass that moves code out of loops (`enable_licm`) stays on.

## Context

Cranelift moves the address of a data item out of a loop and never computes it again at its use. Each use had a value of its own, so the loop of `BenchLibrary lock` held one address up to six times, and moved them to and from the stack in every iteration (issue 545). One declaration for each item removes the copies. Two other ways would remove the last one too.

## Evidence

Prototypes at `38638b6`, with equal output. The numbers are changes in executed instructions.

| Case | One declaration (adopted) | Cranelift patched to leave addresses in place | `enable_licm=false` |
| --- | --- | --- | --- |
| `BenchLibrary lock` | -27.9% | -29.4% | -29.4% |
| exp4j | -8.9% | -9.4% | -9.5% |
| YAML loop | -3.0% | -3.7% | -4.0% |
| `BenchInterfaceCall elements` | 0.0% | 0.0% | +14.3% |
| `BenchInterfaceCall table` | 0.0% | +2.4% | +16.9% |

Cranelift 0.138.1 was used.

Cranelift 0.139.1 no longer moves anything out of a block marked cold, and it computes the addresses of functions in the same module again at each use. The address of a data item used in a hot block is still moved out of the loop. `BenchLibrary lock` executes 17% fewer instructions with 0.139.1 than with 0.138.1, on one source tree. Undoing either of the two changes alone leaves that gain in place, so what brings it is not known.

## What is given up

- An address used in a loop still takes one register or stack slot for as long as the loop runs. `lock` stays 1.5 points and exp4j 0.5 points behind the patched Cranelift.
- `storage` ran 5% faster with `enable_licm=false`, with about the same number of instructions (+0.3%). This change doesn't bring that, and the cause is not known.

## What would reopen it

- A Cranelift release that computes data addresses again at their use.
- A program that loses 10% or more to addresses held across a loop.

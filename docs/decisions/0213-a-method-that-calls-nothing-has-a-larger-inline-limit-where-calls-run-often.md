# 0213: A method that calls nothing has a larger inline limit where calls run often

- Status: adopted
- Date: 2026-12-24
- Issue: #682

## Decision

A callee that calls nothing may have 50 operations and 20 blocks at a site that runs often, where the general limits are 45 and 8. The limits of the caller stay.

- A method runs often when a loop outside the library calls it, or when a method that runs often calls it. Only static and special calls are followed, including the devirtualized ones.
- A site runs often in such a method, or in a loop of a user method.

## Measured

i9-13900HX:

| | Before | After |
| --- | ---: | ---: |
| The issue's noise function | 623 ms | 428 ms |
| A loop over small methods with branches | 572 ms | 420 ms |
| Loading the world of a voxel game | 3,019 ms | 2,883 ms |

- Compiling takes more instructions. With the rule off and on in one compiler: hello world 0.04%, exp4j 0.28%, snakeyaml 0.94%, nbody 0.04%. Plain builds before and after differ by 0.8 to 1.8%, because the compiler's own code is laid out differently.
- The code of these four programs grows by at most 0.24%, the game's by 0.21%.

## Limits that were not taken

| | Result |
| --- | --- |
| 80 operations and 20 blocks, starting from library loops too | 0.6 to 1.9% more instructions to compile |
| 80 operations | 1.6% more for snakeyaml |
| 12 blocks | Leaves out the issue's method, which has 17 |
| Loops nested twice only | Misses a single loop |

## What is given up

- A method of 51 to 80 operations stays a call.
- A method reached only through a dispatched call or a library loop keeps the general limit.
- A larger callee uses more of the caller's 400 operations, so a nearly full caller may take fewer small ones.

## What would reopen it

- A method over 50 operations or 20 blocks that runs often, with its gain measured.
- A program that gets slower because larger callees used up a caller's limit.
- A program where the marked methods cost too much. In snakeyaml 29% of the library's functions are marked. A limit on the number of call steps would be next.

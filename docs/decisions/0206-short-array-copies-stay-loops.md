# 0206: Short array copies stay loops

- Status: adopted
- Date: 2026-12-24

## Decision

Library code copies array ranges with `System.arraycopy`, except where the range is usually shorter than about 6 bytes or 4 to 8 references. These stay loops: the merge steps of the sorts and their final copy, the copies around the `Object[]` range sort, the growth of an `ArrayDeque`, and `ReversedDeque.toArray(T[])`.

## Evidence

Nanoseconds for one copy, on an i9-13900HX pinned to one core (issue 678):

| Length | 0 | 1 | 4 | 8 | 16 | 256 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Bytes, loop | 1.2 | 2.1 | 5.0 | 8.6 | 16.0 | 257 |
| Bytes, `arraycopy` | 3.8 | 6.3 | 5.7 | 5.6 | 5.7 | 5.6 |
| References, loop | 1.1 | 2.2 | 5.6 | 9.6 | 18.1 | 279 |
| References, `arraycopy` | 3.8 | 5.5 | 5.1 | 5.1 | 9.0 | 18.2 |

- With `arraycopy` for what is left at the end of a merge, the benchmark on 256 random `int`s took 630 ns, and 504 with the loop. That rest is usually one or two elements.
- An `ArrayDeque` that grows showed no difference beyond 4%.

## What is given up

`ArrayList.removeLast` copies nothing and takes 2 ns longer than with its loop. `removeIf` that removes every second element takes 12% to 16% longer. A test for the length in front of these copies was not tried.

## What would reopen it

A cheaper `arraycopy` for short ranges (issue 692).

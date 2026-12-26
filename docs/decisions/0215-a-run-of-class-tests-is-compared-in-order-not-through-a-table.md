# 0215: A run of class tests is compared in order, not through a table

- Status: adopted
- Date: 2026-12-24
- Issue: #748

## Decision

Two or more `instanceof` tests of classes on one value, from a `switch` over types or written by hand, load the class id once. The id is then compared with each case in the order written.

## Measured

i9-13900HX, in nanoseconds for one switch over evenly spread objects. The table was measured in an earlier run, so its old code has its own column.

| | Old code | In order | Tree | One split | Old code, table's run | Table |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 12 cases | 8.0 | 3.0 | 7.4 | 7.3 | 9.4 | 14.1 |
| 30 cases | 16.6 | 5.1 | 16.7 | 9.5 | 19.0 | 16.9 |
| 12 cases, nearly always the first | 2.29 | 1.61 | 1.87 | 1.62 | 2.6 | 2.05 |
| 12 tests written by hand | 6.9 | 2.4 | 2.4 | 2.4 | 8.1 | 13.6 |

- The program of the issue takes 2.95 ns, where the JVM takes 4.5.
- Compiling takes 0.1 to 0.2% more instructions.

## Designs that were not taken

- **A jump table over class ids.** Its indirect jump cost more than the whole chain of compares.
- **A tree of comparisons over id ranges.** It also needs ranges that don't overlap.
- **One split, then compares.** It was never faster than no split.

## What is given up

- A switch with very many cases still takes time for each case. More than 30 were not measured.
- Cases that are interfaces, arrays or enum constants keep their own tests.

## What would reopen it

- A program with far more than 30 class cases that spends real time in choosing one.
- A processor on which an indirect jump costs less than the compares.

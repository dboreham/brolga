# 0189: A failed console read drops no input

- Status: adopted
- Date: 2026-12-23
- Issue: #564

## Decision

`Console.readLine` and `readPassword` throw at the same call as on OpenJDK when the terminal fails and the call brought no new character. The characters that an earlier read left behind stay, and the next line starts with them.

## Evidence

OpenJDK 25 on a terminal that does not block, with `ab`, a line end and `cd` typed, then a failed read, then `ef` and a line end:

| Call | OpenJDK | Here |
| --- | --- | --- |
| 1 | `ab` | `ab` |
| 2 | `IOError` | `IOError` |
| 3 | `ef` | `cdef` |

The line that was typed is `cdef`. The API documentation says nothing about what a failed read does to it.

`a_console_line_cut_by_a_failed_read_is_returned_as_on_openjdk` holds both outputs.

## What is given up

The line after such a failure differs from OpenJDK's. The status page says so.

## What would reopen it

A program that depends on the line starting fresh after a failure.
